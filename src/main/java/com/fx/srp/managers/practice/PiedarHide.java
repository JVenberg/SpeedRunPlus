package com.fx.srp.managers.practice;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.data.type.EndPortalFrame;
import org.bukkit.entity.EntityType;
import org.bukkit.loot.LootTables;
import org.bukkit.util.BoundingBox;

import java.util.List;
import java.util.Locale;
import java.util.Random;

/** What the range buries, just under the surface where the pie chart sees it. */
enum PiedarHide {
    CHEST("chest"),
    SPAWNER("spawner"),
    PORTAL("portal room");

    // Dungeon, fortress, stronghold and mineshaft spawners each draw their mob differently
    private static final List<EntityType> MOBS = List.of(EntityType.BLAZE, EntityType.SILVERFISH,
            EntityType.CAVE_SPIDER, EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER);
    private static final int CHEST_Y = PiedarWorld.SURFACE - 2;
    private static final int SPAWNER_Y = PiedarWorld.SURFACE - 10;
    private static final int ROOM_FLOOR = PiedarWorld.SURFACE - 12;
    private static final int ROOM_HALF_WIDTH = 5;
    private static final int ROOM_BACK = -8;
    private static final int ROOM_FRONT = 7;
    private static final int ROOM_HEIGHT = 7;
    private static final double EYE_CHANCE = 0.1;

    private final String noun;

    PiedarHide(String noun) {
        this.noun = noun;
    }

    String noun() {
        return noun;
    }

    /** One buried thing: its block entity, and every block that counts as reaching it. */
    static final class Placed {
        final PiedarHide hide;
        final String name;
        final Block marker;
        private final BoundingBox box;

        Placed(PiedarHide hide, String name, Block marker, BoundingBox box) {
            this.hide = hide;
            this.name = name;
            this.marker = marker;
            this.box = box;
        }

        boolean contains(Block block) {
            return block.getWorld().equals(marker.getWorld()) && box.contains(block.getX() + 0.5, block.getY() + 0.5,
                    block.getZ() + 0.5);
        }
    }

    Placed place(World world, int x, int z, Random random) {
        switch (this) {
            case CHEST:
                return chest(world.getBlockAt(x, CHEST_Y, z));
            case SPAWNER:
                return spawner(world.getBlockAt(x, SPAWNER_Y, z), MOBS.get(random.nextInt(MOBS.size())));
            case PORTAL:
            default:
                return portalRoom(world, x, z, random);
        }
    }

    private static Placed chest(Block block) {
        block.setType(Material.CHEST, false);
        Chest chest = (Chest) block.getState();
        chest.setLootTable(LootTables.BURIED_TREASURE.getLootTable());
        chest.update(true, false);
        return new Placed(CHEST, "chest", block, BoundingBox.of(block));
    }

    private static Placed spawner(Block block, EntityType mob) {
        setSpawner(block, mob);
        String name = mob.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " spawner";
        return new Placed(SPAWNER, name, block, BoundingBox.of(block));
    }

    private static void setSpawner(Block block, EntityType mob) {
        block.setType(Material.SPAWNER, false);
        CreatureSpawner spawner = (CreatureSpawner) block.getState();
        spawner.setSpawnedType(mob);
        // Never active, so the hunt stays about the pie chart
        spawner.setRequiredPlayerRange(0);
        spawner.update(true, false);
    }

    // A stronghold portal room: frames round a 3 by 3 hole, silverfish spawner behind
    private static Placed portalRoom(World world, int x, int z, Random random) {
        int top = ROOM_FLOOR + ROOM_HEIGHT;
        fill(world.getBlockAt(x - ROOM_HALF_WIDTH, ROOM_FLOOR, z + ROOM_BACK),
                world.getBlockAt(x + ROOM_HALF_WIDTH, top, z + ROOM_FRONT), Material.STONE_BRICKS);
        fill(world.getBlockAt(x - ROOM_HALF_WIDTH + 1, ROOM_FLOOR + 1, z + ROOM_BACK + 1),
                world.getBlockAt(x + ROOM_HALF_WIDTH - 1, top - 1, z + ROOM_FRONT - 1), Material.AIR);
        int y = ROOM_FLOOR + 2;
        fill(world.getBlockAt(x - 2, ROOM_FLOOR + 1, z), world.getBlockAt(x + 2, ROOM_FLOOR + 1, z + 4),
                Material.STONE_BRICKS);
        for (int i = -1; i <= 1; i++) {
            frame(world.getBlockAt(x + i, y, z), BlockFace.SOUTH, random);
            frame(world.getBlockAt(x + i, y, z + 4), BlockFace.NORTH, random);
            frame(world.getBlockAt(x - 2, y, z + 2 + i), BlockFace.EAST, random);
            frame(world.getBlockAt(x + 2, y, z + 2 + i), BlockFace.WEST, random);
        }
        fill(world.getBlockAt(x - 1, ROOM_FLOOR + 1, z - 5), world.getBlockAt(x + 1, ROOM_FLOOR + 1, z - 5),
                Material.STONE_BRICKS);
        Block marker = world.getBlockAt(x, y, z - 5);
        setSpawner(marker, EntityType.SILVERFISH);
        BoundingBox box = new BoundingBox(x - ROOM_HALF_WIDTH, ROOM_FLOOR, z + ROOM_BACK, x + ROOM_HALF_WIDTH + 1,
                top + 1, z + ROOM_FRONT + 1);
        return new Placed(PORTAL, "portal room", marker, box);
    }

    private static void frame(Block block, BlockFace facing, Random random) {
        block.setType(Material.END_PORTAL_FRAME, false);
        EndPortalFrame data = (EndPortalFrame) block.getBlockData();
        data.setFacing(facing);
        data.setEye(random.nextDouble() < EYE_CHANCE);
        block.setBlockData(data, false);
    }

    private static void fill(Block from, Block to, Material type) {
        World world = from.getWorld();
        for (int x = from.getX(); x <= to.getX(); x++) {
            for (int y = from.getY(); y <= to.getY(); y++) {
                for (int z = from.getZ(); z <= to.getZ(); z++) world.getBlockAt(x, y, z).setType(type, false);
            }
        }
    }
}
