package com.fx.srp.managers.practice;

import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.FluidCollisionMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.StructureType;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.entity.EntityType;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.Lootable;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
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
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Finds a structure inside the practice border and a safe place to land near it. Locating runs one search per
 * tick on the main thread; the chunks around the find, and then around the landing, are generated asynchronously
 * before anything reads them. Searches never mark structures as explored, which vanilla would save for good;
 * freshness is tracked here.
 */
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
    private static final int SIGHT_BLOCKS = 8;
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
        Bukkit.getScheduler().runTask(plugin, () -> attempt(job));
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
            String what = job.wanted != null ? job.wanted.id() + " bastion" : job.feature.getDisplayName();
            plugin.getLogger().info("[SRP] Practice locate " + job.feature.getId() + ": nothing usable after "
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
                found = job.world.locateNearestStructure(origin, job.feature.getStructure(), job.feature.searchRadius(job.world), false);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "[SRP] Structure search failed", e);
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
        Bukkit.getScheduler().runTask(plugin, () -> attempt(job));
    }

    /* ==========================================================
     *                      Survey: what is there
     * ========================================================== */

    // Hunts only need the stronghold's position, so they skip straight to picking a start
    private void survey(Job job, Location structure, boolean again) {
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
                plugin.getLogger().info(String.format("[SRP] Practice locate ruined_portal: skipped buried portal at %d, %d"
                        + " (%d obsidian near the surface), attempt %d", structure.getBlockX(), structure.getBlockZ(), portal.size(), job.attempts));
                next(job);
                return;
            }
            aim.target = centroid(world, portal);
            aim.sight = portal.stream().sorted(Comparator.comparingInt(Block::getY).reversed()).limit(SIGHT_BLOCKS)
                    .map(block -> block.getLocation().add(0.5, 0.5, 0.5)).collect(Collectors.toList());
        } else if (feature.isHunt()) {
            aim.target.setY(32);
            Location anchor = feature == PracticeFeature.BLIND ? blindAnchor(job, structure) : huntAnchor(world, structure, aim);
            if (anchor == null) {
                plugin.getLogger().info("[SRP] Practice locate " + feature.getId() + ": no start fits the stronghold at "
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

    private void land(Job job, Location structure, Aim aim, List<int[]> columns, boolean again) {
        World world = job.landWorld;
        Location landing = job.feature.isNether()
                ? netherLanding(world, columns, aim.targetY, aim.facing)
                : overworldLanding(world, columns, aim.sight);
        if (landing == null) landing = fallback(world, columns, job.feature.isNether(), aim.targetY);
        face(landing, aim.facing);
        visited(job.world).add(chunkKey(structure));
        String view = aim.sight.isEmpty() ? "" : sees(world, landing, aim.sight) ? ", portal in view" : ", portal not in view";
        plugin.getLogger().info(String.format("[SRP] Practice locate %s: found %s, target %s, landing %s (%s), attempts %d%s%s",
                job.feature.getId(), coords(structure), coords(aim.target), coords(landing), world.getName(), job.attempts,
                view, again ? ", visited before" : ""));
        job.callback.accept(new Result(landing, aim.target, aim.type, again), null);
    }

    private void loadThen(Job job, World world, Set<Long> chunks, Runnable then) {
        CompletableFuture<?>[] loads = chunks.stream()
                .map(key -> world.getChunkAtAsync((int) (key >> 32), (int) (long) key, true))
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(loads).orTimeout(30, TimeUnit.SECONDS).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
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

    // Dry ground with a view of the portal beats dry ground, which beats water
    private static Location overworldLanding(World world, List<int[]> columns, List<Location> sight) {
        Location dry = null;
        Location water = null;
        for (int[] column : columns) {
            int y = world.getHighestBlockYAt(column[0], column[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block ground = world.getBlockAt(column[0], y, column[1]);
            Block feet = ground.getRelative(BlockFace.UP);
            Block head = feet.getRelative(BlockFace.UP);
            if (ground.getType() == Material.WATER) {
                if (water == null && isClear(feet) && isClear(head)) water = center(feet);
                continue;
            }
            if (ground.isLiquid() || !ground.getType().isSolid() || PracticeGrounds.isHazard(ground.getType())) continue;
            if (!isClear(feet) || !isClear(head)) continue;
            if (sight.isEmpty() || sees(world, center(feet), sight)) return center(feet);
            if (dry == null) dry = center(feet);
        }
        return dry != null ? dry : water;
    }

    private static boolean sees(World world, Location feet, List<Location> sight) {
        Location eye = feet.clone().add(0, 1.62, 0);
        for (Location target : sight) {
            Vector direction = target.toVector().subtract(eye.toVector());
            double distance = direction.length();
            if (distance < 1) return true;
            RayTraceResult hit = world.rayTraceBlocks(eye, direction.normalize(), distance + 1, FluidCollisionMode.NEVER, true);
            if (hit == null || hit.getHitBlock() == null) continue;
            Material type = hit.getHitBlock().getType();
            if (type == Material.OBSIDIAN || type == Material.CRYING_OBSIDIAN) return true;
        }
        return false;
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

    // No safe spot nearby: stand on the surface in the overworld, or carve a small ledge in the nether
    private static Location fallback(World world, List<int[]> columns, boolean nether, int targetY) {
        if (!nether) {
            Block ground = world.getHighestBlockAt(columns.get(0)[0], columns.get(0)[1], HeightMap.MOTION_BLOCKING_NO_LEAVES);
            return center(ground.getRelative(BlockFace.UP));
        }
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

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
