package com.fx.srp.managers.practice;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.practice.PracticeGrounds.State;
import com.fx.srp.managers.practice.PracticeGrounds.Waiter;
import com.onarandombox.MultiverseCore.api.MVWorldManager;
import com.onarandombox.MultiverseNetherPortals.MultiverseNetherPortals;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.PortalType;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Every practice set: owners, load slots and the queue of world work, kept in practice.yml. */
public class PracticeSets {

    /** What the practice manager does when a set's worlds go away. */
    public interface Hooks {
        /** The set is about to unload or be deleted: drop anything that points into its worlds. */
        void releasing(PracticeGrounds set);

        /** The set's worlds are gone for good. */
        void forgetting(PracticeGrounds set);
    }

    private static final int VERSION = 2;
    private static final long SWEEP_TICKS = 20L * 20;
    private static final int PURGE_RETRY_SWEEPS = 15;
    private static final long DRAIN_TICKS = 40L;
    private static final long EVICT_MIN_IDLE_MS = 10_000L;
    private static final String ID_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final String HEADER = "Practice sets. The settings are read when the server starts.";
    private static final String LOAD_FAILED = "Your practice worlds couldn't be loaded. /srp practice rebuild replaces them with new ones.";

    private final SpeedRunPlus plugin;
    private final MVWorldManager mvWorldManager;
    private final MultiverseNetherPortals portalManager;
    private final File file;
    // practice.yml didn't parse, so it is left alone and no stored set is deleted
    private final boolean readOnly;
    // Only a file with every top level key can call a set folder orphaned
    private final boolean complete;
    private ConfigurationSection knownSettings;
    private String lastSaved;
    @Getter private final PracticeSettings settings;
    private final WorldOps ops;
    private final Function<Player, UUID> ownerOf;
    private final Hooks hooks;
    private final Random random = new Random();

    private final Map<UUID, PracticeGrounds> byOwner = new HashMap<>();
    private final Map<String, PracticeGrounds> byId = new LinkedHashMap<>();
    // Sets that never became ready or are being deleted; their worlds go at the next chance
    private final Set<String> pendingDeletes = new LinkedHashSet<>();
    private final Set<String> purging = new HashSet<>();
    private final Set<String> straysUnloading = new HashSet<>();
    private BukkitTask sweepTask;
    private int sweeps;

    public PracticeSets(SpeedRunPlus plugin, Function<Player, UUID> ownerOf, Hooks hooks) {
        this.plugin = plugin;
        this.mvWorldManager = plugin.getMvWorldManager();
        this.portalManager = plugin.getPortalManager();
        this.ownerOf = ownerOf;
        this.hooks = hooks;
        this.file = new File(plugin.getDataFolder(), "practice.yml");
        YamlConfiguration yaml = new YamlConfiguration();
        boolean parsed = true;
        if (file.exists()) {
            try {
                yaml.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                parsed = false;
                setAside("practice.yml could not be read, so no practice worlds are deleted and it is not written until"
                        + " it is fixed and the server restarts", e);
                yaml = settingsOnly(file);
            }
        }
        this.readOnly = !parsed;
        this.complete = parsed && yaml.contains("version") && yaml.contains("pending-deletes");
        ConfigurationSection section = yaml.getConfigurationSection("settings");
        if (section == null) section = yaml.createSection("settings");
        PracticeSettings.fillDefaults(section);
        this.knownSettings = section;
        this.settings = PracticeSettings.of(section);
        this.ops = new WorldOps(plugin, mvWorldManager, settings);
        if (parsed) read(yaml);
    }

