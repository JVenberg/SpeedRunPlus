package com.fx.srp.managers.practice;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/** A stronghold read from chunk snapshots: its portal room and floors to start on. */
final class StrongholdInterior {

    // Pieces reach about 112 blocks past the start piece in each direction
    private static final int MAX_REACH = 8;
    private static final int MAX_CHUNKS = 300;
    // Fewer stronghold blocks than this on a chunk edge means the stronghold doesn't cross it
    private static final int MIN_EDGE_BLOCKS = 3;
    private static final int NEAR_START = 40;
    private static final int WALL_SCAN = 12;
    private static final int MIN_WALLS = 2;
    private static final int CEILING_SCAN = 10;
    private static final int LIBRARY_REACH = 7;
    private static final int LIBRARY_HEIGHT = 8;
    // Iron bars this close mean a prison cell, which can trap a player
    private static final int BARS_REACH = 3;
    private static final int WET_REACH = 2;
    private static final int SPAWNER_REACH = 8;
    private static final int DOOR_SCAN = 16;
    // Frame ring middle to room middle, towards the door
    private static final double ROOM_SHIFT = 2.5;
    private static final int[][] SIDES = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
    /** What strongholds are built and furnished with; other solid blocks mean a cave. */
    private static final Set<Material> BUILT = built();

    private final World world;
    private final int startX;
    private final int startZ;
    private final long startedAt = System.currentTimeMillis();
    private final Map<Long, ChunkSnapshot> chunks = new HashMap<>();
    private final Set<Long> queued = new HashSet<>();
    /** Feet positions on a stronghold floor with air for the head. */
    private final List<int[]> floors = new ArrayList<>();
    private final List<int[]> frames = new ArrayList<>();
    private final List<int[]> spawners = new ArrayList<>();
    private final List<int[]> shelves = new ArrayList<>();

    StrongholdInterior(Location start) {
        world = start.getWorld();
        startX = start.getBlockX();
        startZ = start.getBlockZ();
        queued.add(FeatureLocator.chunkKey(startX >> 4, startZ >> 4));
    }

    private static Set<Material> built() {
        Set<Material> set = EnumSet.copyOf(PracticeTimers.STRONGHOLD_BLOCKS);
        set.addAll(EnumSet.of(Material.COBBLESTONE, Material.COBBLESTONE_STAIRS, Material.SMOOTH_STONE,
                Material.SMOOTH_STONE_SLAB, Material.STONE_SLAB, Material.OAK_PLANKS, Material.OAK_FENCE, Material.OAK_DOOR,
                Material.IRON_DOOR, Material.IRON_BARS, Material.LADDER, Material.CHEST, Material.BOOKSHELF,
                Material.STONE_BUTTON, Material.TORCH, Material.WALL_TORCH, Material.COBWEB, Material.SPAWNER));
        return set;
    }

    /** The chunk to read first: the start piece's. */
    Set<Long> firstChunks() {
        return Set.copyOf(queued);
    }

    int chunkCount() {
        return chunks.size();
    }

    long elapsedMillis() {
        return System.currentTimeMillis() - startedAt;
    }

    /** Reads loaded chunks; returns the unread neighbors the stronghold runs into. */
    Set<Long> read(List<ChunkSnapshot> snapshots) {
        Set<Long> next = new HashSet<>();
        int startChunkX = startX >> 4;
        int startChunkZ = startZ >> 4;
        for (ChunkSnapshot chunk : snapshots) {
            chunks.put(FeatureLocator.chunkKey(chunk.getX(), chunk.getZ()), chunk);
            int[] edges = scan(chunk);
            for (int side = 0; side < SIDES.length; side++) {
                int cx = chunk.getX() + SIDES[side][0];
                int cz = chunk.getZ() + SIDES[side][1];
                if (edges[side] < MIN_EDGE_BLOCKS || Math.abs(cx - startChunkX) > MAX_REACH
                        || Math.abs(cz - startChunkZ) > MAX_REACH || queued.size() >= MAX_CHUNKS) continue;
                long key = FeatureLocator.chunkKey(cx, cz);
                if (queued.add(key)) next.add(key);
            }
        }
        return next;
    }

