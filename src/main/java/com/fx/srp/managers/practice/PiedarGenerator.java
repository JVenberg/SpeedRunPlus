package com.fx.srp.managers.practice;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.ChunkGenerator;

import java.util.Random;

/** Endless flat beach: bedrock, stone, then sand up to {@link PiedarWorld#SURFACE}. */
final class PiedarGenerator extends ChunkGenerator {

    private static final int SAND_DEPTH = 6;

    @Override
    public ChunkData generateChunkData(World world, Random random, int chunkX, int chunkZ, BiomeGrid biomes) {
        ChunkData chunk = createChunkData(world);
        chunk.setRegion(0, 0, 0, 16, 1, 16, Material.BEDROCK);
        chunk.setRegion(0, 1, 0, 16, PiedarWorld.SURFACE - SAND_DEPTH + 1, 16, Material.STONE);
        chunk.setRegion(0, PiedarWorld.SURFACE - SAND_DEPTH + 1, 0, 16, PiedarWorld.SURFACE + 1, 16, Material.SAND);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < world.getMaxHeight(); y += 4) biomes.setBiome(x, y, z, Biome.BEACH);
            }
        }
        return chunk;
    }

    @Override
    public boolean isParallelCapable() {
        return true;
    }
}
