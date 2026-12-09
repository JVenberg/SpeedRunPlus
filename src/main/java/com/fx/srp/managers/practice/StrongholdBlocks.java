package com.fx.srp.managers.practice;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/** The stronghold chunks read so far, and the space around a block in them. */
final class StrongholdBlocks {

    /** North, south, west and east, as x, y, z steps. */
    static final int[][] SIDES = {{0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
    private static final int[] UP = {0, 1, 0};
    private static final int WALL_SCAN = 12;
    private static final int MIN_WALLS = 2;
    private static final int CEILING_SCAN = 9;
    private static final int DOOR_SCAN = 16;
    private static final List<int[]> WET_BOX = box(2, -1, 2);
    // Iron bars this close mean a prison cell, which can trap a player
    private static final List<int[]> BARS_BOX = box(3, 0, 1);
    /** What strongholds are built and furnished with; other solid blocks mean a cave. */
    private static final Set<Material> BUILT = built();

    private final Map<Long, ChunkSnapshot> chunks = new HashMap<>();

    /** What comes first past the air in one direction. */
    private enum Ahead { NOTHING, STRONGHOLD, OTHER }

    private static Set<Material> built() {
        Set<Material> set = EnumSet.copyOf(PracticeTimers.STRONGHOLD_BLOCKS);
        set.addAll(EnumSet.of(Material.COBBLESTONE, Material.COBBLESTONE_STAIRS, Material.SMOOTH_STONE,
                Material.SMOOTH_STONE_SLAB, Material.STONE_SLAB, Material.OAK_PLANKS, Material.OAK_FENCE,
                Material.OAK_DOOR, Material.IRON_DOOR, Material.IRON_BARS, Material.LADDER, Material.CHEST,
                Material.BOOKSHELF, Material.STONE_BUTTON, Material.TORCH, Material.WALL_TORCH, Material.COBWEB,
                Material.SPAWNER));
        return set;
    }

    private static List<int[]> box(int reach, int bottom, int top) {
        List<int[]> offsets = new ArrayList<>();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                for (int dy = bottom; dy <= top; dy++) offsets.add(new int[]{dx, dy, dz});
            }
        }
        return offsets;
    }

    void add(ChunkSnapshot chunk) {
        chunks.put(FeatureLocator.chunkKey(chunk.getX(), chunk.getZ()), chunk);
    }

    int chunkCount() {
        return chunks.size();
    }

    /** Dry, clear of cell bars, and under the stronghold's ceiling between its walls. */
    boolean fits(int[] feet) {
        return safe(feet) && walled(feet);
    }

    /** Dry, away from bars and under a stronghold ceiling, but maybe beside a cave. */
    boolean safe(int[] feet) {
        return dry(feet) && !nearBars(feet) && ahead(above(feet), UP, CEILING_SCAN) == Ahead.STRONGHOLD;
    }

    /** The side with the longest air run from the block; earlier sides win ties. */
    Vector mostOpenSide(int[] from) {
        int[] best = SIDES[0];
        int bestRun = -1;
        for (int[] side : SIDES) {
            int run = openRun(from, side);
            if (run > bestRun) {
                bestRun = run;
                best = side;
            }
        }
        return new Vector(best[0], best[1], best[2]);
    }

    private boolean dry(int[] feet) {
        return !any(feet, WET_BOX,
                type -> type.map(t -> t == Material.WATER || PracticeGrounds.isHazard(t)).orElse(true));
    }

    private boolean nearBars(int[] feet) {
        return any(feet, BARS_BOX, type -> type.filter(t -> t == Material.IRON_BARS).isPresent());
    }

    // Only stronghold blocks along each side, with at least two walls, so not a cave
    private boolean walled(int[] feet) {
        int walls = 0;
        for (int[] side : SIDES) {
            Ahead low = ahead(feet, side, WALL_SCAN);
            if (low == Ahead.OTHER || ahead(above(feet), side, WALL_SCAN) == Ahead.OTHER) return false;
            if (low == Ahead.STRONGHOLD) walls++;
        }
        return walls >= MIN_WALLS;
    }

    private boolean any(int[] around, List<int[]> box, Predicate<Optional<Material>> test) {
        return box.stream().anyMatch(d -> test.test(type(around[0] + d[0], around[1] + d[1], around[2] + d[2])));
    }

    private Ahead ahead(int[] from, int[] direction, int reach) {
        for (int step = 1; step <= reach; step++) {
            Optional<Material> type = step(from, direction, step);
            if (type.filter(Material::isAir).isEmpty()) {
                return type.filter(BUILT::contains).isPresent() ? Ahead.STRONGHOLD : Ahead.OTHER;
            }
        }
        return Ahead.NOTHING;
    }

    private int openRun(int[] from, int[] side) {
        int run = 0;
        while (run < DOOR_SCAN && step(from, side, run + 1).filter(Material::isAir).isPresent()) run++;
        return run;
    }

    private Optional<Material> step(int[] from, int[] direction, int steps) {
        return type(from[0] + direction[0] * steps, from[1] + direction[1] * steps, from[2] + direction[2] * steps);
    }

    // Empty outside the chunks read
    private Optional<Material> type(int x, int y, int z) {
        if (y < 0 || y > 255) return Optional.empty();
        return Optional.ofNullable(chunks.get(FeatureLocator.chunkKey(x >> 4, z >> 4)))
                .map(chunk -> chunk.getBlockType(x & 15, y, z & 15));
    }

    private static int[] above(int[] block) {
        return new int[]{block[0], block[1] + 1, block[2]};
    }
}
