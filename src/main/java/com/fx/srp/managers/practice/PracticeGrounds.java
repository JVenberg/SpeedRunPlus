package com.fx.srp.managers.practice;

import com.onarandombox.MultiverseCore.api.MVWorldManager;
import com.onarandombox.MultiverseCore.api.MultiverseWorld;
import com.onarandombox.MultiverseNetherPortals.MultiverseNetherPortals;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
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
import org.bukkit.block.Block;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One practice set: an overworld, nether and end owned by a party leader or a solo player. */
public class PracticeGrounds {

    public static final String PREFIX = "srp-practice-";
    private static final Pattern NAME = Pattern.compile("^srp-practice-([a-z0-9]{6})-(overworld|nether|end)$");
    public static final Pattern ID = Pattern.compile("^[a-z0-9]{6}$");
    /** The single shared set of older versions, deleted on the first start of this one. */
    public static final List<String> LEGACY_NAMES = List.of("srp-practice-overworld", "srp-practice-nether", "srp-practice-end");

    /** Where a set is in its life; see {@link PracticeSets}. */
    public enum State { QUEUED, CREATING, LOADING, READY, UNLOADING, UNLOADED, REBUILDING, DELETING }

    /** A player waiting for the set, with what to run when ready or if it fails. */
    static final class Waiter {
        final UUID player;
        final Consumer<PracticeGrounds> action;
        final Runnable dropped;

        Waiter(UUID player, Consumer<PracticeGrounds> action, Runnable dropped) {
            this.player = player;
            this.action = action;
            this.dropped = dropped;
        }
    }

    private final Plugin plugin;
    @Getter private final String id;
    @Getter private final long seed;
    @Getter private final long created;
    @Getter @Setter(AccessLevel.PACKAGE) private UUID owner;
    @Getter @Setter(AccessLevel.PACKAGE) private String ownerName;
    @Getter @Setter(AccessLevel.PACKAGE) private double overworldHalf;
    @Getter @Setter(AccessLevel.PACKAGE) private State state;
    @Getter @Setter(AccessLevel.PACKAGE) private long lastUsed;
    @Getter @Setter(AccessLevel.PACKAGE) private int progress;

    long emptySince;
    boolean shortGrace;
    boolean slotReleased;
    boolean loadFailed;
    final List<Waiter> waiters = new ArrayList<>();
    final List<UUID> savedParty = new ArrayList<>();
    BossBar bossBar;
    WorldOps.Job job;
    private final List<UUID> worldIds = new ArrayList<>();
    private Location entry;

    PracticeGrounds(Plugin plugin, String id, UUID owner, String ownerName, long seed, long created) {
        this.plugin = plugin;
        this.id = id;
        this.owner = owner;
        this.ownerName = ownerName;
        this.seed = seed;
        this.created = created;
        this.lastUsed = created;
    }

    /* ==========================================================
     *                      Names
     * ========================================================== */

    public static String worldName(String id, World.Environment environment) {
        switch (environment) {
            case NETHER: return PREFIX + id + "-nether";
            case THE_END: return PREFIX + id + "-end";
            default: return PREFIX + id + "-overworld";
        }
    }

    public static List<String> worldNames(String id) {
        return Stream.of(World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END)
                .map(environment -> worldName(id, environment)).collect(Collectors.toList());
    }

    public List<String> worldNames() {
        return worldNames(id);
    }

