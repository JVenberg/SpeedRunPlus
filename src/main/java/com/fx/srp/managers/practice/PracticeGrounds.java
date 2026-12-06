package com.fx.srp.managers.practice;

import com.fx.srp.SpeedRunPlus;
import com.onarandombox.MultiverseCore.api.MVWorldManager;
import com.onarandombox.MultiverseCore.api.MultiverseWorld;
import com.onarandombox.MultiverseNetherPortals.MultiverseNetherPortals;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.PortalType;
import org.bukkit.StructureType;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldType;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * The shared practice worlds: a naturally generated overworld, nether and end, walled off by world borders.
 * They are Multiverse worlds whose names never match the run prefixes, so run cleanup leaves them alone.
 */
public class PracticeGrounds {

    public static final String OVERWORLD = "srp-practice-overworld";
    public static final String NETHER = "srp-practice-nether";
    public static final String END = "srp-practice-end";
    private static final List<String> NAMES = List.of(OVERWORLD, NETHER, END);

    private static final double MIN_OVERWORLD_HALF = 1500;
    private static final double MAX_OVERWORLD_HALF = 3000;
    private static final double NETHER_SIZE = 4000;
    private static final double END_SIZE = 512;

    private final SpeedRunPlus plugin;
    private final MVWorldManager mvWorldManager;
    private final MultiverseNetherPortals portalManager;
    private final File stateFile;
    private final Random random = new Random();

    /** Bumped on every rebuild, so players who logged off in an older set go to the lobby. */
    @Getter private int generation;
    @Getter private long seed;
    @Getter private boolean busy;
    private Location entry;

    public PracticeGrounds(SpeedRunPlus plugin) {
        this.plugin = plugin;
        this.mvWorldManager = plugin.getMvWorldManager();
        this.portalManager = plugin.getPortalManager();
        this.stateFile = new File(plugin.getDataFolder(), "practice.yml");
        YamlConfiguration state = YamlConfiguration.loadConfiguration(stateFile);
        this.generation = state.getInt("generation", 0);
        this.seed = state.getLong("seed", 0L);
        if (exists()) link();
    }

    /** Whether all three worlds are loaded. */
    public boolean exists() {
        return NAMES.stream().allMatch(name -> Bukkit.getWorld(name) != null && mvWorldManager.getMVWorld(name) != null);
    }

    public static boolean isGroundsWorld(World world) {
        return world != null && NAMES.contains(world.getName());
    }

    /** Whether {@code world} is one of the grounds as they are now, not one a rebuild replaced or is replacing. */
    public boolean isCurrent(World world) {
        return !busy && isGroundsWorld(world) && world.equals(Bukkit.getWorld(world.getName())) && exists();
    }

    public World overworld() {
        return Bukkit.getWorld(OVERWORLD);
    }

    public World nether() {
        return Bukkit.getWorld(NETHER);
    }

    public World end() {
        return Bukkit.getWorld(END);
    }

