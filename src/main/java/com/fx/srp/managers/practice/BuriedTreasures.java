package com.fx.srp.managers.practice;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Biome;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** Finds buried treasure from the seed, as 1.16.1 places it, without loading chunks. */
final class BuriedTreasures {

    private static final long SALT = 10387320;
    private static final long X_FACTOR = 341873128712L;
    private static final long Z_FACTOR = 132897987541L;
    private static final float CHANCE = 0.01f;
    // The chest's column within its chunk, and where vanilla reads the chunk's biome
    private static final int CHEST_OFFSET = 9;
    private static final int BIOME_OFFSET = 8;
    private static final Set<Biome> BIOMES = EnumSet.of(Biome.BEACH, Biome.SNOWY_BEACH);

    private BuriedTreasures() {
    }

    /** The nearest chest column in the first chunk ring around {@code origin} with any. */
    static Optional<Location> nearest(World world, Location origin, int radius) {
        int cx = origin.getBlockX() >> 4;
        int cz = origin.getBlockZ() >> 4;
        Random random = new Random();
        for (int ring = 0; ring <= radius; ring++) {
            Optional<Location> found = ring(cx, cz, ring)
                    .filter(chunk -> placed(world, random, chunk[0], chunk[1]))
                    .map(chunk -> chest(world, chunk, origin.getY()))
                    .min(Comparator.comparingDouble(at -> at.distanceSquared(origin)));
            if (found.isPresent()) return found;
        }
        return Optional.empty();
    }

    private static Location chest(World world, int[] chunk, double y) {
        return new Location(world, (chunk[0] << 4) + CHEST_OFFSET, y, (chunk[1] << 4) + CHEST_OFFSET);
    }

    private static Stream<int[]> ring(int cx, int cz, int ring) {
        if (ring == 0) return Stream.of(new int[]{cx, cz});
        // The two outer columns in full, and only the ends of the columns between
        return IntStream.rangeClosed(-ring, ring).boxed().flatMap(dx -> Math.abs(dx) == ring
                ? IntStream.rangeClosed(-ring, ring).mapToObj(dz -> new int[]{cx + dx, cz + dz})
                : Stream.of(new int[]{cx + dx, cz - ring}, new int[]{cx + dx, cz + ring}));
    }

    private static boolean placed(World world, Random random, int x, int z) {
        random.setSeed(x * X_FACTOR + z * Z_FACTOR + world.getSeed() + SALT);
        boolean rolled = random.nextFloat() < CHANCE;
        return rolled && BIOMES.contains(world.getBiome((x << 4) + BIOME_OFFSET, 0, (z << 4) + BIOME_OFFSET));
    }
}
