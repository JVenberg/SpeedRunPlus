package com.fx.srp.managers.practice;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** A stronghold read from chunk snapshots: its portal room and floors to start on. */
final class StrongholdInterior {

    // Pieces reach about 112 blocks past the start piece in each direction
    private static final int MAX_REACH = 8;
    private static final int MAX_CHUNKS = 300;
    // Fewer stronghold blocks than this on a chunk edge means the stronghold doesn't cross it
    private static final int MIN_EDGE_BLOCKS = 3;
    private static final int NEAR_START = 40;
    private static final int LIBRARY_REACH = 7;
    private static final int LIBRARY_HEIGHT = 8;
    private static final int SPAWNER_REACH = 8;
    // Frame ring middle to room middle, towards the door
    private static final double ROOM_SHIFT = 2.5;

    private final World world;
    private final int startX;
    private final int startZ;
    private final long startedAt = System.currentTimeMillis();
    private final Set<Long> queued = new HashSet<>();
    private final StrongholdBlocks blocks = new StrongholdBlocks();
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

    /** The chunk to read first: the start piece's. */
    Set<Long> firstChunks() {
        return Set.copyOf(queued);
    }

    String progress() {
        return String.format("%d chunks read in %d ms", blocks.chunkCount(), System.currentTimeMillis() - startedAt);
    }

    /** Reads loaded chunks; returns the unread neighbors the stronghold runs into. */
    Set<Long> read(List<ChunkSnapshot> snapshots) {
        Set<Long> next = new HashSet<>();
        for (ChunkSnapshot chunk : snapshots) {
            blocks.add(chunk);
            int[] edges = scan(chunk);
            for (int side = 0; side < edges.length; side++) {
                int cx = chunk.getX() + StrongholdBlocks.SIDES[side][0];
                int cz = chunk.getZ() + StrongholdBlocks.SIDES[side][2];
                if (edges[side] < MIN_EDGE_BLOCKS || Math.abs(cx - (startX >> 4)) > MAX_REACH
                        || Math.abs(cz - (startZ >> 4)) > MAX_REACH || queued.size() >= MAX_CHUNKS) continue;
                long key = FeatureLocator.chunkKey(cx, cz);
                if (queued.add(key)) next.add(key);
            }
        }
        return next;
    }

    // Returns stronghold block counts on the north, south, west and east edges
    private int[] scan(ChunkSnapshot chunk) {
        int[][] counts = new int[16][16];
        Material[] column = new Material[PracticeTimers.STRONGHOLD_TOP + 3];
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) counts[x][z] = scanColumn(chunk, x, z, column);
        }
        int[] edges = new int[StrongholdBlocks.SIDES.length];
        for (int i = 0; i < 16; i++) {
            edges[0] += counts[i][0];
            edges[1] += counts[i][15];
            edges[2] += counts[0][i];
            edges[3] += counts[15][i];
        }
        return edges;
    }

    // Notes the column's frames, spawners, shelves and floors; returns its stronghold block count
    private int scanColumn(ChunkSnapshot chunk, int x, int z, Material[] column) {
        for (int y = 1; y < column.length; y++) column[y] = chunk.getBlockType(x, y, z);
        int worldX = (chunk.getX() << 4) + x;
        int worldZ = (chunk.getZ() << 4) + z;
        int count = 0;
        for (int y = 1; y <= PracticeTimers.STRONGHOLD_TOP; y++) {
            note(column[y], worldX, y, worldZ);
            if (!PracticeTimers.STRONGHOLD_BLOCKS.contains(column[y])) continue;
            count++;
            if (column[y + 1].isAir() && column[y + 2].isAir()) floors.add(new int[]{worldX, y + 1, worldZ});
        }
        return count;
    }

    private void note(Material type, int x, int y, int z) {
        if (type == Material.END_PORTAL_FRAME) frames.add(new int[]{x, y, z});
        else if (type == Material.SPAWNER) spawners.add(new int[]{x, y, z});
        else if (type == Material.BOOKSHELF) shelves.add(new int[]{x, y, z});
    }

    /** The portal room's middle at frame height, facing its door; empty without frames. */
    Optional<Location> room() {
        if (frames.isEmpty()) return Optional.empty();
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
        return Optional.of(room);
    }

    // The spawner faces the door; failing that, the door is the longest open side
    private Vector doorDirection(double x, int y, double z) {
        return spawners.stream().filter(s -> Math.hypot(s[0] + 0.5 - x, s[2] + 0.5 - z) <= SPAWNER_REACH).findFirst()
                .map(spawner -> axis(spawner[0] + 0.5 - x, spawner[2] + 0.5 - z))
                .orElseGet(() -> blocks.mostOpenSide(new int[]{(int) Math.floor(x), y + 1, (int) Math.floor(z)}));
    }

    private static Vector axis(double dx, double dz) {
        return Math.abs(dx) > Math.abs(dz) ? new Vector(Math.signum(dx), 0, 0) : new Vector(0, 0, Math.signum(dz));
    }

    /** A random fitting floor near the start, else the nearest fitting one. */
    Optional<Location> landing(Location room, Random random, int minDistance, int maxDistance) {
        List<int[]> usable = floors.stream().filter(feet -> awayFromRoom(feet, room, minDistance, maxDistance))
                .sorted(Comparator.comparingDouble(this::fromStart)).collect(Collectors.toList());
        List<int[]> near = usable.stream().filter(feet -> fromStart(feet) <= NEAR_START).collect(Collectors.toList());
        Collections.shuffle(near, random);
        return Stream.concat(near.stream(), usable.stream()).filter(this::fits).findFirst()
                .map(feet -> new Location(world, feet[0] + 0.5, feet[1], feet[2] + 0.5));
    }

    private double fromStart(int[] feet) {
        return Math.hypot(feet[0] + 0.5 - startX, feet[2] + 0.5 - startZ);
    }

    private boolean awayFromRoom(int[] feet, Location room, int minDistance, int maxDistance) {
        double toRoom = Math.hypot(feet[0] + 0.5 - room.getX(), feet[2] + 0.5 - room.getZ());
        return toRoom >= minDistance && toRoom <= maxDistance
                && frames.stream().allMatch(frame -> Math.hypot(feet[0] - frame[0], feet[2] - frame[2]) >= minDistance);
    }

    private boolean fits(int[] feet) {
        return shelves.stream().noneMatch(shelf -> Math.abs(shelf[0] - feet[0]) <= LIBRARY_REACH
                && Math.abs(shelf[2] - feet[2]) <= LIBRARY_REACH && Math.abs(shelf[1] - feet[1]) <= LIBRARY_HEIGHT)
                && blocks.fits(feet);
    }
}
