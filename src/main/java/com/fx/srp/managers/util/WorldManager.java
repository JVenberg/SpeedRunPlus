package com.fx.srp.managers.util;

import com.fx.srp.util.Tasks;
import com.fx.srp.SpeedRunPlus;
import com.fx.srp.config.Settings;
import com.fx.srp.managers.practice.PracticeGrounds;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.model.seed.SeedPick;
import com.fx.srp.model.seed.SelectedSeed;
import com.onarandombox.MultiverseCore.api.MVWorldManager;
import com.onarandombox.MultiverseCore.api.MultiverseWorld;
import com.onarandombox.MultiverseNetherPortals.MultiverseNetherPortals;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.PortalType;
import org.bukkit.World;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;
import org.bukkit.util.Consumer;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Handles creation, management, and deletion of speedrun worlds for players.
 *
 * <p>This class relies on Multiverse-Core and Multiverse-Nether-Portals to manage
 * multiple isolated world sets per player. Each player can have an Overworld, Nether,
 * and End world linked together. It also ensures leftover worlds from previous sessions
 * are cleaned up on plugin initialization.</p>
 *
 * <p>Main responsibilities:</p>
 * <ul>
 *     <li>Create world sets for one or more players with optional seeds.</li>
 *     <li>Delete world sets for speedrunners and clean up resources.</li>
 *     <li>Link and unlink worlds for proper portal traversal.</li>
 *     <li>Ensure unique world names to prevent collisions.</li>
 * </ul>
 */
public class WorldManager {

    private static final long SET_GAP_TICKS = 40L;

    private final Settings settings;
    private final SpeedRunPlus plugin;

    private final MVWorldManager mvWorldManager;
    private final MultiverseNetherPortals portalManager;
    private final SeedManager seedManager;

    /**
     * Represents a player's set of worlds: Overworld, Nether, End.
     * Provides the spawn location for teleportation purposes.
     */
    @Getter
    public static class WorldSet {
        private final MultiverseWorld overworld;
        private final MultiverseWorld nether;
        private final MultiverseWorld end;
        private final Location spawn;
        private final SeedCategory.SeedType seedType;

        /**
         * Constructs a set of worlds with a default spawn point.
         *
         * @param overworld The {@code MultiverseWorld} overworld.
         * @param nether The {@code MultiverseWorld} nether.
         * @param end The {@code MultiverseWorld} end.
         * @param seedType The filtered {@link SeedCategory.SeedType} used for this world set's
         *                 seed, or {@code null} if an explicit seed was supplied or filtered
         *                 seeds are disabled.
         */
        public WorldSet(MultiverseWorld overworld, MultiverseWorld nether, MultiverseWorld end,
                        SeedCategory.SeedType seedType) {
            this.overworld = overworld;
            this.nether = nether;
            this.end = end;
            this.spawn = overworld.getSpawnLocation();
            this.seedType = seedType;
        }

        public boolean contains(String worldName) {
            return overworld.getName().equals(worldName)
                    || nether.getName().equals(worldName)
                    || end.getName().equals(worldName);
        }
    }

    /**
     * Constructs the world manager and removes leftover SRP worlds from previous sessions.
     *
     * @param plugin The main plugin instance.
     * @param keep   names of worlds that belong to saved runs and must survive the cleanup
     */
    public WorldManager(SpeedRunPlus plugin, SeedManager seedManager, Set<String> keep) {
        this.mvWorldManager = plugin.getMvWorldManager();
        this.portalManager = plugin.getPortalManager();
        this.plugin = plugin;
        this.settings = plugin.getSettings();

        // Seed manager
        this.seedManager = seedManager;

        warnIfPrefixesOverlap();

        // Cleanup leftover worlds
        cleanupLeftoverSrpWorlds(keep);
    }

    /**
     * Finds the worlds of a run saved before a restart, linking their portals again.
     *
     * @return the world set, or empty if any of the worlds is gone
     */
    public Optional<WorldSet> loadWorldSet(String overworldName, String netherName, String endName,
                                           SeedCategory.SeedType seedType) {
        MultiverseWorld overworld = mvWorldManager.getMVWorld(overworldName);
        MultiverseWorld nether = mvWorldManager.getMVWorld(netherName);
        MultiverseWorld end = mvWorldManager.getMVWorld(endName);
        if (overworld == null || nether == null || end == null) return Optional.empty();
        linkWorlds(overworldName, netherName, endName);
        return Optional.of(new WorldSet(overworld, nether, end, seedType));
    }

