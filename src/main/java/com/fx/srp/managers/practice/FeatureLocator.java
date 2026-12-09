package com.fx.srp.managers.practice;

import com.fx.srp.util.Tasks;
import lombok.Getter;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.StructureType;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.entity.EntityType;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.LootTables;
import org.bukkit.loot.Lootable;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Finds a structure inside the practice border and a safe place to land near it. */
public class FeatureLocator {

    private static final int MAX_ATTEMPTS = 12;
    private static final int CHOOSY_ATTEMPTS = 24;
    private static final int LANDING_COLUMNS = 24;
    private static final int SIGHT_COLUMNS = 64;
    private static final long TIMEOUT_MS = 40_000;
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    // How far around a landing spot the safety checks read blocks
    private static final int SCAN = 3;
    private static final int MAX_STEP_DOWN = 3;
    private static final int VIEW = 16;
    // Ruined portals sit within a chunk or so of where locate reports them
    private static final int PORTAL_SCAN = 24;
    private static final int PORTAL_DEPTH = 6;
    private static final int MIN_PORTAL_BLOCKS = 4;
    private static final int SIGHT_BLOCKS = 32;
    // Fewer obsidian blocks in sight than this reads as a buried or hidden portal
    private static final int MIN_VISIBLE = 6;
    private static final int MAX_PILLAR = 3;
    private static final int PILLAR_TRIES = 10;
    private static final Set<Material> SEE_THROUGH = EnumSet.of(Material.GRASS, Material.TALL_GRASS, Material.FERN,
            Material.LARGE_FERN, Material.DEAD_BUSH, Material.SNOW);
    private static final int ANCHOR_TRIES = 60;
    private static final int ANCHOR_SPREAD = 20;
    // Where a run's nether trip usually starts from, in overworld blocks from the origin
    private static final double BLIND_MIN_RADIUS = 400;
    private static final double BLIND_MAX_RADIUS = 1200;
    private static final double BLIND_ANGLE = Math.toRadians(50);

    /** Where to land, what is there, and which way to look. */
    @Getter
    public static final class Result {
        private final Location landing;
        private final Location target;
        private final BastionType bastionType;
        private final boolean visitedBefore;

        private Result(Location landing, Location target, BastionType bastionType, boolean visitedBefore) {
            this.landing = landing;
            this.target = target;
            this.bastionType = bastionType;
            this.visitedBefore = visitedBefore;
        }
    }

    /** A running search; cancel it when nobody waits for it any more. */
    public static final class Job {
        private final World world;
        private final World landWorld;
        private final PracticeFeature feature;
        private final BastionType wanted;
        private final BiConsumer<Result, String> callback;
        private final long startedAt = System.currentTimeMillis();
        private final Set<Long> seen = new HashSet<>();
        private Location revisit;
        /** The best view among portals skipped as hidden, used if nothing better turns up. */
        private Spare spare;
        private int attempts;
        private boolean cancelled;

        private Job(World world, World landWorld, PracticeFeature feature, BastionType wanted, BiConsumer<Result, String> callback) {
            this.world = world;
            this.landWorld = landWorld;
            this.feature = feature;
            this.wanted = wanted;
            this.callback = callback;
        }

        public void cancel() {
            cancelled = true;
        }
    }

    /** What the structure survey worked out: where the goal is and where to put the landing spots. */
    private static final class Aim {
        private Location target;
        private Location center;
        private Location facing;
        private int minDistance;
        private int maxDistance;
        private int targetY = 64;
        private BastionType type;
        private List<Location> sight = List.of();
    }

    /** Open feet block {@code base}, raised on {@code pillar} dirt blocks, and the obsidian seen from there. */
    private static final class Spot {
        private final Block base;
        private final int pillar;
        private final int visible;

        private Spot(Block base, int pillar, int visible) {
            this.base = base;
            this.pillar = pillar;
            this.visible = visible;
        }

        private Block feet() {
            return base.getRelative(BlockFace.UP, pillar);
        }

        private Location build() {
            for (int i = 0; i < pillar; i++) base.getRelative(BlockFace.UP, i).setType(Material.DIRT, false);
            return center(feet());
        }
    }

    private static final class Spare {
        private final Location structure;
        private final Aim aim;
        private final Spot spot;

        private Spare(Location structure, Aim aim, Spot spot) {
            this.structure = structure;
            this.aim = aim;
            this.spot = spot;
        }
    }

