package com.fx.srp.config;

import com.fx.srp.model.seed.SeedCategory.SeedType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/** Values from config.yml, read once when the plugin starts. */
public final class Settings {

    public final String overworldPrefix;
    public final String netherPrefix;
    public final String endPrefix;
    public final int countdownSeconds;
    public final long afkTimeoutMs;
    public final long afkCheckIntervalTicks;
    public final double afkMinDistance;
    public final int podiumMax;
    public final String podiumWorld;
    public final List<Location> podiumPositions;
    public final int maxPlayers;
    public final long maxRunTimeMs;
    public final long maxRequestTimeMs;
    public final boolean assistedTriangulation;
    public final String triangulationStrategy;
    public final boolean filteredSeeds;
    public final Map<SeedType, Integer> seedWeights;
    public final Optional<URL> filteredSeedsApi;

    public Settings(FileConfiguration config, Logger logger) {
        overworldPrefix = text(config, "world-prefix.overworld", "srp-overworld-");
        netherPrefix = text(config, "world-prefix.nether", "srp-nether-");
        endPrefix = text(config, "world-prefix.end", "srp-end-");
        countdownSeconds = config.getInt("timer.countdown-seconds", 10);
        afkTimeoutMs = config.getLong("afk.timeout-minutes", 5) * 60 * 1000;
        afkCheckIntervalTicks = config.getLong("afk.check-interval-seconds", 60) * 20L;
        afkMinDistance = config.getDouble("afk.min-distance", 1.0);
        podiumMax = config.getInt("podium.max", 10);
        podiumWorld = text(config, "podium.world", text(config, "main-overworld", "world"));
        podiumPositions = section(config, "podium.positions").map(this::positions).orElse(List.of());
        maxPlayers = config.getInt("game-rules.max-players", 4);
        maxRunTimeMs = config.getLong("game-rules.max-time-minutes", 30) * 60 * 1000;
        maxRequestTimeMs = config.getLong("game-rules.max-request-seconds", 30) * 1000;
        String triangulation = "game-rules.assisted-triangulation.";
        assistedTriangulation = config.getBoolean(triangulation + "use-assisted-triangulation", false);
        triangulationStrategy = text(config, triangulation + "strategy", "DETERMINISTIC");
        filteredSeeds = config.getBoolean("game-rules.filtered-seeds.use-filtered-seeds", false);
        seedWeights = section(config, "game-rules.filtered-seeds.weights").map(Settings::weights)
                .orElseGet(() -> new EnumMap<>(SeedType.class));
        filteredSeedsApi = Optional.ofNullable(config.getString("game-rules.filtered-seeds.filtered-seeds-api"))
                .flatMap(text -> url(text, logger));
    }

    public int seedWeight(SeedType type) {
        return seedWeights.getOrDefault(type, 0);
    }

    private static String text(ConfigurationSection config, String path, String fallback) {
        return Optional.ofNullable(config.getString(path, fallback)).orElse(fallback);
    }

    private static Optional<ConfigurationSection> section(ConfigurationSection config, String path) {
        return Optional.ofNullable(config.getConfigurationSection(path));
    }

    private List<Location> positions(ConfigurationSection section) {
        List<Location> positions = new ArrayList<>();
        for (String key : section.getKeys(false)) {
            positions.add(new Location(Bukkit.getWorld(podiumWorld), section.getDouble(key + ".x"),
                    section.getDouble(key + ".y"), section.getDouble(key + ".z"),
                    (float) section.getDouble(key + ".yaw", 0), 0));
        }
        return List.copyOf(positions);
    }

    private static Map<SeedType, Integer> weights(ConfigurationSection section) {
        Map<SeedType, Integer> weights = new EnumMap<>(SeedType.class);
        Arrays.stream(SeedType.values()).forEach(type -> weights.put(type, section.getInt(type.name(), 0)));
        return weights;
    }

    private static Optional<URL> url(String text, Logger logger) {
        try {
            return Optional.of(new URL(text));
        } catch (MalformedURLException e) {
            logger.warning("[SRP] Invalid Filtered Seeds API URL");
            return Optional.empty();
        }
    }
}