    // The settings block alone often still parses when the sets below it are what broke
    private static YamlConfiguration settingsOnly(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            StringBuilder block = new StringBuilder();
            boolean inside = false;
            for (String line : new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).split("\\R")) {
                if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0)) && !line.startsWith("#")) {
                    inside = line.startsWith("settings:");
                }
                if (inside) block.append(line).append('\n');
            }
            yaml.loadFromString(block.toString());
            return yaml;
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            return new YamlConfiguration();
        }
    }

    private void setAside(String message, Exception error) {
        File broken = new File(file.getParentFile(), "practice.yml.broken");
        try {
            Files.copy(file.toPath(), broken.toPath(), StandardCopyOption.REPLACE_EXISTING);
            plugin.getLogger().log(Level.SEVERE, message + ". A copy is in practice.yml.broken.", error);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, message + ". It could not be copied to practice.yml.broken.", error);
        }
    }

    private void read(YamlConfiguration yaml) {
        long now = System.currentTimeMillis();
        yaml.getStringList("pending-deletes").stream().filter(id -> PracticeGrounds.ID.matcher(id).matches())
                .forEach(pendingDeletes::add);
        ConfigurationSection sets = yaml.getInt("version", 1) >= VERSION ? yaml.getConfigurationSection("sets") : null;
        if (sets == null) return;
        for (String id : sets.getKeys(false)) {
            ConfigurationSection entry = sets.getConfigurationSection(id);
            if (entry == null || !PracticeGrounds.ID.matcher(id).matches() || pendingDeletes.contains(id)) continue;
            UUID owner = parseUuid(entry.getString("owner"));
            if (owner == null) {
                pendingDeletes.add(id);
                continue;
            }
            PracticeGrounds set = new PracticeGrounds(plugin, id, owner, entry.getString("owner-name", "?"),
                    entry.getLong("seed"), entry.getLong("created", now));
            set.setLastUsed(entry.getLong("last-used", now));
            set.setOverworldHalf(entry.getDouble("overworld-half", 0));
            set.setState(State.UNLOADED);
            entry.getStringList("party").stream().map(PracticeSets::parseUuid).filter(uuid -> uuid != null)
                    .forEach(set.savedParty::add);
            PracticeGrounds other = byOwner.get(owner);
            if (other != null && other.getLastUsed() >= set.getLastUsed()) {
                pendingDeletes.add(id);
                continue;
            }
            if (other != null) {
                byId.remove(other.getId());
                pendingDeletes.add(other.getId());
            }
            byOwner.put(owner, set);
            byId.put(id, set);
        }
    }

    /* ==========================================================
     *                      Lookups
     * ========================================================== */

    /** The owner a player's practice goes to: their party leader, or themselves. */
    public UUID ownerOf(Player player) {
        return ownerOf.apply(player);
    }

    public Optional<PracticeGrounds> forPlayer(Player player) {
        return forOwner(ownerOf(player));
    }

    public Optional<PracticeGrounds> forOwner(UUID owner) {
        return Optional.ofNullable(byOwner.get(owner));
    }

    public Optional<PracticeGrounds> byId(String id) {
        return Optional.ofNullable(id == null ? null : byId.get(id));
    }

    public Optional<PracticeGrounds> byWorld(World world) {
        return world == null ? Optional.empty() : PracticeGrounds.idOf(world.getName()).map(byId::get);
    }

    public List<PracticeGrounds> all() {
        return List.copyOf(byId.values());
    }

    public Set<String> pendingDeletes() {
        return Set.copyOf(pendingDeletes);
    }

    /** Whether the player's practice goes to {@code set}. */
    public boolean resolves(Player player, PracticeGrounds set) {
        return set != null && set.getState() != State.DELETING && ownerOf(player).equals(set.getOwner())
                && byOwner.get(set.getOwner()) == set;
    }

    /** Whether {@code world} is the loaded world of a ready set, not one being replaced or unloaded. */
    public boolean isCurrent(World world) {
        return world != null && byWorld(world).filter(PracticeGrounds::isReady).isPresent()
                && world.equals(Bukkit.getWorld(world.getName()));
    }

    /** How many sets hold a load slot. */
    public int used() {
        return (int) byId.values().stream().filter(PracticeSets::holdsSlot).count();
    }

    // Unloading sets keep their slot until their worlds are gone, unless they were evicted for another set
    private static boolean holdsSlot(PracticeGrounds set) {
        switch (set.getState()) {
            case QUEUED:
            case CREATING:
            case LOADING:
            case READY:
            case REBUILDING:
                return true;
            case UNLOADING:
                return !set.slotReleased;
            default:
                return false;
        }
    }

    /** What the client menu shows for a player's set. */
    public String status(PracticeGrounds set) {
        if (set == null || set.getState() == State.UNLOADED) {
            boolean full = used() >= settings.getMaxLoadedSets() && evictable().isEmpty();
            return full ? "full" : set == null ? "none" : "unloaded";
        }
        return set.getState() == State.DELETING ? "none" : set.getState().name().toLowerCase(Locale.ROOT);
    }

    /** How many queued jobs run before the set's own. */
    public int ahead(PracticeGrounds set) {
        return set.job == null ? 0 : set.job.ahead();
    }

    /* ==========================================================
     *                      Getting a set ready
     * ========================================================== */

    /** Runs {@code action} once the requester's set is ready; {@code false} if every slot is taken. */
    public boolean ensureReady(Player requester, Long seed, Consumer<PracticeGrounds> action, Runnable dropped) {
        UUID owner = ownerOf(requester);
        PracticeGrounds set = byOwner.get(owner);
        if (set != null && set.isReady()) {
            set.touch();
            action.accept(set);
            return true;
        }
        if (set != null && set.getState() != State.UNLOADED) {
            set.touch();
            whenReady(set, requester, action, dropped);
            return true;
        }
        if (!reserveSlot()) {
            requester.sendMessage(ChatColor.RED + fullMessage(set != null));
            return false;
        }
        if (set == null) set = create(owner, nameOf(owner, requester), seed, false);
        else load(set);
        whenReady(set, requester, action, dropped);
        return true;
    }

    public boolean ensureReady(Player requester, Consumer<PracticeGrounds> action) {
        return ensureReady(requester, null, action, () -> { });
    }

    /** Makes sure a slot is free, unloading an empty, idle set if all are taken. */
    public boolean reserveSlot() {
        if (used() < settings.getMaxLoadedSets()) return true;
        Optional<PracticeGrounds> victim = evictable();
        if (victim.isEmpty()) return false;
        plugin.getLogger().info("Practice set " + victim.get().getId() + " unloads to free a slot");
        unload(victim.get(), true);
        return true;
    }

    private Optional<PracticeGrounds> evictable() {
        long now = System.currentTimeMillis();
        return byOwner.values().stream()
                .filter(set -> set.getState() == State.READY && set.waiters.isEmpty() && set.players().isEmpty()
                        && now - set.getLastUsed() >= EVICT_MIN_IDLE_MS)
                .min(Comparator.comparingLong(PracticeGrounds::getLastUsed));
    }

    public String fullMessage(boolean hasSet) {
        String names = byId.values().stream().filter(PracticeSets::holdsSlot).map(PracticeGrounds::getOwnerName)
                .distinct().collect(Collectors.joining(", "));
        return "All " + settings.getMaxLoadedSets() + " practice slots are in use (" + names + ")."
                + (hasSet ? " Your worlds are saved; try again in a few minutes." : " Try again in a few minutes.");
    }

    /** Runs {@code action} for the player when the set is ready, showing the build progress until then. */
    public void whenReady(PracticeGrounds set, Player player, Consumer<PracticeGrounds> action, Runnable dropped) {
        if (set.isReady()) {
            action.accept(set);
            return;
        }
        List<Waiter> replaced = set.waiters.stream().filter(waiter -> waiter.player.equals(player.getUniqueId()))
                .collect(Collectors.toList());
        set.waiters.removeAll(replaced);
        replaced.forEach(waiter -> waiter.dropped.run());
        set.waiters.add(new Waiter(player.getUniqueId(), action, dropped));
        if (set.bossBar == null) set.bossBar = Bukkit.createBossBar("", BarColor.GREEN, BarStyle.SEGMENTED_10);
        set.bossBar.addPlayer(player);
        updateBar(set);
        player.sendMessage(ChatColor.YELLOW + waitingMessage(set));
    }

    /** Stops waiting on any set for a player who left. */
    public void forgetWaiter(UUID uuid) {
        for (PracticeGrounds set : byId.values()) {
            set.waiters.removeIf(waiter -> waiter.player.equals(uuid));
            if (set.bossBar == null) continue;
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) set.bossBar.removePlayer(player);
        }
    }

    public boolean isWaiting(UUID uuid) {
        return byId.values().stream().anyMatch(set -> set.waiters.stream().anyMatch(waiter -> waiter.player.equals(uuid)));
    }

    private String waitingMessage(PracticeGrounds set) {
        int ahead = ahead(set);
        if (ahead > 0) {
            return "Your practice worlds are queued behind " + ahead + " other job" + (ahead == 1 ? "" : "s")
                    + ". You'll go in when they're ready.";
        }
        switch (set.getState()) {
            case UNLOADING:
                return "Your practice worlds are being saved; they'll load again right after.";
            case LOADING:
                return "Loading your practice worlds...";
            case REBUILDING:
                return "Rebuilding your practice worlds. You'll go in when they're ready.";
            default:
                return isFresh(set) ? "Building your practice worlds. This takes a few seconds; you'll go in when they're ready."
                        : "Loading your practice worlds...";
        }
    }

    private boolean isFresh(PracticeGrounds set) {
        return pendingDeletes.contains(set.getId());
    }

    private void updateBar(PracticeGrounds set) {
        if (set.bossBar == null) return;
        int ahead = ahead(set);
        String title;
        if (ahead > 0) title = "Practice worlds: queued, " + ahead + " ahead";
        else if (set.getState() == State.UNLOADING) title = "Practice worlds: saving";
        else if (set.getState() == State.REBUILDING) title = "Practice worlds: rebuilding";
        else title = "Practice worlds: " + (isFresh(set) ? "building" : "loading");
        set.bossBar.setTitle(ChatColor.GREEN + title);
        set.bossBar.setProgress(Math.max(0, Math.min(1, set.getProgress() / 100.0)));
    }

    private void refreshBars() {
        byId.values().forEach(this::updateBar);
    }

    private static void hideBar(PracticeGrounds set) {
        if (set.bossBar == null) return;
        set.bossBar.removeAll();
        set.bossBar = null;
    }

    private void progress(PracticeGrounds set, int percent) {
        set.setProgress(percent);
        updateBar(set);
    }

    /* ==========================================================
     *                      Lifecycle
     * ========================================================== */

    /** Starts building a new set for {@code owner}; the caller makes sure a slot is free. */
    PracticeGrounds create(UUID owner, String ownerName, Long seed, boolean rebuild) {
        String id = newId();
        long now = System.currentTimeMillis();
        PracticeGrounds set = new PracticeGrounds(plugin, id, owner, ownerName, seed != null ? seed : random.nextLong(), now);
        set.setState(rebuild ? State.REBUILDING : State.QUEUED);
        byOwner.put(owner, set);
        byId.put(id, set);
        pendingDeletes.add(id);
        save();
        build(set, true);
        return set;
    }

    private void load(PracticeGrounds set) {
        set.setState(State.QUEUED);
        build(set, false);
    }

    private void build(PracticeGrounds set, boolean fresh) {
        String id = set.getId();
        long seed = set.getSeed();
        set.setProgress(0);
        WorldOps.Job job = ops.job((fresh ? "build " : "load ") + id)
                .onStart(() -> {
                    if (set.getState() == State.QUEUED) set.setState(fresh ? State.CREATING : State.LOADING);
                    refreshBars();
                })
                .step("overworld", () -> {
                    ops.addOrImport(PracticeGrounds.worldName(id, World.Environment.NORMAL), World.Environment.NORMAL, seed, fresh);
                    progress(set, 25);
                })
                .step("nether", () -> {
                    ops.addOrImport(PracticeGrounds.worldName(id, World.Environment.NETHER), World.Environment.NETHER, seed, false);
                    progress(set, 45);
                })
                .step("end", () -> {
                    ops.addOrImport(PracticeGrounds.worldName(id, World.Environment.THE_END), World.Environment.THE_END, seed, false);
                    progress(set, 60);
                })
                .step("borders", () -> {
                    set.configure(settings, mvWorldManager);
                    progress(set, 75);
                })
                .async("entry", done -> {
                    set.link(portalManager);
                    Location spawn = set.overworld().getSpawnLocation();
                    PracticeGrounds.loadAround(set.overworld(), spawn.getBlockX() >> 4, spawn.getBlockZ() >> 4, 1)
                            .whenComplete((ignored, error) -> sync(done));
                })
                .step("ready", () -> ready(set))
                .onFailure(error -> failed(set, fresh));
        set.job = job;
        job.submit();
        refreshBars();
    }

    private void ready(PracticeGrounds set) {
        if (set.getState() == State.DELETING) return;
        set.setState(State.READY);
        set.setProgress(100);
        set.job = null;
        pendingDeletes.remove(set.getId());
        set.touch();
        save();
        plugin.getLogger().info("Practice set " + set.getId() + " of " + set.getOwnerName() + " is ready (seed "
                + set.getSeed() + ", chunks loaded " + set.overworld().getChunkCount() + "/" + set.nether().getChunkCount()
                + "/" + set.end().getChunkCount() + ", " + used() + "/" + settings.getMaxLoadedSets() + " slots used)");
        hideBar(set);
        List<Waiter> waiting = new ArrayList<>(set.waiters);
        set.waiters.clear();
        waiting.forEach(waiter -> {
            if (Bukkit.getPlayer(waiter.player) != null) waiter.action.accept(set);
        });
    }

    private void failed(PracticeGrounds set, boolean fresh) {
        set.job = null;
        if (fresh) {
            dropWaiters(set, "Your practice worlds couldn't be built. See the server log.");
            delete(set, "it could not be built");
            return;
        }
        set.loadFailed = true;
        dropWaiters(set, LOAD_FAILED);
        teardown(set, false);
    }

    private void dropWaiters(PracticeGrounds set, String message) {
        List<Waiter> waiting = new ArrayList<>(set.waiters);
        set.waiters.clear();
        hideBar(set);
        waiting.forEach(waiter -> {
            Player player = Bukkit.getPlayer(waiter.player);
            if (player == null) return;
            if (message != null) player.sendMessage(ChatColor.RED + message);
            waiter.dropped.run();
        });
    }

    /** Saves and unloads a loaded set; it loads again the next time someone goes in. */
    public void unload(PracticeGrounds set, boolean evicted) {
        if (set.getState() != State.READY) return;
        teardown(set, evicted);
    }

    // Also undoes a load that failed partway, so it has no READY check
    private void teardown(PracticeGrounds set, boolean evicted) {
        set.setState(State.UNLOADING);
        set.slotReleased = evicted;
        hooks.releasing(set);
        later(DRAIN_TICKS, () -> unloadWorlds(set));
    }

    private void unloadWorlds(PracticeGrounds set) {
        if (set.getState() != State.UNLOADING) return;
        WorldOps.Job job = ops.job("unload " + set.getId());
        set.job = job;
        job.step("unlink", () -> unlink(set.getId()));
        set.worldNames().forEach(name -> job.step("save " + name, () -> ops.unload(name, true)));
        job.step("done", () -> unloaded(set)).onFailure(error -> {
            set.job = null;
            plugin.getLogger().warning("Practice set " + set.getId() + " did not unload; trying again in " + SWEEP_TICKS / 20 + " s");
            later(SWEEP_TICKS, () -> unloadWorlds(set));
        }).submit();
        refreshBars();
    }

    private void unloaded(PracticeGrounds set) {
        boolean evicted = set.slotReleased;
        boolean broken = set.loadFailed;
        set.setState(State.UNLOADED);
        set.slotReleased = false;
        set.loadFailed = false;
        set.job = null;
        set.emptySince = 0;
        set.shortGrace = false;
        plugin.getLogger().info("Practice set " + set.getId() + " unloaded");
        save();
        if (set.waiters.isEmpty()) return;
        if (broken) {
            dropWaiters(set, LOAD_FAILED);
        } else if (!evicted || reserveSlot()) {
            load(set);
            updateBar(set);
        } else {
            dropWaiters(set, fullMessage(true));
        }
    }

    /** Deletes a set's worlds for good. */
    public void delete(PracticeGrounds set, String reason) {
        if (set.getState() == State.DELETING) return;
        plugin.getLogger().info("Deleting practice set " + set.getId() + " of " + set.getOwnerName() + ": " + reason);
        if (set.job != null) set.job.cancel();
        set.job = null;
        set.setState(State.DELETING);
        byOwner.remove(set.getOwner(), set);
        pendingDeletes.add(set.getId());
        dropWaiters(set, null);
        hooks.releasing(set);
        hooks.forgetting(set);
        save();
        if (set.isAnyLoaded()) later(DRAIN_TICKS, () -> purge(set.getId()));
        else purge(set.getId());
    }

    /** Replaces a set with a new, already building one; the caller has moved everyone out. */
    public PracticeGrounds rebuild(PracticeGrounds old, Long seed) {
        delete(old, "rebuilt");
        return create(old.getOwner(), old.getOwnerName(), seed, true);
    }

    /** Hands a set to a new owner, who must not have one. */
    public void transferOwner(PracticeGrounds set, UUID owner) {
        byOwner.remove(set.getOwner(), set);
        set.setOwner(owner);
        set.setOwnerName(nameOf(owner, null));
        byOwner.put(owner, set);
        save();
    }

    /** Starts the shorter idle countdown for a set whose players left for a run. */
    public void releasedForRun(PracticeGrounds set) {
        set.shortGrace = true;
        set.setLastUsed(System.currentTimeMillis());
        if (set.players().isEmpty()) set.emptySince = System.currentTimeMillis();
    }

    // Unloads what is still loaded without saving, then deletes the folders off the main thread
    private void purge(String id) {
        if (!purging.add(id)) return;
        List<String> names = PracticeGrounds.worldNames(id);
        WorldOps.Job job = ops.job("delete " + id);
        names.forEach(name -> job.step("unload " + name, () -> ops.unload(name, false)));
        job.step("unlink", () -> unlink(id))
                .async("folders", done -> {
                    ops.deleteFolders(names).whenComplete((ok, error) -> sync(() -> {
                        purging.remove(id);
                        if (Boolean.TRUE.equals(ok)) {
                            byId.remove(id);
                            pendingDeletes.remove(id);
                            plugin.getLogger().info("Practice set " + id + " deleted");
                        } else {
                            plugin.getLogger().warning("Practice set " + id + " could not be fully deleted; retrying later");
                        }
                        save();
                    }));
                    done.run();
                })
                .onFailure(error -> purging.remove(id))
                .submit();
    }

    private void unlink(String id) {
        PracticeGrounds.unlink(portalManager, id);
        scrubPortalSections();
    }

    private String newId() {
        File container = Bukkit.getWorldContainer();
        while (true) {
            StringBuilder id = new StringBuilder();
            for (int i = 0; i < 6; i++) id.append(ID_CHARS.charAt(random.nextInt(ID_CHARS.length())));
            String candidate = id.toString();
            boolean taken = byId.containsKey(candidate) || pendingDeletes.contains(candidate)
                    || PracticeGrounds.worldNames(candidate).stream().anyMatch(name -> new File(container, name).exists());
            if (!taken) return candidate;
        }
    }

    /* ==========================================================
     *                      Sweep
     * ========================================================== */

    // Unloads idle sets, deletes old ones, and retries deletes that failed
    private void sweep() {
        long now = System.currentTimeMillis();
        for (PracticeGrounds set : new ArrayList<>(byOwner.values())) {
            if (set.getState() != State.READY) continue;
            if (!set.players().isEmpty()) {
                set.setLastUsed(now);
                set.emptySince = 0;
                continue;
            }
            if (!set.waiters.isEmpty()) continue;
            if (set.emptySince == 0) {
                set.emptySince = now;
                continue;
            }
            long grace = set.shortGrace ? settings.unloadAfterRunStartMillis() : settings.unloadAfterMillis();
            if (now - set.emptySince < grace) continue;
            plugin.getLogger().info("Practice set " + set.getId() + " has been empty for "
                    + (now - set.emptySince) / 1000 + " s, unloading");
            unload(set, false);
        }
        expire(now);
        if (++sweeps % PURGE_RETRY_SWEEPS == 0) {
            pendingDeletes.stream()
                    .filter(id -> !purging.contains(id) && byId(id).map(set -> set.getState() == State.DELETING).orElse(true))
                    .collect(Collectors.toList()).forEach(this::purge);
        }
        unloadStrays(false);
        save();
    }

    private void expire(long now) {
        if (readOnly) return;
        for (PracticeGrounds set : new ArrayList<>(byId.values())) {
            if (set.getState() == State.UNLOADED && now - set.getLastUsed() >= settings.deleteAfterMillis()) {
                delete(set, "unused for " + settings.getDeleteAfterHours() + " hours");
            }
        }
        List<PracticeGrounds> stored = byId.values().stream().filter(set -> set.getState() != State.DELETING)
                .sorted(Comparator.comparingLong(PracticeGrounds::getLastUsed)).collect(Collectors.toList());
        int excess = stored.size() - settings.getMaxStoredSets();
        for (PracticeGrounds set : stored) {
            if (excess <= 0) break;
            if (set.getState() != State.UNLOADED) continue;
            delete(set, "more than " + settings.getMaxStoredSets() + " sets are stored");
            excess--;
        }
    }

    // A practice world loaded with no set to show for it, say by Multiverse at startup
    private void unloadStrays(boolean now) {
        for (World world : new ArrayList<>(Bukkit.getWorlds())) {
            String name = world.getName();
            Optional<String> id = PracticeGrounds.idOf(name);
            if (id.isEmpty() || purging.contains(id.get()) || straysUnloading.contains(name)) continue;
            PracticeGrounds set = byId.get(id.get());
            boolean expected = set != null && set.getState() != State.UNLOADED;
            if (expected || !world.getPlayers().isEmpty()) continue;
            boolean save = set != null;
            plugin.getLogger().warning("Unloading stray practice world " + name);
            if (now) {
                try {
                    ops.unload(name, save);
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.WARNING, "Could not unload " + name, e);
                }
                continue;
            }
            straysUnloading.add(name);
            ops.job("unload stray " + name).step("unload", () -> {
                straysUnloading.remove(name);
                if (Bukkit.getWorld(name) != null && Bukkit.getWorld(name).getPlayers().isEmpty()) ops.unload(name, save);
            }).onFailure(error -> straysUnloading.remove(name)).submit();
        }
    }

    /* ==========================================================
     *                      Startup and shutdown
     * ========================================================== */

    /** Cleans up practice worlds left from before the restart; loads nothing. */
    public void startup() {
        migrateLegacy();
        unloadStrays(true);
        for (String name : new ArrayList<>(mvWorldManager.getUnloadedWorlds())) {
            if (PracticeGrounds.isPracticeName(name)) mvWorldManager.removeWorldFromConfig(name);
        }
        scrubPortalLinks();
        scrubPortalSections();
        new ArrayList<>(pendingDeletes).forEach(this::purge);
        deleteOrphanFolders();
        expire(System.currentTimeMillis());
        save();
        sweepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::sweep, SWEEP_TICKS, SWEEP_TICKS);
        long stored = byId.values().stream().filter(set -> set.getState() != State.DELETING).count();
        plugin.getLogger().info("Practice sets: " + stored + " stored, " + pendingDeletes.size()
                + " to delete, up to " + settings.getMaxLoadedSets() + " loaded at once");
    }

    private void migrateLegacy() {
        File container = Bukkit.getWorldContainer();
        List<String> found = PracticeGrounds.LEGACY_NAMES.stream().filter(name -> Bukkit.getWorld(name) != null
                || mvWorldManager.getMVWorld(name) != null || mvWorldManager.getUnloadedWorlds().contains(name)
                || new File(container, name).exists()).collect(Collectors.toList());
        if (found.isEmpty()) return;
        plugin.getLogger().info("Removing the old shared practice grounds: " + String.join(", ", found));
        for (String name : PracticeGrounds.LEGACY_NAMES) {
            try {
                ops.unload(name, false);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not unload " + name, e);
            }
        }
        ops.deleteFolders(PracticeGrounds.LEGACY_NAMES).thenAccept(ok -> plugin.getLogger().info(ok
                ? "Old practice grounds deleted" : "Some old practice grounds folders could not be deleted"));
    }

    private void scrubPortalLinks() {
        scrubLinks(portalManager.getWorldLinks(), PortalType.NETHER);
        scrubLinks(portalManager.getEndWorldLinks(), PortalType.ENDER);
    }

    private void scrubLinks(Map<String, String> links, PortalType type) {
        new HashMap<>(links).forEach((from, to) -> {
            boolean practice = PracticeGrounds.isPracticeName(from) || PracticeGrounds.isPracticeName(to);
            if (practice && Bukkit.getWorld(from) == null) portalManager.removeWorldLink(from, to, type);
        });
    }

    // Removing a link leaves an empty section per world behind, which would pile up with every new set
    private void scrubPortalSections() {
        try {
            Field field = MultiverseNetherPortals.class.getDeclaredField("MVNPConfiguration");
            field.setAccessible(true);
            FileConfiguration config = (FileConfiguration) field.get(portalManager);
            ConfigurationSection worlds = config == null ? null : config.getConfigurationSection("worlds");
            if (worlds == null) return;
            boolean changed = false;
            for (String name : worlds.getKeys(false)) {
                if (!PracticeGrounds.isPracticeName(name)) continue;
                ConfigurationSection links = worlds.getConfigurationSection(name + ".portalgoesto");
                boolean empty = links == null || links.getKeys(false).isEmpty();
                if (empty && worlds.getConfigurationSection(name) != null
                        && worlds.getConfigurationSection(name).getKeys(false).stream().allMatch("portalgoesto"::equals)) {
                    worlds.set(name, null);
                    changed = true;
                }
            }
            if (changed) portalManager.saveMVNPConfig();
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().log(Level.FINE, "Could not tidy the Multiverse-NetherPortals config", e);
        }
    }

    // Recently used folders stay, in case practice.yml lost track of a set someone still uses
    private void deleteOrphanFolders() {
        if (readOnly) return;
        File[] folders = Bukkit.getWorldContainer().listFiles(File::isDirectory);
        if (folders == null) return;
        long now = System.currentTimeMillis();
        List<String> orphans = new ArrayList<>();
        List<String> kept = new ArrayList<>();
        for (File folder : folders) {
            String name = folder.getName();
            Optional<String> id = PracticeGrounds.idOf(name);
            if (id.isEmpty() || byId.containsKey(id.get()) || pendingDeletes.contains(id.get()) || Bukkit.getWorld(name) != null) continue;
            long touched = Math.max(folder.lastModified(), new File(folder, "level.dat").lastModified());
            if (complete && now - touched >= settings.deleteAfterMillis()) orphans.add(name);
            else kept.add(name);
        }
        if (!kept.isEmpty()) {
            plugin.getLogger().warning((complete ? "Keeping practice world folders no set owns, used in the last "
                    + settings.getDeleteAfterHours() + " hours: " : "practice.yml is missing or incomplete, so these"
                    + " practice world folders are kept: ") + String.join(", ", kept));
        }
        if (orphans.isEmpty()) return;
        plugin.getLogger().info("Deleting practice world folders no set owns: " + String.join(", ", orphans));
        ops.deleteFolders(orphans);
    }

    /** Parties of sets in use at the last shutdown, handed out once to restore. */
    public Map<UUID, List<UUID>> takeSavedParties() {
        Map<UUID, List<UUID>> parties = new LinkedHashMap<>();
        byId.values().forEach(set -> {
            if (set.savedParty.size() > 1) parties.put(set.getOwner(), List.copyOf(set.savedParty));
            set.savedParty.clear();
        });
        return parties;
    }

    /** Writes idle times and parties and stops world work; the server saves loaded worlds itself. */
    public void shutdown(Function<UUID, List<UUID>> partyOfOwner) {
        if (sweepTask != null) sweepTask.cancel();
        ops.shutdown();
        long now = System.currentTimeMillis();
        for (PracticeGrounds set : byId.values()) {
            hideBar(set);
            set.waiters.clear();
            set.savedParty.clear();
            if (set.getState() != State.READY || set.players().isEmpty()) continue;
            set.setLastUsed(now);
            List<UUID> party = partyOfOwner.apply(set.getOwner());
            if (party.size() > 1) set.savedParty.addAll(party);
        }
        save();
    }

    /** Writes practice.yml if anything changed, keeping the settings as they are in the file. */
    public void save() {
        if (readOnly) return;
        YamlConfiguration out = new YamlConfiguration();
        out.options().header(HEADER);
        out.set("version", VERSION);
        ConfigurationSection settingsOut = out.createSection("settings");
        ConfigurationSection settingsIn = currentSettings();
        for (String key : settingsIn.getKeys(true)) {
            if (!settingsIn.isConfigurationSection(key)) settingsOut.set(key, settingsIn.get(key));
        }
        PracticeSettings.fillDefaults(settingsOut);
        ConfigurationSection setsOut = out.createSection("sets");
        for (PracticeGrounds set : byId.values()) {
            if (set.getState() == State.DELETING || pendingDeletes.contains(set.getId())) continue;
            ConfigurationSection entry = setsOut.createSection(set.getId());
            entry.set("owner", set.getOwner().toString());
            entry.set("owner-name", set.getOwnerName());
            entry.set("seed", set.getSeed());
            entry.set("created", set.getCreated());
            entry.set("last-used", set.getLastUsed());
            if (set.getOverworldHalf() > 0) entry.set("overworld-half", set.getOverworldHalf());
            if (!set.savedParty.isEmpty()) {
                entry.set("party", set.savedParty.stream().map(UUID::toString).collect(Collectors.toList()));
            }
        }
        out.set("pending-deletes", new ArrayList<>(pendingDeletes));
        String text = out.saveToString();
        if (text.equals(lastSaved)) return;
        Path target = file.toPath();
        Path temp = target.resolveSibling("practice.yml.tmp");
        try {
            Files.createDirectories(target.getParent());
            Files.write(temp, text.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            lastSaved = text;
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save practice.yml", e);
        }
    }

    // Edits made while the server runs apply at the next start, so they are kept
    private ConfigurationSection currentSettings() {
        if (!file.exists()) return knownSettings;
        YamlConfiguration current = new YamlConfiguration();
        try {
            current.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            setAside("practice.yml stopped parsing, so it is written again with the last settings that did", e);
            lastSaved = null;
            return knownSettings;
        }
        ConfigurationSection section = current.getConfigurationSection("settings");
        if (section != null) knownSettings = section;
        return knownSettings;
    }

    /* ==========================================================
     *                      Helpers
     * ========================================================== */

    private void sync(Runnable task) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, task);
    }

    private void later(long ticks, Runnable task) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, task, ticks);
    }

    private static String nameOf(UUID uuid, Player fallback) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
        if (offline.getName() != null) return offline.getName();
        return fallback != null ? fallback.getName() : uuid.toString().substring(0, 8);
    }

    private static UUID parseUuid(String text) {
        if (text == null) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