    private final Plugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Set<Long>> visited = new HashMap<>();
    private final Map<UUID, Set<Long>> rejected = new HashMap<>();
    private final Map<UUID, Map<Long, BastionType>> bastionTypes = new HashMap<>();

    public FeatureLocator(Plugin plugin) {
        this.plugin = plugin;
    }

    /** Starts a search; {@code landWorld} differs from {@code world} only for blind travel. */
    public Job locate(World world, World landWorld, PracticeFeature feature, BastionType wanted, BiConsumer<Result, String> callback) {
        Job job = new Job(world, landWorld, feature, wanted, callback);
        Tasks.run(() -> attempt(job));
        return job;
    }

    /** Forgets which structures were visited in worlds that were deleted. */
    public void forget(Collection<UUID> worlds) {
        visited.keySet().removeAll(worlds);
        rejected.keySet().removeAll(worlds);
        bastionTypes.keySet().removeAll(worlds);
    }

    private void attempt(Job job) {
        if (job.cancelled) return;
        // About half of all ruined portals are buried, so those searches get more tries
        int maxAttempts = job.wanted != null || job.feature == PracticeFeature.RUINED_PORTAL ? CHOOSY_ATTEMPTS : MAX_ATTEMPTS;
        if (job.attempts >= maxAttempts || System.currentTimeMillis() - job.startedAt > TIMEOUT_MS) {
            if (job.revisit != null) {
                Location again = job.revisit;
                job.revisit = null;
                survey(job, again, true);
                return;
            }
            if (job.spare != null) {
                Spare spare = job.spare;
                job.spare = null;
                deliver(job, spare.structure, spare.aim, spare.spot.build(), viewNote(spare.aim, spare.spot), false);
                return;
            }
            String what = job.wanted != null ? job.wanted.id() + " bastion" : job.feature.getDisplayName();
            plugin.getLogger().info("Practice locate " + job.feature.getId() + ": nothing usable after "
                    + job.attempts + " attempts");
            job.callback.accept(null, "Couldn't find a " + what + " inside the border. Try again, or /srp practice reset for a new world.");
            return;
        }
        Location found = job.wanted != null ? knownBastion(job) : null;
        if (found == null) {
            boolean last = job.attempts == maxAttempts - 1;
            Location origin = last ? job.world.getWorldBorder().getCenter() : randomInside(job.world, 160);
            origin.setY(64);
            try {
                int radius = job.feature.searchRadius(job.world);
                found = job.feature == PracticeFeature.MAPLESS ? BuriedTreasures.nearest(job.world, origin, radius).orElse(null)
                        : job.world.locateNearestStructure(origin, job.feature.getStructure(), radius, false);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Structure search failed", e);
                found = null;
            }
        }
        job.attempts++;
        if (found == null || !PracticeGrounds.insideBorder(found, 48) || !job.seen.add(chunkKey(found))
                || rejected(job.world).contains(chunkKey(found))) {
            next(job);
            return;
        }
        BastionType known = bastionTypes(job.world).get(chunkKey(found));
        if (job.wanted != null && known != null && known != job.wanted) {
            next(job);
            return;
        }
        if (visited(job.world).contains(chunkKey(found))) {
            if (job.revisit == null) job.revisit = found;
            next(job);
            return;
        }
        survey(job, found, false);
    }

    // A bastion of the wanted layout that an earlier search classified but nobody was sent to yet
    private Location knownBastion(Job job) {
        Set<Long> done = visited(job.world);
        return bastionTypes(job.world).entrySet().stream()
                .filter(entry -> entry.getValue() == job.wanted && !done.contains(entry.getKey()) && !job.seen.contains(entry.getKey()))
                .map(entry -> new Location(job.world, (int) (entry.getKey() >> 32) << 4, 64, (int) (long) entry.getKey() << 4))
                .findFirst().orElse(null);
    }

    private void next(Job job) {
        Tasks.run(() -> attempt(job));
    }

    /* ==========================================================
     *                      Survey: what is there
     * ========================================================== */