    /** A safe spot at the overworld spawn. */
    public Location entry() {
        World world = overworld();
        if (entry == null || entry.getWorld() != world) {
            Location spawn = world.getSpawnLocation();
            Block ground = world.getHighestBlockAt(spawn.getBlockX(), spawn.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
            entry = new Location(world, ground.getX() + 0.5, ground.getY() + 1.0, ground.getZ() + 0.5, spawn.getYaw(), 0f);
        }
        return entry.clone();
    }

    /** Generates the spawn chunks off the main thread, then hands over {@link #entry()} on the main thread. */
    public void entry(Consumer<Location> callback) {
        World world = overworld();
        Location spawn = world.getSpawnLocation();
        loadAround(world, spawn.getBlockX() >> 4, spawn.getBlockZ() >> 4, 1).whenComplete((ignored, error) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (world.equals(overworld())) callback.accept(entry());
                }));
    }

    /** Loads, generating if needed, the chunks within {@code radius} of a chunk without blocking the main thread. */
    public static CompletableFuture<Void> loadAround(World world, int chunkX, int chunkZ, int radius) {
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) loads.add(world.getChunkAtAsync(chunkX + dx, chunkZ + dz, true));
        }
        return CompletableFuture.allOf(loads.toArray(new CompletableFuture[0])).orTimeout(30, TimeUnit.SECONDS);
    }

    /**
     * Builds the worlds over a few ticks, deleting any partial set first.
     *
     * @param done run on the main thread once the worlds are ready, with {@code true} on success
     */
    public void create(Consumer<Boolean> done) {
        if (busy) return;
        busy = true;
        entry = null;
        long newSeed = random.nextLong();
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                deleteWorlds();
                addWorld(OVERWORLD, World.Environment.NORMAL, newSeed);
            } catch (RuntimeException e) {
                fail(done, e);
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    addWorld(NETHER, World.Environment.NETHER, newSeed);
                } catch (RuntimeException e) {
                    fail(done, e);
                    return;
                }
                Bukkit.getScheduler().runTask(plugin, () -> {
                    try {
                        addWorld(END, World.Environment.THE_END, newSeed);
                        configure();
                        link();
                        seed = newSeed;
                        generation++;
                        saveState();
                    } catch (RuntimeException e) {
                        fail(done, e);
                        return;
                    }
                    busy = false;
                    done.accept(exists());
                });
            });
        });
    }

    /** Marks the grounds busy while players are moved out before a rebuild. */
    public void setBusy(boolean busy) {
        this.busy = busy;
    }

    private void fail(Consumer<Boolean> done, RuntimeException e) {
        plugin.getLogger().log(Level.SEVERE, "[SRP] Could not build the practice grounds", e);
        if (exists()) link();
        busy = false;
        done.accept(false);
    }

    private void addWorld(String name, World.Environment environment, long worldSeed) {
        // Only the overworld spawn is used, and the safe-spawn search stalls the nether for seconds
        boolean adjustSpawn = environment == World.Environment.NORMAL;
        if (!mvWorldManager.addWorld(name, environment, String.valueOf(worldSeed), WorldType.NORMAL, true, null, adjustSpawn)) {
            throw new IllegalStateException("Multiverse could not create " + name);
        }
    }

    private void configure() {
        NAMES.forEach(name -> {
            MultiverseWorld mvWorld = mvWorldManager.getMVWorld(name);
            mvWorld.setGameMode(GameMode.SURVIVAL);
            mvWorld.setKeepSpawnInMemory(false);
            if (!OVERWORLD.equals(name)) mvWorld.setRespawnToWorld(OVERWORLD);
            World world = mvWorld.getCBWorld();
            world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
            world.setGameRule(GameRule.DO_INSOMNIA, false);
        });
        setBorder(overworld(), overworldHalfSize() * 2);
        setBorder(nether(), NETHER_SIZE);
        setBorder(end(), END_SIZE);
    }

    // Strongholds start 1280 blocks out, so the border grows until the nearest one is inside
    private double overworldHalfSize() {
        World world = overworld();
        Location stronghold = world.locateNearestStructure(new Location(world, 0, 64, 0), StructureType.STRONGHOLD, 200, false);
        if (stronghold == null) return MAX_OVERWORLD_HALF;
        double reach = Math.max(Math.abs(stronghold.getX()), Math.abs(stronghold.getZ())) + 160;
        return Math.max(MIN_OVERWORLD_HALF, Math.min(MAX_OVERWORLD_HALF, reach));
    }

    private static void setBorder(World world, double size) {
        WorldBorder border = world.getWorldBorder();
        border.setCenter(0, 0);
        border.setSize(size);
        border.setWarningDistance(16);
        border.setDamageBuffer(0);
    }

    private void link() {
        portalManager.addWorldLink(OVERWORLD, NETHER, PortalType.NETHER);
        portalManager.addWorldLink(NETHER, OVERWORLD, PortalType.NETHER);
        portalManager.addWorldLink(OVERWORLD, END, PortalType.ENDER);
        portalManager.addWorldLink(END, OVERWORLD, PortalType.ENDER);
    }

    private void unlink() {
        portalManager.removeWorldLink(OVERWORLD, NETHER, PortalType.NETHER);
        portalManager.removeWorldLink(NETHER, OVERWORLD, PortalType.NETHER);
        portalManager.removeWorldLink(OVERWORLD, END, PortalType.ENDER);
        portalManager.removeWorldLink(END, OVERWORLD, PortalType.ENDER);
    }

    private void deleteWorlds() {
        unlink();
        for (String name : NAMES) {
            World world = Bukkit.getWorld(name);
            if (mvWorldManager.getMVWorld(name) != null) mvWorldManager.deleteWorld(name);
            else if (world != null) Bukkit.unloadWorld(world, false);
            if (Bukkit.getWorld(name) != null) throw new IllegalStateException(name + " could not be unloaded");
            deleteFolder(new File(Bukkit.getWorldContainer(), name));
        }
    }

    // Multiverse would otherwise load a leftover folder with its old seed
    private static void deleteFolder(File folder) {
        if (!folder.exists()) return;
        try (Stream<Path> paths = Files.walk(folder.toPath())) {
            paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
        } catch (IOException e) {
            throw new IllegalStateException("Could not delete " + folder, e);
        }
        if (folder.exists()) throw new IllegalStateException("Could not delete " + folder);
    }

    /** Whether a location lies inside its world's border, at least {@code margin} blocks from the edge. */
    public static boolean insideBorder(Location location, double margin) {
        WorldBorder border = location.getWorld().getWorldBorder();
        double half = border.getSize() / 2 - margin;
        Location center = border.getCenter();
        return Math.abs(location.getX() - center.getX()) <= half && Math.abs(location.getZ() - center.getZ()) <= half;
    }

    /** Moves a location inside its world's border, keeping {@code margin} blocks from the edge. */
    public static Location clampToBorder(Location location, double margin) {
        WorldBorder border = location.getWorld().getWorldBorder();
        double half = border.getSize() / 2 - margin;
        Location center = border.getCenter();
        Location clamped = location.clone();
        clamped.setX(Math.max(center.getX() - half, Math.min(center.getX() + half, location.getX())));
        clamped.setZ(Math.max(center.getZ() - half, Math.min(center.getZ() + half, location.getZ())));
        return clamped;
    }

    public static boolean isHazard(Material material) {
        switch (material) {
            case LAVA:
            case MAGMA_BLOCK:
            case FIRE:
            case SOUL_FIRE:
            case CACTUS:
            case CAMPFIRE:
            case SOUL_CAMPFIRE:
            case SWEET_BERRY_BUSH:
            case WITHER_ROSE:
                return true;
            default:
                return false;
        }
    }

    private void saveState() {
        YamlConfiguration state = new YamlConfiguration();
        state.set("generation", generation);
        state.set("seed", seed);
        try {
            state.save(stateFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "[SRP] Could not save practice.yml", e);
        }
    }
}