    // Returns stronghold block counts on the north, south, west and east edges
    private int[] scan(ChunkSnapshot chunk) {
        int[] edges = new int[SIDES.length];
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int top = PracticeTimers.STRONGHOLD_TOP;
        Material[] column = new Material[top + 3];
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 1; y < column.length; y++) column[y] = chunk.getBlockType(x, y, z);
                for (int y = 1; y <= top; y++) {
                    Material type = column[y];
                    if (type == Material.END_PORTAL_FRAME) frames.add(new int[]{baseX + x, y, baseZ + z});
                    else if (type == Material.SPAWNER) spawners.add(new int[]{baseX + x, y, baseZ + z});
                    else if (type == Material.BOOKSHELF) shelves.add(new int[]{baseX + x, y, baseZ + z});
                    if (!PracticeTimers.STRONGHOLD_BLOCKS.contains(type)) continue;
                    if (column[y + 1].isAir() && column[y + 2].isAir()) floors.add(new int[]{baseX + x, y + 1, baseZ + z});
                    if (z == 0) edges[0]++;
                    if (z == 15) edges[1]++;
                    if (x == 0) edges[2]++;
                    if (x == 15) edges[3]++;
                }
            }
        }
        return edges;
    }

    /** The portal room's middle at frame height, facing its door; null without frames. */
    Location room() {
        if (frames.isEmpty()) return null;
        double x = 0;
        double z = 0;
        for (int[] frame : frames) {
            x += frame[0] + 0.5;
            z += frame[2] + 0.5;
        }
        x /= frames.size();
        z /= frames.size();
        int y = frames.get(0)[1];
        Vector door = doorDirection(x, y, z);
        Location room = new Location(world, x + door.getX() * ROOM_SHIFT, y, z + door.getZ() * ROOM_SHIFT);
        room.setDirection(door);
        return room;
    }

    // The spawner faces the door; failing that, the door is the longest open side
    private Vector doorDirection(double x, int y, double z) {
        int[] spawner = spawners.stream().filter(s -> Math.hypot(s[0] + 0.5 - x, s[2] + 0.5 - z) <= SPAWNER_REACH)
                .findFirst().orElse(null);
        if (spawner != null) {
            double dx = spawner[0] + 0.5 - x;
            double dz = spawner[2] + 0.5 - z;
            return Math.abs(dx) > Math.abs(dz) ? new Vector(Math.signum(dx), 0, 0) : new Vector(0, 0, Math.signum(dz));
        }
        int[] best = SIDES[0];
        int bestRun = -1;
        for (int[] side : SIDES) {
            int run = 0;
            while (run < DOOR_SCAN && isAir(type((int) Math.floor(x) + side[0] * (run + 1), y + 1,
                    (int) Math.floor(z) + side[1] * (run + 1)))) run++;
            if (run > bestRun) {
                bestRun = run;
                best = side;
            }
        }
        return new Vector(best[0], 0, best[1]);
    }

    /** A random fitting floor near the start, else the nearest fitting one, or null. */
    Location landing(Location room, Random random, int minDistance, int maxDistance) {
        List<int[]> usable = floors.stream().filter(feet -> awayFromRoom(feet, room, minDistance, maxDistance))
                .sorted(Comparator.comparingDouble(this::fromStart)).collect(Collectors.toList());
        List<int[]> near = usable.stream().filter(feet -> fromStart(feet) <= NEAR_START).collect(Collectors.toList());
        Collections.shuffle(near, random);
        for (List<int[]> pool : List.of(near, usable)) {
            for (int[] feet : pool) {
                if (fits(feet[0], feet[1], feet[2])) return new Location(world, feet[0] + 0.5, feet[1], feet[2] + 0.5);
            }
        }
        return null;
    }

    private double fromStart(int[] feet) {
        return Math.hypot(feet[0] + 0.5 - startX, feet[2] + 0.5 - startZ);
    }

    private boolean awayFromRoom(int[] feet, Location room, int minDistance, int maxDistance) {
        double toRoom = Math.hypot(feet[0] + 0.5 - room.getX(), feet[2] + 0.5 - room.getZ());
        if (toRoom < minDistance || toRoom > maxDistance) return false;
        for (int[] frame : frames) {
            if (Math.hypot(feet[0] - frame[0], feet[2] - frame[2]) < minDistance) return false;
        }
        return true;
    }

    private boolean fits(int x, int y, int z) {
        for (int[] shelf : shelves) {
            if (Math.abs(shelf[0] - x) <= LIBRARY_REACH && Math.abs(shelf[2] - z) <= LIBRARY_REACH
                    && Math.abs(shelf[1] - y) <= LIBRARY_HEIGHT) return false;
        }
        return dry(x, y, z) && !nearBars(x, y, z) && roofed(x, y, z) && walled(x, y, z);
    }

    private boolean dry(int x, int y, int z) {
        for (int dx = -WET_REACH; dx <= WET_REACH; dx++) {
            for (int dz = -WET_REACH; dz <= WET_REACH; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    Material type = type(x + dx, y + dy, z + dz);
                    if (type == null || type == Material.WATER || PracticeGrounds.isHazard(type)) return false;
                }
            }
        }
        return true;
    }

    private boolean nearBars(int x, int y, int z) {
        for (int dx = -BARS_REACH; dx <= BARS_REACH; dx++) {
            for (int dz = -BARS_REACH; dz <= BARS_REACH; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    if (type(x + dx, y + dy, z + dz) == Material.IRON_BARS) return true;
                }
            }
        }
        return false;
    }

    private boolean roofed(int x, int y, int z) {
        for (int up = 2; up <= CEILING_SCAN; up++) {
            Material type = type(x, y + up, z);
            if (!isAir(type)) return type != null && BUILT.contains(type);
        }
        return false;
    }

    // Only stronghold blocks along each side, with at least two walls, so not a cave
    private boolean walled(int x, int y, int z) {
        int walls = 0;
        for (int[] side : SIDES) {
            for (int height = 0; height <= 1; height++) {
                for (int step = 1; step <= WALL_SCAN; step++) {
                    Material type = type(x + side[0] * step, y + height, z + side[1] * step);
                    if (isAir(type)) continue;
                    if (type == null || !BUILT.contains(type)) return false;
                    if (height == 0) walls++;
                    break;
                }
            }
        }
        return walls >= MIN_WALLS;
    }

    private static boolean isAir(Material type) {
        return type != null && type.isAir();
    }

    // Null outside the chunks read
    private Material type(int x, int y, int z) {
        if (y < 0 || y > 255) return null;
        ChunkSnapshot chunk = chunks.get(FeatureLocator.chunkKey(x >> 4, z >> 4));
        return chunk == null ? null : chunk.getBlockType(x & 15, y, z & 15);
    }
}