    // Hunts only need the stronghold's position, so they skip straight to picking a start
    private void survey(Job job, Location structure, boolean again) {
        if (job.feature == PracticeFeature.INSIDE) {
            StrongholdInterior stronghold = new StrongholdInterior(structure);
            explore(job, structure, stronghold, stronghold.firstChunks(), again);
            return;
        }
        int radius = surveyRadius(job.feature);
        Set<Long> chunks = new HashSet<>();
        int cx = structure.getBlockX() >> 4;
        int cz = structure.getBlockZ() >> 4;
        for (int dx = -radius; dx <= radius && radius >= 0; dx++) {
            for (int dz = -radius; dz <= radius; dz++) chunks.add(chunkKey(cx + dx, cz + dz));
        }
        loadThen(job, job.world, chunks, () -> aim(job, structure, chunks, again));
    }

    private static int surveyRadius(PracticeFeature feature) {
        switch (feature) {
            case BASTION:
                return 4;
            case FORTRESS:
                return 3;
            case RUINED_PORTAL:
                return 2;
            case HUNT:
            case BLIND:
                return -1;
            default:
                return 1;
        }
    }

    private void aim(Job job, Location structure, Set<Long> chunks, boolean again) {
        World world = job.world;
        PracticeFeature feature = job.feature;
        Aim aim = new Aim();
        aim.target = structure.clone();
        aim.minDistance = feature.getMinDistance();
        aim.maxDistance = feature.getMaxDistance();
        if (feature == PracticeFeature.BASTION) {
            int[] sumAndCount = new int[2];
            aim.type = classifyBastion(world, chunks, sumAndCount);
            if (aim.type != null) bastionTypes(world).put(chunkKey(structure), aim.type);
            if (job.wanted != null && aim.type != job.wanted) {
                next(job);
                return;
            }
            if (sumAndCount[1] > 0) aim.targetY = sumAndCount[0] / sumAndCount[1];
            aim.target.setY(aim.targetY);
        } else if (feature == PracticeFeature.FORTRESS) {
            aim.targetY = spawnerHeight(world, chunks).orElse(64);
            aim.target.setY(aim.targetY);
        } else if (feature == PracticeFeature.RUINED_PORTAL) {
            List<Block> portal = portalBlocks(world, structure);
            if (portal.size() < MIN_PORTAL_BLOCKS) {
                rejected(world).add(chunkKey(structure));
                plugin.getLogger().info(String.format("Practice locate ruined_portal: skipped buried portal at %d, %d"
                        + " (%d obsidian near the surface), attempt %d", structure.getBlockX(), structure.getBlockZ(), portal.size(), job.attempts));
                next(job);
                return;
            }
            aim.target = centroid(world, portal);
            aim.sight = portal.stream().sorted(Comparator.comparingInt(Block::getY).reversed()).limit(SIGHT_BLOCKS)
                    .map(block -> block.getLocation().add(0.5, 0.5, 0.5)).collect(Collectors.toList());
        } else if (feature == PracticeFeature.MAPLESS) {
            Optional<Location> chest = treasureChest(world, chunks, structure);
            if (chest.isEmpty()) {
                rejected(world).add(chunkKey(structure));
                plugin.getLogger().info(String.format("Practice locate mapless: no unopened chest at %s, attempt %d",
                        coords(structure), job.attempts));
                next(job);
                return;
            }
            aim.target = chest.orElseThrow();
        } else if (feature.isHunt()) {
            aim.target.setY(32);
            Location anchor = feature == PracticeFeature.BLIND ? blindAnchor(job, structure) : huntAnchor(world, structure, aim);
            if (anchor == null) {
                plugin.getLogger().info("Practice locate " + feature.getId() + ": no start fits the stronghold at "
                        + structure.getBlockX() + ", " + structure.getBlockZ());
                next(job);
                return;
            }
            aim.center = anchor;
            aim.minDistance = 0;
            aim.maxDistance = ANCHOR_SPREAD;
            aim.facing = feature == PracticeFeature.BLIND ? outward(anchor) : randomFacing(anchor);
        } else {
            aim.target.setY(world.getHighestBlockYAt(structure.getBlockX(), structure.getBlockZ()));
        }
        if (aim.center == null) aim.center = aim.target;
        if (aim.facing == null) aim.facing = aim.target;

        int count = aim.sight.isEmpty() ? LANDING_COLUMNS : SIGHT_COLUMNS;
        List<int[]> columns = landingColumns(aim.center, aim.minDistance, aim.maxDistance, count);
        Set<Long> landingChunks = new HashSet<>();
        columns.forEach(column -> {
            for (int dx = -SCAN; dx <= SCAN; dx += 2 * SCAN) {
                for (int dz = -SCAN; dz <= SCAN; dz += 2 * SCAN) landingChunks.add(chunkKey((column[0] + dx) >> 4, (column[1] + dz) >> 4));
            }
            for (int step = 1; step <= VIEW; step++) {
                int[] ahead = towards(column[0], column[1], aim.facing, step);
                landingChunks.add(chunkKey(ahead[0] >> 4, ahead[1] >> 4));
            }
        });
        loadThen(job, job.landWorld, landingChunks, () -> land(job, structure, aim, columns, again));
    }

