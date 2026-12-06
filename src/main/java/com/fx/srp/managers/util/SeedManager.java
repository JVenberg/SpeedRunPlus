package com.fx.srp.managers.util;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.config.ConfigHandler;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.model.seed.SeedTypeDisplay;
import com.fx.srp.model.seed.SelectedSeed;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.util.Consumer;

import java.io.*;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Manages the generation, loading, and selection of seeds for filtered world generation.
 * <p>
 * The {@code SeedManager} is responsible for:
 * </p>
 * <ul>
 *     <li>Creating CSV files for each seed category if they do not exist</li>
 *     <li>Loading seeds from CSV files for each {@link SeedCategory.SeedType}</li>
 *     <li>Selecting a random seed based on category weights and available seeds</li>
 *     <li>Fetching and adding new seeds asynchronously from FSGs Practice seeds API</li>
 * </ul>
 *
 * <p>
 * Seed files are stored in the plugin's {@code /seeds} folder and may be
 * edited by the server owner to customize world generation behavior.
 * </p>
 */
public class SeedManager {

    private final Logger logger = Bukkit.getLogger();
    private final ConfigHandler configHandler = ConfigHandler.getInstance();
    private final SpeedRunPlus plugin;

    private static final String SEED_FILE_EXTENSION = ".csv";

    // Seeds
    private final Map<SeedCategory.SeedType, File> seedFiles = new ConcurrentHashMap<>();
    private final List<SeedCategory> seedCategories = new CopyOnWriteArrayList<>();

    /** All known seeds per type, independent of whether the type is currently active
     *  for weighted selection. Used so admin-added seeds can be tracked even before
     *  a category has any seeds at all. */
    private final Map<SeedCategory.SeedType, List<Long>> seedsByType = new ConcurrentHashMap<>();

    private int totalSeedWeight;

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /**
     * Initializes the SeedManager, creates seed files if missing, and loads seeds for each category.
     *
     * @param plugin The main plugin instance, used to locate the plugin data folder
     *               and for scheduling asynchronous tasks.
     */
    public SeedManager(SpeedRunPlus plugin) {
        this.plugin = plugin;

        createSeedFiles(plugin.getDataFolder());

        // Initialize seeds
        Arrays.stream(SeedCategory.SeedType.values()).forEach(seedType -> {
            int weight = configHandler.getSeedWeight(seedType);
            List<Long> seeds = loadSeeds(seedType);

            if (!seedType.isFiltered()) return;
            seedsByType.put(seedType, seeds);

            // Premature exit if the weight is non-positive or if no seeds are present
            if (weight < 1 || seeds.isEmpty()) return;

            seedCategories.add(new SeedCategory(seedType, weight, seeds));
            totalSeedWeight += weight;
        });
    }

    private void createSeedFiles(File dataDirectory){
        File seedsDir = new File(dataDirectory, "seeds");
        if (!seedsDir.exists() && !seedsDir.mkdir()) {
            configHandler.setFilteredSeeds(false);
            logger.warning("[SRP] Failed to create seeds directory, filtered seed generation is disabled!");
            return;
        }

        Arrays.stream(SeedCategory.SeedType.values())
                .filter(SeedCategory.SeedType::isFiltered)
                .forEach(seedType -> createSeedFile(seedsDir, seedType));
    }

    private void createSeedFile(File seedsDir, SeedCategory.SeedType seedType) {
        File seedFile = new File(seedsDir, seedType.name() + SEED_FILE_EXTENSION);
        seedFiles.put(seedType, seedFile);
        if (seedFile.exists()) return;

        // Create the file
        try {
            if (!seedFile.createNewFile()) {
                logger.warning("[SRP] Failed to create seed file: " + seedType.name() + ", category is disabled!");
            }
        } catch (IOException ignored) {}
    }