    /** The set id in a practice world's name. */
    public static Optional<String> idOf(String worldName) {
        if (worldName == null) return Optional.empty();
        Matcher matcher = NAME.matcher(worldName);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** Whether a world name is reserved for practice, including the single shared set of older versions. */
    public static boolean isPracticeName(String worldName) {
        return worldName != null && worldName.startsWith(PREFIX);
    }

    /** Whether a world belongs to any practice set. */
    public static boolean isGroundsWorld(World world) {
        return world != null && idOf(world.getName()).isPresent();
    }

    /* ==========================================================
     *                      Worlds
     * ========================================================== */

    public World overworld() {
        return Bukkit.getWorld(worldName(id, World.Environment.NORMAL));
    }

    public World nether() {
        return Bukkit.getWorld(worldName(id, World.Environment.NETHER));
    }

    public World end() {
        return Bukkit.getWorld(worldName(id, World.Environment.THE_END));
    }

    /** Whether all three worlds are loaded. */
    public boolean isLoaded() {
        return overworld() != null && nether() != null && end() != null;
    }

    public boolean isAnyLoaded() {
        return overworld() != null || nether() != null || end() != null;
    }

    /** Whether players can be sent in right now. */
    public boolean isReady() {
        return state == State.READY && isLoaded();
    }

    public boolean contains(World world) {
        return world != null && idOf(world.getName()).map(id::equals).orElse(false);
    }

    /** Online players standing in one of the worlds. */
    public List<Player> players() {
        return Bukkit.getOnlinePlayers().stream().filter(player -> contains(player.getWorld())).collect(Collectors.toList());
    }

    /** The UIDs of the worlds as they were last loaded, for forgetting what was found in them. */
    public List<UUID> worldIds() {
        return List.copyOf(worldIds);
    }

    void rememberWorldIds() {
        worldIds.clear();
        Stream.of(overworld(), nether(), end()).filter(world -> world != null).forEach(world -> worldIds.add(world.getUID()));
    }

    /** Marks the set as just used, which restarts its idle countdown. */
    public void touch() {
        lastUsed = System.currentTimeMillis();
        emptySince = 0;
        shortGrace = false;
    }

    /** A safe spot at the overworld spawn. */
    public Location entry() {
        World world = overworld();
        // A Location only weakly holds its world, so a reloaded set must not reuse the old one
        if (entry == null || !entry.isWorldLoaded() || entry.getWorld() != world) {
            Location spawn = world.getSpawnLocation();
            Block ground = world.getHighestBlockAt(spawn.getBlockX(), spawn.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
            entry = new Location(world, ground.getX() + 0.5, ground.getY() + 1.0, ground.getZ() + 0.5, spawn.getYaw(), 0f);
        }
        return entry.clone();
    }

    /** Generates the spawn chunks off the main thread, then hands over {@link #entry()} on the main thread. */
    public void entry(Consumer<Location> callback) {
        World world = overworld();
        if (world == null) return;
        Location spawn = world.getSpawnLocation();
        loadAround(world, spawn.getBlockX() >> 4, spawn.getBlockZ() >> 4, 1).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (isReady() && world.equals(overworld())) callback.accept(entry());
            });
        });
    }

    /** Loads, generating if needed, the chunks within {@code radius} of a chunk without blocking the main thread. */
    public static CompletableFuture<Void> loadAround(World world, int chunkX, int chunkZ, int radius) {
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) loads.add(world.getChunkAtAsync(chunkX + dx, chunkZ + dz, true));
        }
        return CompletableFuture.allOf(loads.toArray(new CompletableFuture[0])).orTimeout(30, TimeUnit.SECONDS);
    }

    /* ==========================================================
     *                      Setup
     * ========================================================== */

    /** Applies game rules, Multiverse properties and borders, which a world loaded from disk needs again. */
    void configure(PracticeSettings settings, MVWorldManager mvWorldManager) {
        String overworldName = worldName(id, World.Environment.NORMAL);
        for (String name : worldNames()) {
            MultiverseWorld mvWorld = mvWorldManager.getMVWorld(name);
            if (mvWorld == null) throw new IllegalStateException(name + " is not loaded");
            mvWorld.setGameMode(GameMode.SURVIVAL);
            mvWorld.setKeepSpawnInMemory(settings.isKeepSpawnLoaded());
            mvWorld.setAutoLoad(false);
            if (!overworldName.equals(name)) mvWorld.setRespawnToWorld(overworldName);
            World world = mvWorld.getCBWorld();
            world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
            world.setGameRule(GameRule.DO_INSOMNIA, false);
            world.setViewDistance(settings.getViewDistance());
            if (settings.getNoTickViewDistance() > 0) world.setNoTickViewDistance(settings.getNoTickViewDistance());
        }
        mvWorldManager.saveWorldsConfig();
        if (overworldHalf <= 0) overworldHalf = overworldHalfSize(settings);
        setBorder(overworld(), overworldHalf * 2);
        setBorder(nether(), settings.getNetherSize());
        setBorder(end(), settings.getEndSize());
        rememberWorldIds();
    }

    // Strongholds start 1280 blocks out, so the border grows until the nearest one is inside
    private double overworldHalfSize(PracticeSettings settings) {
        World world = overworld();
        Location stronghold = world.locateNearestStructure(new Location(world, 0, 64, 0), StructureType.STRONGHOLD, 200, false);
        if (stronghold == null) return settings.getOverworldMaxHalf();
        double reach = Math.max(Math.abs(stronghold.getX()), Math.abs(stronghold.getZ())) + settings.getStrongholdMargin();
        return Math.max(settings.getOverworldMinHalf(), Math.min(settings.getOverworldMaxHalf(), reach));
    }

    private static void setBorder(World world, double size) {
        WorldBorder border = world.getWorldBorder();
        border.setCenter(0, 0);
        border.setSize(size);
        border.setWarningDistance(16);
        border.setDamageBuffer(0);
    }

    void link(MultiverseNetherPortals portalManager) {
        link(portalManager, id);
    }

    static void link(MultiverseNetherPortals portalManager, String id) {
        String overworld = worldName(id, World.Environment.NORMAL);
        String nether = worldName(id, World.Environment.NETHER);
        String end = worldName(id, World.Environment.THE_END);
        portalManager.addWorldLink(overworld, nether, PortalType.NETHER);
        portalManager.addWorldLink(nether, overworld, PortalType.NETHER);
        portalManager.addWorldLink(overworld, end, PortalType.ENDER);
        portalManager.addWorldLink(end, overworld, PortalType.ENDER);
    }

    static void unlink(MultiverseNetherPortals portalManager, String id) {
        String overworld = worldName(id, World.Environment.NORMAL);
        String nether = worldName(id, World.Environment.NETHER);
        String end = worldName(id, World.Environment.THE_END);
        portalManager.removeWorldLink(overworld, nether, PortalType.NETHER);
        portalManager.removeWorldLink(nether, overworld, PortalType.NETHER);
        portalManager.removeWorldLink(overworld, end, PortalType.ENDER);
        portalManager.removeWorldLink(end, overworld, PortalType.ENDER);
    }

    /* ==========================================================
     *                      Borders
     * ========================================================== */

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
}