    // Reads the stronghold a ring of chunks at a time, off the main thread
    private void explore(Job job, Location structure, StrongholdInterior stronghold, Set<Long> chunks, boolean again) {
        loadThen(job, job.world, chunks, () -> {
            List<ChunkSnapshot> snapshots = chunks.stream()
                    .map(key -> job.world.getChunkAt((int) (key >> 32), (int) (long) key).getChunkSnapshot(false, false, false))
                    .collect(Collectors.toList());
            Tasks.async(() -> {
                Runnable then = afterRead(job, structure, stronghold, stronghold.read(snapshots), again);
                Tasks.run(() -> {
                    if (!job.cancelled) then.run();
                });
            });
        });
    }

    // Also off the main thread, since the room and landing searches look at many blocks
    private Runnable afterRead(Job job, Location structure, StrongholdInterior stronghold, Set<Long> next, boolean again) {
        if (!next.isEmpty()) return () -> explore(job, structure, stronghold, next, again);
        Optional<Location> room = stronghold.room();
        Optional<Location> landing = room.flatMap(target -> stronghold.landing());
        if (landing.isEmpty()) {
            String why = room.isEmpty() ? "no portal room" : "no landing fits";
            return () -> skipStronghold(job, structure, why + ", " + stronghold.progress());
        }
        Location spot = landing.orElseThrow();
        Aim aim = new Aim();
        aim.target = room.orElseThrow();
        return () -> deliver(job, structure, aim, spot, ", " + stronghold.progress(), again);
    }

    private void skipStronghold(Job job, Location structure, String why) {
        plugin.getLogger().info(String.format("Practice locate %s: skipped the stronghold at %s (%s), attempt %d",
                job.feature.getId(), coords(structure), why, job.attempts));
        next(job);
    }

    private void land(Job job, Location structure, Aim aim, List<int[]> columns, boolean again) {
        World world = job.landWorld;
        if (job.feature.isNether()) {
            Location landing = netherLanding(world, columns, aim.targetY, aim.facing);
            deliver(job, structure, aim, landing != null ? landing : netherFallback(world, columns, aim.targetY), "", again);
            return;
        }
        Spot spot = overworldLanding(world, columns, aim.sight);
        boolean triesLeft = job.attempts < CHOOSY_ATTEMPTS && System.currentTimeMillis() - job.startedAt < TIMEOUT_MS;
        if (!aim.sight.isEmpty() && spot.visible < MIN_VISIBLE && !again && triesLeft) {
            rejected(job.world).add(chunkKey(structure));
            if (job.spare == null || spot.visible > job.spare.spot.visible) job.spare = new Spare(structure, aim, spot);
            plugin.getLogger().info(String.format("Practice locate %s: skipped hidden portal at %s"
                    + " (%d obsidian in view at best), attempt %d", job.feature.getId(), coords(structure), spot.visible, job.attempts));
            next(job);
            return;
        }
        deliver(job, structure, aim, spot.build(), viewNote(aim, spot), again);
    }

    private void deliver(Job job, Location structure, Aim aim, Location landing, String view, boolean again) {
        face(landing, job.feature.facesRandomly() ? randomFacing(landing) : aim.facing);
        visited(job.world).add(chunkKey(structure));
        plugin.getLogger().info(String.format("Practice locate %s: found %s, target %s, landing %s (%s), attempts %d%s%s",
                job.feature.getId(), coords(structure), coords(aim.target), coords(landing), landing.getWorld().getName(),
                job.attempts, view, again ? ", visited before" : ""));
        job.callback.accept(new Result(landing, aim.target, aim.type, again), null);
    }

    private static String viewNote(Aim aim, Spot spot) {
        if (aim.sight.isEmpty()) return "";
        return String.format(", portal %s (%d obsidian%s)", spot.visible >= MIN_VISIBLE ? "in view" : "not in view",
                spot.visible, spot.pillar > 0 ? ", on a " + spot.pillar + "-block pillar" : "");
    }