    private List<Long> loadSeeds(SeedCategory.SeedType seedType) {
        if (!seedType.isFiltered()) return Collections.emptyList();

        // Ensure the seed file exists
        File seedFile = seedFiles.get(seedType);
        if (!seedFile.exists()) return Collections.emptyList();

        // Parse each seed in the (CSV) file
        try (Stream<String> lines = Files.lines(seedFile.toPath())) {
            return lines.map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(s -> parseSeed(seedFile, s))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(ArrayList::new));

        } catch (IOException ex) {
            logger.warning("[SRP] Failed to read seed file: " + seedFile.getPath());
            return Collections.emptyList();
        }
    }

    private Long parseSeed(File file, String seedString) {
        try {
            return Long.parseLong(seedString);
        } catch (NumberFormatException ex) {
            logger.warning("[SRP] Invalid seed in " + file.getName() + ": " + seedString);
            return null;
        }
    }

    /**
     * Selects a random seed from the available categories based on configured weights.
     * <p>A seed from the chosen category is randomly picked.</p>
     *
     * @return A randomly selected seed value, or {@code null} if no suitable seed is available.
     */
    public SelectedSeed selectSeed() {
        if (seedCategories.isEmpty() || totalSeedWeight < 1) return null;

        // Roll a random number within the sum of weights
        int weightRoll = ThreadLocalRandom.current().nextInt(totalSeedWeight);
        int cumulativeWeight = 0;

        // Pick a seed category
        for (SeedCategory category : seedCategories) {
            cumulativeWeight += category.getWeight();

            if (weightRoll < cumulativeWeight) {
                // Roll a random number within the lengths of seeds in the category
                List<Long> seeds = category.getSeeds();
                Long seed = seeds.get(ThreadLocalRandom.current().nextInt(seeds.size()));

                logger.info("[SRP] Picked seed category: " + category.getSeedType().name() + ", seed: " + seed);
                return new SelectedSeed(category.getSeedType(), seed);
            }
        }

        return null;
    }

    /**
     * Asynchronously adds a number of seeds to the given {@link SeedCategory.SeedType}.
     * <p>
     * This method schedules the addition to run on a separate thread to avoid blocking
     * the main server thread. Newly added seeds are persisted to their corresponding CSV files and are written to
     * memory to avoid having to restart/reload the server.
     * </p>
     *
     * @param seedType the category of seeds to add
     * @param amount   the number of seeds to add (between 1 and 10 (inclusive))
     * @param sender   the {@code CommandSender} responsible for adding the seed
     */
    public void addSeedAsync(SeedCategory.SeedType seedType, int amount, CommandSender sender) {
        int minimumAmount = 1;
        if (amount < minimumAmount) {
            sender.sendMessage(ChatColor.RED + "The amount must be greater than 0!");
            return;
        }
        int maximumAmount = 10;
        if (amount > maximumAmount) {
            sender.sendMessage(ChatColor.RED + "The amount must be less than 10!");
            return;
        }
        if (!seedType.isFiltered()) {
            sender.sendMessage(ChatColor.RED + "No need to add seeds of this type!");
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            int newSeedCount = requestSeeds(seedType, amount);

            // Feedback
            ChatColor color = newSeedCount == amount ? ChatColor.GREEN : newSeedCount > amount / 2 ? ChatColor.YELLOW : ChatColor.RED;
            String successMessage = newSeedCount > 0 ? "Successfully" : "Unsuccessfully";
            String message = String.format(
                    "%s%s added %d new %s seed(s)!",
                    color,
                    successMessage,
                    newSeedCount,
                    seedType.name()
            );
            sender.sendMessage(message);
        });
    }

    private int requestSeeds(SeedCategory.SeedType seedType, int amount) {
        File seedFile = seedFiles.get(seedType);
        if (seedFile == null) return 0;

        // Use the always-populated per-type list rather than seedCategories, since a
        // brand-new/empty category won't be present there yet
        List<Long> existingSeeds = seedsByType.computeIfAbsent(seedType, t -> new ArrayList<>());
        List<Long> newSeeds = new ArrayList<>();

        try {
            // Construct the API endpoint from the given seed type
            URI uri = new URI(configHandler.getFilteredSeedsApi().toString() + seedType.getFsgName());

            for (int i = 1; i <= amount; i++) {
                // Make the request to the API
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(uri)
                        .header("Accept", "application/json")
                        .GET()
                        .build();

                // Parse and add the new seeds
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                Optional<Long> seed = parseResponse(response.body());
                seed.ifPresent(newSeeds::add);
            }
        } catch (URISyntaxException | InterruptedException | IOException e) {
            logger.warning("[SRP] Failed to fetch seed: " + e.getMessage());
        }

        // Persist seeds to the seed file
        persistSeeds(seedType, newSeeds);

        // Write the seeds to memory (ensuring that a reload is not necessary)
        existingSeeds.addAll(newSeeds);

        // Promote this type into the active weighted-selection pool if it wasn't already
        // in it (e.g. it started with zero seeds) and now has at least one
        if (!newSeeds.isEmpty() && seedCategories.stream().noneMatch(c -> c.getSeedType() == seedType)) {
            int weight = configHandler.getSeedWeight(seedType);
            if (weight >= 1) {
                seedCategories.add(new SeedCategory(seedType, weight, existingSeeds));
                totalSeedWeight += weight;
                logger.info("[SRP] " + seedType.name() + " now has seeds and is active for selection.");
            }
        }

        logger.info("[SRP] Added " + newSeeds.size() + " seeds to " + seedType.name() + "!");
        return newSeeds.size();
    }

    /**
     * Picks a seed of the requested type and passes it to {@code callback} on the main thread.
     *
     * <p>A fresh seed from the filtered seeds API is preferred, then a saved one of that type, then a
     * random seed. Without a requested type, a filtered type is picked by the configured weights;
     * {@code RANDOM} picks one with equal chance. {@code UNFILTERED} is only used when requested.</p>
     *
     * @param requested the seed type to use, or {@code null} to pick one
     * @param op        whether to use the OP version of the type
     * @param notify    receives the random pick, and a message when the requested type could not be used
     * @param callback  receives the selected seed
     */
    public void resolveSeed(SeedCategory.SeedType requested, boolean op, Consumer<String> notify,
                            Consumer<SelectedSeed> callback) {
        SeedCategory.SeedType picked = requested == null ? pickWeightedType(op)
                : requested == SeedCategory.SeedType.RANDOM ? pickAnyFilteredType(op) : requested;
        if (op && picked.op().isEmpty()) {
            notify.accept(SeedTypeDisplay.format(picked) + ChatColor.YELLOW + " has no OP version, using a normal one.");
        }
        SeedCategory.SeedType type = op ? picked.op().orElse(picked) : picked;
        if (requested == null || requested == SeedCategory.SeedType.RANDOM) {
            notify.accept(ChatColor.YELLOW + "Seed type: " + SeedTypeDisplay.format(type));
        }
        if (type == SeedCategory.SeedType.UNFILTERED) {
            callback.accept(new SelectedSeed(SeedCategory.SeedType.UNFILTERED, null));
            return;
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Optional<Long> fresh = fetchSeed(type);
            Bukkit.getScheduler().runTask(plugin, () -> {
                String typeName = type.name().replace('_', ' ').toLowerCase(Locale.ROOT);
                fresh.ifPresent(seed -> rememberSeed(type, seed));
                Long seed = fresh.orElseGet(() -> storedSeed(type));
                if (seed == null) {
                    notify.accept(ChatColor.YELLOW + "Couldn't get a " + typeName + " seed, using an unfiltered seed.");
                    callback.accept(new SelectedSeed(SeedCategory.SeedType.UNFILTERED, null));
                    return;
                }
                if (fresh.isEmpty()) {
                    notify.accept(ChatColor.YELLOW + "The seed service is unavailable, using a saved " + typeName + " seed.");
                }
                logger.info("[SRP] Picked seed category: " + type.name() + ", seed: " + seed);
                callback.accept(new SelectedSeed(type, seed));
            });
        });
    }

    private SeedCategory.SeedType pickAnyFilteredType(boolean op) {
        SeedCategory.SeedType[] filtered = Arrays.stream(SeedCategory.SeedType.values())
                .filter(type -> type.isFiltered() && type.isOp() == op)
                .toArray(SeedCategory.SeedType[]::new);
        return filtered[ThreadLocalRandom.current().nextInt(filtered.length)];
    }

    private SeedCategory.SeedType pickWeightedType(boolean op) {
        if (!configHandler.isFilteredSeeds()) return SeedCategory.SeedType.UNFILTERED;
        Map<SeedCategory.SeedType, Integer> weights = new EnumMap<>(SeedCategory.SeedType.class);
        Arrays.stream(SeedCategory.SeedType.values())
                .filter(type -> type.isFiltered() && !type.isOp() && (!op || type.op().isPresent()))
                .filter(type -> configHandler.getSeedWeight(type) > 0)
                .forEach(type -> weights.put(op ? type.op().orElse(type) : type, configHandler.getSeedWeight(type)));
        int total = weights.values().stream().mapToInt(Integer::intValue).sum();
        if (total < 1) return pickAnyFilteredType(op);

        int roll = ThreadLocalRandom.current().nextInt(total);
        for (Map.Entry<SeedCategory.SeedType, Integer> entry : weights.entrySet()) {
            roll -= entry.getValue();
            if (roll < 0) return entry.getKey();
        }
        return SeedCategory.SeedType.UNFILTERED;
    }

    private Optional<Long> fetchSeed(SeedCategory.SeedType type) {
        if (configHandler.getFilteredSeedsApi() == null) return Optional.empty();
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(new URI(configHandler.getFilteredSeedsApi().toString() + type.getFsgName()))
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return Optional.empty();
            return parseResponse(response.body());
        } catch (URISyntaxException | IOException e) {
            logger.warning("[SRP] Failed to fetch seed: " + e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private Long storedSeed(SeedCategory.SeedType type) {
        List<Long> seeds = seedsByType.getOrDefault(type, List.of());
        return seeds.isEmpty() ? null : seeds.get(ThreadLocalRandom.current().nextInt(seeds.size()));
    }

    private void rememberSeed(SeedCategory.SeedType type, long seed) {
        List<Long> seeds = seedsByType.computeIfAbsent(type, t -> new CopyOnWriteArrayList<>());
        if (seeds.contains(seed)) return;
        persistSeeds(type, List.of(seed));
        seeds.add(seed);
    }

    private Optional<Long> parseResponse(String body) {
        if (body == null || body.isBlank()) return Optional.empty();
        try {
            int start = body.indexOf("\"seed\":\"") + 8;
            int end = body.indexOf('"', start);
            return Optional.of(Long.parseLong(body.substring(start, end)));
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            return Optional.empty();
        }
    }

    private void persistSeeds(SeedCategory.SeedType seedType, List<Long> seeds) {
        File seedFile = seedFiles.get(seedType);
        if (seedFile == null || seeds.isEmpty()) return;

        try (BufferedWriter writer = Files.newBufferedWriter(seedFile.toPath(), StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND)) {

            for (Long seed : seeds) {
                writer.write(seed.toString());
                writer.newLine();
            }

        } catch (IOException e) {
            logger.warning("[SRP] Failed to persist seeds to file " + seedFile.getName() + ": " + e.getMessage());
        }
    }
}