    /**
     * Get owning player UUID.
     *
     * @param world the world.
     *
     * <p>Extracts the owning player UUID from the world's name.</p>
     */
    public Optional<UUID> getWorldOwnerUUID(World world) {
        // Must be an active speedrun world
        if (!isSpeedrunWorld(world)) return Optional.empty();

        // Remove the configured prefix
        int prefixLength;
        switch (world.getEnvironment()) {
            case NORMAL: prefixLength = settings.overworldPrefix.length(); break;
            case NETHER: prefixLength = settings.netherPrefix.length(); break;
            case THE_END: prefixLength = settings.endPrefix.length(); break;
            default: return Optional.empty();
        }

        // Ensure the world name is not just the prefix
        String worldName = world.getName();
        if (worldName.length() <= prefixLength) return Optional.empty();

        // Remove the prefix and any suffix if present
        String uuidString = world.getName().substring(prefixLength).split("_")[0];

        // Build a UUID
        try {
            return Optional.of(UUID.fromString(uuidString));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /* ==========================================================
     *                 WORLD CREATION (N PLAYERS)
     * ========================================================== */
    /** Creates worlds for the players from a seed picked by the configured weights, or by Minecraft. */
    public void createWorldsForPlayers(Collection<Player> players, Consumer<Map<UUID, WorldSet>> callback) {
        SelectedSeed selected = seedManager.selectSeed();
        createWorlds(players, selected != null ? selected.getSeed() : null,
                selected != null ? selected.getType() : null, callback);
    }

    /**
     * Creates worlds for the given players from a seed of the requested type, fetched first if needed.
     *
     * @param players   players to create worlds for
     * @param pick      the seed type, or none to pick one by the configured weights, and whether it is OP
     * @param notify    receives a message when the requested type could not be used
     * @param callback  receives the created world sets on the main thread
     */
    public void createWorldsForPlayers(
            Collection<Player> players,
            SeedPick pick,
            Consumer<String> notify,
            Consumer<Map<UUID, WorldSet>> callback
    ) {
        seedManager.resolveSeed(pick, notify, selected ->
                createWorlds(players, selected.getSeed(), selected.getType(), callback)
        );
    }

    /** Creates fresh worlds for the players from the seed and seed type of an existing world set. */
    public void recreateWorlds(Collection<Player> players, WorldSet like, Consumer<Map<UUID, WorldSet>> callback) {
        createWorlds(players, like.getOverworld().getSeed(), like.getSeedType(), callback);
    }

    private void createWorlds(
            Collection<Player> players,
            Long seed,
            SeedCategory.SeedType seedType,
            Consumer<Map<UUID, WorldSet>> callback
    ) {
        Map<UUID, WorldSet> sets = new ConcurrentHashMap<>();
        AtomicInteger done = new AtomicInteger(0);
        int total = players.size();
        // One random seed when none is given, so every player in a battle shares it
        String seedString = String.valueOf(seed != null ? seed : ThreadLocalRandom.current().nextLong());
        long delay = 0L;

        // Ticks between sets let the server catch up on chunk and light work
        for (Player player : players) {
            Tasks.later(() -> {
                WorldSet set = createWorldSet(player, seedString, seedType);

                Tasks.run(() -> {
                    sets.put(player.getUniqueId(), set);

                    if (done.incrementAndGet() == total) {
                        callback.accept(sets);
                    }
                });
            }, delay);
            delay += SET_GAP_TICKS;
        }
    }

    private WorldSet createWorldSet(Player player, String seed, SeedCategory.SeedType seedType) {
        // Determine world names
        UUID uuid = player.getUniqueId();
        String overworldName = getWorldName(settings.overworldPrefix + uuid);
        String netherName = getWorldName(settings.netherPrefix + uuid);
        String endName = getWorldName(settings.endPrefix + uuid);

        MultiverseWorld overworld = addRunWorld(overworldName, World.Environment.NORMAL, seed, true);
        // Nobody spawns in the nether, so skip Multiverse's synchronous spawn search
        MultiverseWorld nether = addRunWorld(netherName, World.Environment.NETHER, seed, false);
        nether.setRespawnToWorld(overworldName);
        MultiverseWorld end = addRunWorld(endName, World.Environment.THE_END, seed, true);
        end.setRespawnToWorld(overworldName);

        // Link the three world
        linkWorlds(overworldName, netherName, endName);

        return new WorldSet(overworld, nether, end, seedType);
    }

    // No spawn chunks: generating them while other worlds are created can deadlock 1.16.1 worldgen
    private MultiverseWorld addRunWorld(String name, World.Environment environment, String seed, boolean adjustSpawn) {
        mvWorldManager.addWorld(name, environment, seed, WorldType.NORMAL, true, null, adjustSpawn);
        MultiverseWorld world = mvWorldManager.getMVWorld(name);
        world.setKeepSpawnInMemory(false);
        return world;
    }

    /* ==========================================================
     *                  WORLD DELETION (N PLAYERS)
     * ========================================================== */
    /**
     * Deletes the speedrunners' world sets, each shared set once and skipping runners without one.
     *
     * @param speedrunners The speedrunners whose worlds are to be deleted.
     * @param callback     Callback invoked after all worlds are deleted.
     */
    public void deleteWorldsForPlayers(Collection<Speedrunner> speedrunners, Runnable callback) {
        deleteWorldSets(speedrunners.stream().map(Speedrunner::getWorldSet).filter(Objects::nonNull).distinct()
                .collect(Collectors.toList()), callback);
    }

    /** Deletes world sets, then runs the callback once all of them are gone. */
    public void deleteWorldSets(Collection<WorldSet> worldSets, Runnable callback) {
        AtomicInteger done = new AtomicInteger(0);
        int total = worldSets.size();

        worldSets.forEach(worldSet -> Tasks.run(() -> {
            deleteWorldSet(worldSet);

            Tasks.run(() -> {
                if (done.incrementAndGet() == total) {
                    callback.run();
                }
            });
        }));
    }

    private void deleteWorldSet(WorldSet worldSet) {
        // Get world names
        String overworldName = worldSet.overworld.getName();
        String netherName =worldSet.nether.getName();
        String endName = worldSet.end.getName();

        // Remove world links
        unlinkWorlds(overworldName, netherName, endName);

        mvWorldManager.deleteWorld(overworldName);
        mvWorldManager.deleteWorld(netherName);
        mvWorldManager.deleteWorld(endName);
    }

    private void cleanupLeftoverSrpWorlds(Set<String> keep) {
        mvWorldManager.getMVWorlds().forEach(world -> {
            String name = world.getName();

            if (!keep.contains(name) && isRunWorldName(name)) {
                Bukkit.getLogger().info("[SRP] Removing leftover world: " + name);
                mvWorldManager.deleteWorld(name);
            }
        });
    }

    /** Whether a world is named like a run world; practice worlds never are. */
    public boolean isRunWorldName(String name) {
        return !PracticeGrounds.isPracticeName(name) && runPrefixes().stream().anyMatch(name::startsWith);
    }

    private List<String> runPrefixes() {
        return List.of(settings.overworldPrefix, settings.netherPrefix, settings.endPrefix);
    }

    // Run cleanup tells practice worlds apart by name only
    private void warnIfPrefixesOverlap() {
        String practice = PracticeGrounds.PREFIX;
        for (String prefix : runPrefixes()) {
            if (practice.startsWith(prefix) || prefix.startsWith(practice)) {
                plugin.getLogger().severe("The world prefix \"" + prefix + "\" overlaps the practice worlds (\""
                        + practice + "\"). Choose a prefix that does not.");
            }
        }
    }

    /* ==========================================================
     *                       HELPERS
     * ========================================================== */
    private boolean isSpeedrunWorld(World world) {
        if (PracticeGrounds.isPracticeName(world.getName())) return false;

        // Only active worlds
        if (Bukkit.getWorld(world.getUID()) == null) return false;

        // Get the world as a Multiverse world (a speedrun world is always a Multiverse world)
        MultiverseWorld mvWorld = mvWorldManager.getMVWorld(world);
        if (mvWorld == null) return false;

        // Get the world environment (overworld, nether, end)
        World.Environment environment = mvWorld.getEnvironment();

        // The world name must have the configured prefixes
        switch (environment) {
            // Whether the world has the configured overworld prefix
            case NORMAL: return mvWorld.getName().startsWith(settings.overworldPrefix);

            // Whether the world has the configured nether prefix
            case NETHER: return mvWorld.getName().startsWith(settings.netherPrefix);

            // Whether the world has the configured end prefix
            case THE_END: return mvWorld.getName().startsWith(settings.endPrefix);

            default: return false;
        }
    }

    private void linkWorlds(String overworldName, String netherName, String endName) {
        portalManager.addWorldLink(overworldName, netherName, PortalType.NETHER);
        portalManager.addWorldLink(netherName, overworldName, PortalType.NETHER);
        portalManager.addWorldLink(overworldName, endName, PortalType.ENDER);
        portalManager.addWorldLink(endName, overworldName, PortalType.ENDER);
    }

    private void unlinkWorlds(String overworldName, String netherName, String endName) {
        portalManager.removeWorldLink(overworldName, netherName, PortalType.NETHER);
        portalManager.removeWorldLink(netherName, overworldName, PortalType.NETHER);
        portalManager.removeWorldLink(overworldName, endName, PortalType.ENDER);
        portalManager.removeWorldLink(endName, overworldName, PortalType.ENDER);
    }

    private String getWorldName(String baseName) {
        String name = baseName;
        int accumulator = 1;

        // Check Bukkit world registry – Multiverse loads worlds here
        while (Bukkit.getWorld(name) != null) {
            name = baseName + "_" + accumulator;
            accumulator++;
        }
        return name;
    }
}