    private void loadThen(Job job, World world, Set<Long> chunks, Runnable then) {
        CompletableFuture<?>[] loads = chunks.stream()
                .map(key -> world.getChunkAtAsync((int) (key >> 32), (int) (long) key, true))
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(loads).orTimeout(30, TimeUnit.SECONDS).whenComplete((ignored, error) -> {
            Tasks.run(() -> {
                if (job.cancelled) return;
                if (error != null) next(job);
                else then.run();
            });
        });
    }

    private List<int[]> landingColumns(Location center, int minDistance, int maxDistance, int count) {
        List<int[]> columns = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = minDistance + random.nextDouble() * (maxDistance - minDistance);
            Location column = new Location(center.getWorld(), center.getX() + Math.cos(angle) * distance, 64,
                    center.getZ() + Math.sin(angle) * distance);
            column = PracticeGrounds.clampToBorder(column, 16);
            columns.add(new int[]{column.getBlockX(), column.getBlockZ()});
        }
        return columns;
    }

    // Deeper obsidian is buried, sunk in the sea or inside a mountain
    private static List<Block> portalBlocks(World world, Location structure) {
        List<Block> found = new ArrayList<>();
        int x0 = structure.getBlockX();
        int z0 = structure.getBlockZ();
        for (int x = x0 - PORTAL_SCAN; x <= x0 + PORTAL_SCAN; x++) {
            for (int z = z0 - PORTAL_SCAN; z <= z0 + PORTAL_SCAN; z++) {
                int surface = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                for (int y = Math.max(1, surface - PORTAL_DEPTH); y <= Math.min(255, surface + 1); y++) {
                    Material type = world.getBlockAt(x, y, z).getType();
                    if (type == Material.OBSIDIAN || type == Material.CRYING_OBSIDIAN) found.add(world.getBlockAt(x, y, z));
                }
            }
        }
        return found;
    }

    private static Location centroid(World world, List<Block> blocks) {
        double x = 0;
        double y = 0;
        double z = 0;
        for (Block block : blocks) {
            x += block.getX();
            y += block.getY();
            z += block.getZ();
        }
        int n = blocks.size();
        return new Location(world, x / n + 0.5, y / n + 0.5, z / n + 0.5);
    }

    // Far enough to need eyes, inside the border, with eyes leading to this stronghold
    private Location huntAnchor(World world, Location stronghold, Aim aim) {
        for (int i = 0; i < ANCHOR_TRIES; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = aim.minDistance + random.nextDouble() * (aim.maxDistance - aim.minDistance);
            Location anchor = new Location(world, stronghold.getX() + Math.cos(angle) * distance, 64,
                    stronghold.getZ() + Math.sin(angle) * distance);
            if (PracticeGrounds.insideBorder(anchor, 64) && leadsTo(world, anchor, stronghold)) return anchor;
        }
        return null;
    }

    // Like leaving a bastion near the origin, roughly towards this stronghold
    private Location blindAnchor(Job job, Location stronghold) {
        World overworld = job.world;
        Location center = overworld.getWorldBorder().getCenter();
        double towards = Math.atan2(stronghold.getZ() - center.getZ(), stronghold.getX() - center.getX());
        for (int i = 0; i < ANCHOR_TRIES; i++) {
            double angle = towards + (random.nextDouble() * 2 - 1) * BLIND_ANGLE;
            double radius = BLIND_MIN_RADIUS + random.nextDouble() * (BLIND_MAX_RADIUS - BLIND_MIN_RADIUS);
            Location exit = new Location(overworld, center.getX() + Math.cos(angle) * radius, 64, center.getZ() + Math.sin(angle) * radius);
            double distance = Math.hypot(exit.getX() - stronghold.getX(), exit.getZ() - stronghold.getZ());
            if (distance < job.feature.getMinDistance() || distance > job.feature.getMaxDistance()) continue;
            if (!PracticeGrounds.insideBorder(exit, 64) || !leadsTo(overworld, exit, stronghold)) continue;
            Location anchor = new Location(job.landWorld, exit.getX() / 8, 64, exit.getZ() / 8);
            if (PracticeGrounds.insideBorder(anchor, 32)) return anchor;
        }
        return null;
    }

    // Strongholds come from a fixed list, so this lookup is cheap
    private static boolean leadsTo(World world, Location from, Location stronghold) {
        Location nearest = world.locateNearestStructure(from, StructureType.STRONGHOLD, 1, false);
        return nearest != null && chunkKey(nearest) == chunkKey(stronghold);
    }

    private static Location outward(Location anchor) {
        double length = Math.max(1, Math.hypot(anchor.getX(), anchor.getZ()));
        return new Location(anchor.getWorld(), anchor.getX() + anchor.getX() / length * 40, anchor.getY(),
                anchor.getZ() + anchor.getZ() / length * 40);
    }

    private Location randomFacing(Location anchor) {
        double angle = random.nextDouble() * Math.PI * 2;
        return new Location(anchor.getWorld(), anchor.getX() + Math.cos(angle) * 40, anchor.getY(), anchor.getZ() + Math.sin(angle) * 40);
    }

    // Treasure, bridge and stable bastions have their own chest loot; housing units only have the shared one
    private static BastionType classifyBastion(World world, Set<Long> chunks, int[] sumAndCount) {
        Set<BastionType> found = EnumSet.noneOf(BastionType.class);
        for (long key : chunks) {
            Chunk chunk = world.getChunkAt((int) (key >> 32), (int) key);
            for (BlockState state : chunk.getTileEntities()) {
                if (!(state instanceof Lootable)) continue;
                LootTable table = ((Lootable) state).getLootTable();
                if (table == null) continue;
                BastionType.byLootTable(table.getKey().getKey()).ifPresent(type -> {
                    found.add(type);
                    sumAndCount[0] += state.getY();
                    sumAndCount[1]++;
                });
            }
        }
        for (BastionType type : BastionType.values()) {
            if (found.contains(type)) return type;
        }
        return null;
    }

    // A chest keeps its loot table until someone opens it
    private static Optional<Location> treasureChest(World world, Set<Long> chunks, Location structure) {
        NamespacedKey treasure = LootTables.BURIED_TREASURE.getKey();
        return chunks.stream()
                .flatMap(key -> Arrays.stream(world.getChunkAt((int) (key >> 32), (int) (long) key).getTileEntities()))
                .filter(state -> state instanceof Chest)
                .filter(state -> {
                    LootTable table = ((Chest) state).getLootTable();
                    return table != null && treasure.equals(table.getKey());
                })
                .map(BlockState::getLocation)
                .min(Comparator.comparingDouble(at -> at.distanceSquared(structure)));
    }

    private static Optional<Integer> spawnerHeight(World world, Set<Long> chunks) {
        int sum = 0;
        int count = 0;
        for (long key : chunks) {
            Chunk chunk = world.getChunkAt((int) (key >> 32), (int) key);
            for (BlockState state : chunk.getTileEntities()) {
                if (state instanceof CreatureSpawner && ((CreatureSpawner) state).getSpawnedType() == EntityType.BLAZE) {
                    sum += state.getY();
                    count++;
                }
            }
        }
        return count == 0 ? Optional.empty() : Optional.of(sum / count);
    }

    /* ==========================================================
     *                      Landing: where to stand
     * ========================================================== */

    // Dry ground seeing the most of the portal, then a short pillar if no spot sees enough, then water
    private static Spot overworldLanding(World world, List<int[]> columns, List<Location> sight) {
        List<Spot> dry = new ArrayList<>();
        Block water = null;
        for (int[] column : columns) {
            int y = world.getHighestBlockYAt(column[0], column[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block ground = world.getBlockAt(column[0], y, column[1]);
            Block feet = ground.getRelative(BlockFace.UP);
            Block head = feet.getRelative(BlockFace.UP);
            if (ground.getType() == Material.WATER) {
                if (water == null && isClear(feet) && isClear(head)) water = feet;
                continue;
            }
            if (ground.isLiquid() || !ground.getType().isSolid() || PracticeGrounds.isHazard(ground.getType())) continue;
            if (!isClear(feet) || !isClear(head)) continue;
            if (sight.isEmpty()) return new Spot(feet, 0, -1);
            dry.add(new Spot(feet, 0, visibleObsidian(world, feet, sight)));
        }
        if (dry.isEmpty()) {
            Block feet = water != null ? water : world.getHighestBlockAt(columns.get(0)[0], columns.get(0)[1],
                    HeightMap.MOTION_BLOCKING_NO_LEAVES).getRelative(BlockFace.UP);
            return new Spot(feet, 0, sight.isEmpty() ? -1 : visibleObsidian(world, feet, sight));
        }
        dry.sort(Comparator.comparingInt((Spot spot) -> spot.visible).reversed());
        Spot best = dry.get(0);
        if (best.visible >= MIN_VISIBLE) return best;
        for (Spot spot : dry.subList(0, Math.min(PILLAR_TRIES, dry.size()))) {
            for (int height = 1; height <= MAX_PILLAR; height++) {
                Block raised = spot.base.getRelative(BlockFace.UP, height);
                if (!isClear(raised.getRelative(BlockFace.UP))) break;
                Spot pillar = new Spot(spot.base, height, visibleObsidian(world, raised, sight));
                if (pillar.visible >= MIN_VISIBLE) return pillar;
                if (pillar.visible > best.visible) best = pillar;
            }
        }
        return best;
    }

    // Counts distinct blocks, so one exposed block of a buried portal stays one
    private static int visibleObsidian(World world, Block feet, List<Location> sight) {
        Vector eye = center(feet).toVector().add(new Vector(0, 1.62, 0));
        Set<Block> seen = new HashSet<>();
        for (Location target : sight) {
            Block hit = firstObsidian(world, eye, target.toVector());
            if (hit != null) seen.add(hit);
        }
        return seen.size();
    }

    /** Walks the blocks from {@code eye} to {@code target}: the first obsidian, or null if anything else is in the way. */
    private static Block firstObsidian(World world, Vector eye, Vector target) {
        Vector direction = target.clone().subtract(eye);
        double length = direction.length();
        if (length < 1e-6) return null;
        direction.multiply(1 / length);
        int[] cell = {eye.getBlockX(), eye.getBlockY(), eye.getBlockZ()};
        double[] origin = {eye.getX(), eye.getY(), eye.getZ()};
        double[] dir = {direction.getX(), direction.getY(), direction.getZ()};
        int[] step = new int[3];
        double[] next = new double[3];
        double[] delta = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            step[axis] = dir[axis] > 0 ? 1 : -1;
            delta[axis] = dir[axis] == 0 ? Double.MAX_VALUE : Math.abs(1 / dir[axis]);
            double edge = dir[axis] > 0 ? cell[axis] + 1 - origin[axis] : origin[axis] - cell[axis];
            next[axis] = dir[axis] == 0 ? Double.MAX_VALUE : edge * delta[axis];
        }
        while (true) {
            int axis = next[0] <= next[1] && next[0] <= next[2] ? 0 : next[1] <= next[2] ? 1 : 2;
            if (next[axis] > length) return null;
            cell[axis] += step[axis];
            next[axis] += delta[axis];
            if (cell[1] < 0 || cell[1] > 255) return null;
            Block block = world.getBlockAt(cell[0], cell[1], cell[2]);
            Material type = block.getType();
            if (type == Material.OBSIDIAN || type == Material.CRYING_OBSIDIAN) return block;
            if (!seeThrough(type)) return null;
        }
    }

    // Air, grass and flowers are all a player sees through; leaves, water and the rest block the view
    private static boolean seeThrough(Material type) {
        return type.isAir() || SEE_THROUGH.contains(type) || Tag.FLOWERS.isTagged(type);
    }

    private static Location netherLanding(World world, List<int[]> columns, int targetY, Location target) {
        Location best = null;
        int bestScore = Integer.MAX_VALUE;
        int top = Math.min(118, targetY + 24);
        int bottom = Math.max(8, targetY - 24);
        for (int[] column : columns) {
            for (int y = top; y >= bottom; y--) {
                if (Math.abs(y - targetY) >= bestScore) continue;
                Block feet = world.getBlockAt(column[0], y, column[1]);
                if (!isNetherStand(feet)) continue;
                int score = Math.abs(y - targetY) + 2 * (VIEW - view(feet, target));
                if (score < bestScore) {
                    best = center(feet);
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static boolean isNetherStand(Block feet) {
        Block ground = feet.getRelative(BlockFace.DOWN);
        Block head = feet.getRelative(BlockFace.UP);
        Material type = ground.getType();
        if (!type.isSolid() || type == Material.BEDROCK || PracticeGrounds.isHazard(type)) return false;
        if (!isClear(feet) || !isClear(head) || head.getRelative(BlockFace.UP).getType() == Material.LAVA) return false;
        for (BlockFace side : SIDES) {
            Block next = feet.getRelative(side);
            if (next.getType() == Material.LAVA || ground.getRelative(side).getType() == Material.LAVA
                    || head.getRelative(side).getType() == Material.LAVA) return false;
            if (next.isPassable() && !hasFloor(next)) return false;
        }
        return !nearBastion(feet);
    }

    // Open ground facing the target beats a pocket in the netherrack
    private static int view(Block feet, Location target) {
        for (int step = 1; step <= VIEW; step++) {
            int[] ahead = towards(feet.getX(), feet.getZ(), target, step);
            Block eye = feet.getWorld().getBlockAt(ahead[0], feet.getY() + 1, ahead[1]);
            if (!eye.isPassable() && !eye.getRelative(BlockFace.UP).isPassable()) return step - 1;
        }
        return VIEW;
    }

    private static int[] towards(int x, int z, Location target, int step) {
        double dx = target.getX() - (x + 0.5);
        double dz = target.getZ() - (z + 0.5);
        double length = Math.max(1, Math.sqrt(dx * dx + dz * dz));
        return new int[]{(int) Math.floor(x + 0.5 + dx / length * step), (int) Math.floor(z + 0.5 + dz / length * step)};
    }

    // One step off the spot must not be a fall that hurts
    private static boolean hasFloor(Block feet) {
        Block block = feet;
        for (int i = 0; i <= MAX_STEP_DOWN; i++) {
            block = block.getRelative(BlockFace.DOWN);
            if (block.isLiquid()) return false;
            if (!block.isPassable()) return !PracticeGrounds.isHazard(block.getType());
        }
        return false;
    }

    // Landing on or beside the bastion would skip the approach the timer measures
    private static boolean nearBastion(Block feet) {
        for (int dx = -SCAN; dx <= SCAN; dx++) {
            for (int dz = -SCAN; dz <= SCAN; dz++) {
                for (int dy = -2; dy <= 1; dy++) {
                    if (BastionType.isBastionBlock(feet.getRelative(dx, dy, dz).getType())) return true;
                }
            }
        }
        return false;
    }

    private static boolean isClear(Block block) {
        return block.isPassable() && !block.isLiquid() && !PracticeGrounds.isHazard(block.getType());
    }

    // No safe spot nearby in the nether: carve a small ledge
    private static Location netherFallback(World world, List<int[]> columns, int targetY) {
        int y = Math.max(32, Math.min(100, targetY));
        int[] column = columns.stream().filter(c -> !nearBastion(world.getBlockAt(c[0], y, c[1]))).findFirst().orElse(columns.get(0));
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    Block block = world.getBlockAt(column[0] + dx, y + dy, column[1] + dz);
                    if (block.getType() == Material.BEDROCK) continue;
                    boolean inside = Math.abs(dx) <= 1 && Math.abs(dz) <= 1;
                    if (dy == -1 && (inside || block.isLiquid())) block.setType(Material.NETHERRACK, false);
                    else if (dy >= 0 && dy <= 1 && inside) block.setType(Material.AIR, false);
                    else if (block.isLiquid()) block.setType(Material.NETHERRACK, false);
                }
            }
        }
        return center(world.getBlockAt(column[0], y, column[1]));
    }

    private static Location center(Block block) {
        return block.getLocation().add(0.5, 0, 0.5);
    }

    private static void face(Location landing, Location target) {
        double dx = target.getX() - landing.getX();
        double dz = target.getZ() - landing.getZ();
        landing.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        landing.setPitch(0f);
    }

    private Location randomInside(World world, double margin) {
        WorldBorder border = world.getWorldBorder();
        double half = Math.max(16, border.getSize() / 2 - margin);
        Location center = border.getCenter();
        return new Location(world, center.getX() + (random.nextDouble() * 2 - 1) * half, 64,
                center.getZ() + (random.nextDouble() * 2 - 1) * half);
    }

    private static String coords(Location location) {
        return location.getBlockX() + " " + location.getBlockY() + " " + location.getBlockZ();
    }

    private Set<Long> visited(World world) {
        return visited.computeIfAbsent(world.getUID(), uid -> new HashSet<>());
    }

    private Set<Long> rejected(World world) {
        return rejected.computeIfAbsent(world.getUID(), uid -> new HashSet<>());
    }

    private Map<Long, BastionType> bastionTypes(World world) {
        return bastionTypes.computeIfAbsent(world.getUID(), uid -> new HashMap<>());
    }

    private static long chunkKey(Location location) {
        return chunkKey(location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
