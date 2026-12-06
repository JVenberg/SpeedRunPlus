package com.fx.srp.managers.practice;

import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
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

import java.util.ArrayList;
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

/**
 * Finds a structure inside the practice border and a safe place to land near it. Locating runs one search per
 * tick on the main thread; the chunks around the find are generated asynchronously before anything reads them.
 * Searches never mark structures as explored, which vanilla would save for good; freshness is tracked here.
 */
public class FeatureLocator {

    private static final int MAX_ATTEMPTS = 12;
    private static final int TYPED_BASTION_ATTEMPTS = 24;
    private static final int LANDING_COLUMNS = 24;
    private static final long TIMEOUT_MS = 40_000;
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    // How far around a landing spot the safety checks read blocks
    private static final int SCAN = 3;
    private static final int MAX_STEP_DOWN = 3;
    private static final int VIEW = 16;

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

    /** A running search; cancel it when the player leaves. */
    public static final class Job {
        private final World world;
        private final PracticeFeature feature;
        private final BastionType wanted;
        private final BiConsumer<Result, String> callback;
        private final long startedAt = System.currentTimeMillis();
        private final Set<Long> seen = new HashSet<>();
        private Location revisit;
        private int attempts;
        private boolean cancelled;

        private Job(World world, PracticeFeature feature, BastionType wanted, BiConsumer<Result, String> callback) {
            this.world = world;
            this.feature = feature;
            this.wanted = wanted;
            this.callback = callback;
        }

        public void cancel() {
            cancelled = true;
        }
    }

    private final Plugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Set<Long>> visited = new HashMap<>();
    private final Map<UUID, Map<Long, BastionType>> bastionTypes = new HashMap<>();

    public FeatureLocator(Plugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Starts looking for a feature.
     *
     * @param wanted   the bastion layout to insist on, or {@code null} for any
     * @param callback gets the result, or {@code null} and a reason
     */
    public Job locate(World world, PracticeFeature feature, BastionType wanted, BiConsumer<Result, String> callback) {
        Job job = new Job(world, feature, wanted, callback);
        Bukkit.getScheduler().runTask(plugin, () -> attempt(job));
        return job;
    }

    /** Forgets which structures were visited, for a rebuilt set of worlds. */
    public void clear() {
        visited.clear();
        bastionTypes.clear();
    }

    private void attempt(Job job) {
        if (job.cancelled) return;
        int maxAttempts = job.wanted != null ? TYPED_BASTION_ATTEMPTS : MAX_ATTEMPTS;
        if (job.attempts >= maxAttempts || System.currentTimeMillis() - job.startedAt > TIMEOUT_MS) {
            if (job.revisit != null) {
                Location again = job.revisit;
                job.revisit = null;
                load(job, again, true);
                return;
            }
            String what = job.wanted != null ? job.wanted.id() + " bastion" : job.feature.getDisplayName();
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
        if (found == null || !PracticeGrounds.insideBorder(found, 48) || !job.seen.add(chunkKey(found))) {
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
        load(job, found, false);
    }

    // A bastion of the wanted layout that an earlier search classified but nobody was sent to yet
    private Location knownBastion(Job job) {
        Set<Long> done = visited(job.world);
        return bastionTypes(job.world).entrySet().stream()
                .filter(entry -> entry.getValue() == job.wanted && !done.contains(entry.getKey()) && !job.seen.contains(entry.getKey()))
                .map(entry -> new Location(job.world, (int) (entry.getKey() >> 32) << 4, 64, (int) (long) entry.getKey() << 4))
                .findFirst().orElse(null);
    }

    private void load(Job job, Location structure, boolean again) {
        List<int[]> columns = landingColumns(structure, job.feature);
        int radius = job.feature == PracticeFeature.BASTION ? 4 : job.feature == PracticeFeature.FORTRESS ? 3 : 1;
        Set<Long> chunks = new HashSet<>();
        int cx = structure.getBlockX() >> 4;
        int cz = structure.getBlockZ() >> 4;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) chunks.add(chunkKey(cx + dx, cz + dz));
        }
        Set<Long> all = new HashSet<>(chunks);
        columns.forEach(column -> {
            for (int dx = -SCAN; dx <= SCAN; dx += 2 * SCAN) {
                for (int dz = -SCAN; dz <= SCAN; dz += 2 * SCAN) all.add(chunkKey((column[0] + dx) >> 4, (column[1] + dz) >> 4));
            }
            for (int step = 1; step <= VIEW; step++) {
                int[] ahead = towards(column[0], column[1], structure, step);
                all.add(chunkKey(ahead[0] >> 4, ahead[1] >> 4));
            }
        });

        CompletableFuture<?>[] loads = all.stream()
                .map(key -> job.world.getChunkAtAsync((int) (key >> 32), (int) (long) key, true))
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(loads).orTimeout(30, TimeUnit.SECONDS).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> loaded(job, structure, columns, chunks, error, again));
        });
    }

    private void next(Job job) {
        Bukkit.getScheduler().runTask(plugin, () -> attempt(job));
    }

    private void loaded(Job job, Location structure, List<int[]> columns, Set<Long> chunks, Throwable error, boolean again) {
        if (job.cancelled) return;
        if (error != null) {
            next(job);
            return;
        }
        World world = job.world;
        int targetY = 64;
        BastionType type = null;
        if (job.feature == PracticeFeature.BASTION) {
            int[] sumAndCount = new int[2];
            type = classifyBastion(world, chunks, sumAndCount);
            if (type != null) bastionTypes(world).put(chunkKey(structure), type);
            if (job.wanted != null && type != job.wanted) {
                next(job);
                return;
            }
            if (sumAndCount[1] > 0) targetY = sumAndCount[0] / sumAndCount[1];
        } else if (job.feature == PracticeFeature.FORTRESS) {
            targetY = spawnerHeight(world, chunks).orElse(64);
        }
        Location target = structure.clone();
        target.setY(job.feature.isNether() ? targetY : world.getHighestBlockYAt(structure.getBlockX(), structure.getBlockZ()));

        Location landing = job.feature.isNether() ? netherLanding(world, columns, targetY, target) : overworldLanding(world, columns);
        if (landing == null) landing = fallback(world, columns, job.feature, targetY);
        face(landing, target);
        visited(world).add(chunkKey(structure));
        job.callback.accept(new Result(landing, target, type, again), null);
    }

    private List<int[]> landingColumns(Location structure, PracticeFeature feature) {
        List<int[]> columns = new ArrayList<>();
        for (int i = 0; i < LANDING_COLUMNS; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = feature.getMinDistance() + random.nextDouble() * (feature.getMaxDistance() - feature.getMinDistance());
            Location column = new Location(structure.getWorld(), structure.getX() + Math.cos(angle) * distance, 64,
                    structure.getZ() + Math.sin(angle) * distance);
            column = PracticeGrounds.clampToBorder(column, 16);
            columns.add(new int[]{column.getBlockX(), column.getBlockZ()});
        }
        return columns;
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

    private static Location overworldLanding(World world, List<int[]> columns) {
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
            if (isClear(feet) && isClear(head)) return center(feet);
        }
        return water;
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
    private static Location fallback(World world, List<int[]> columns, PracticeFeature feature, int targetY) {
        if (!feature.isNether()) {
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

    private Set<Long> visited(World world) {
        return visited.computeIfAbsent(world.getUID(), uid -> new HashSet<>());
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
