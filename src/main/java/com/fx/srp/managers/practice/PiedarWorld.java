package com.fx.srp.managers.practice;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.loot.LootTables;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

/** The piedar range's flat world: its sign board, hidden blocks and tools. */
public final class PiedarWorld {

    public static final String NAME = "srp-piedar";
    static final int SURFACE = 62;
    private static final int BOARD_Z = -3;
    private static final int BOARD_HALF = 5;
    private static final int SIGN_Y = SURFACE + 2;
    private static final int FIRST_SIGN_X = -3;
    private static final String CLICK = ChatColor.GRAY + "[ Click ]";

    private PiedarWorld() {
    }

    public static boolean isRange(World world) {
        return NAME.equals(world.getName());
    }

    /** The sign board at spawn, which nobody may break. */
    public static boolean isBoard(Block block) {
        boolean onPlatform = Math.abs(block.getX()) <= BOARD_HALF && Math.abs(block.getZ()) <= -BOARD_Z;
        return isRange(block.getWorld()) && onPlatform && block.getY() >= SURFACE && block.getY() <= SURFACE + 3;
    }

    /** The scenario whose board sign this is. */
    static Optional<PiedarScenario> scenarioAt(Block block) {
        int offset = block.getX() - FIRST_SIGN_X;
        boolean signRow = block.getY() == SIGN_Y && block.getZ() == BOARD_Z + 1 && offset >= 0 && offset % 2 == 0;
        PiedarScenario[] scenarios = PiedarScenario.values();
        if (!isRange(block.getWorld()) || !signRow || offset / 2 >= scenarios.length) return Optional.empty();
        return Optional.of(scenarios[offset / 2]);
    }

    static Location arrival(World world) {
        return new Location(world, 0.5, SURFACE + 1, 1.5, 180, 0);
    }

    /** Deletes the last session's folder, so every startup begins on untouched sand. */
    static void deleteOld() throws IOException {
        if (Bukkit.getWorld(NAME) != null) return;
        Path folder = Bukkit.getWorldContainer().toPath().resolve(NAME);
        if (!Files.exists(folder)) return;
        try (Stream<Path> paths = Files.walk(folder)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    static World load() {
        World loaded = Bukkit.getWorld(NAME);
        if (loaded != null) return loaded;
        WorldCreator creator = new WorldCreator(NAME).generator(new PiedarGenerator()).generateStructures(false);
        World world = Optional.ofNullable(creator.createWorld())
                .orElseThrow(() -> new IllegalStateException("Could not create " + NAME));
        world.setKeepSpawnInMemory(false);
        world.setDifficulty(Difficulty.PEACEFUL);
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setTime(6000);
        world.setSpawnLocation(0, SURFACE + 1, 1);
        buildBoard(world);
        return world;
    }

    // A wall of scenario signs facing south, where players arrive
    private static void buildBoard(World world) {
        for (int x = -BOARD_HALF; x <= BOARD_HALF; x++) {
            for (int z = BOARD_Z; z <= -BOARD_Z; z++) {
                world.getBlockAt(x, SURFACE, z).setType(Material.SMOOTH_QUARTZ, false);
            }
            for (int y = SURFACE + 1; y <= SURFACE + 3; y++) {
                world.getBlockAt(x, y, BOARD_Z).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
            }
        }
        PiedarScenario[] scenarios = PiedarScenario.values();
        for (int i = 0; i < scenarios.length; i++) {
            PiedarScenario scenario = scenarios[i];
            writeSign(world.getBlockAt(FIRST_SIGN_X + 2 * i, SIGN_Y, BOARD_Z + 1),
                    ChatColor.GOLD + "" + ChatColor.BOLD + scenario.getTitle(),
                    ChatColor.WHITE + scenario.getDetail(), "", CLICK);
        }
        writeSign(world.getBlockAt(0, SURFACE + 3, BOARD_Z + 1),
                ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Piedar", ChatColor.WHITE + "Find it with",
                ChatColor.WHITE + "the pie chart", ChatColor.GRAY + "/srp practice leave");
    }

    private static void writeSign(Block block, String... lines) {
        block.setType(Material.DARK_OAK_WALL_SIGN, false);
        WallSign data = (WallSign) block.getBlockData();
        data.setFacing(BlockFace.SOUTH);
        block.setBlockData(data, false);
        Sign sign = (Sign) block.getState();
        for (int i = 0; i < lines.length; i++) sign.setLine(i, lines[i]);
        sign.update(true, false);
    }

    static void hide(Block block, Material type) {
        block.setType(type, false);
        if (block.getState() instanceof Chest) {
            Chest chest = (Chest) block.getState();
            chest.setLootTable(LootTables.BURIED_TREASURE.getLootTable());
            chest.update(true, false);
        } else if (block.getState() instanceof CreatureSpawner) {
            CreatureSpawner spawner = (CreatureSpawner) block.getState();
            spawner.setSpawnedType(EntityType.BLAZE);
            // Never active, so the hunt stays about the pie chart
            spawner.setRequiredPlayerRange(0);
            spawner.update(true, false);
        }
    }

    // Unbreakable fast tools, so digging never slows the attempt
    static void equip(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setItem(0, tool(Material.DIAMOND_SHOVEL));
        inventory.setItem(1, tool(Material.DIAMOND_PICKAXE));
        player.setGameMode(GameMode.SURVIVAL);
        player.setFoodLevel(20);
    }

    private static ItemStack tool(Material type) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setUnbreakable(true);
            meta.addEnchant(Enchantment.DIG_SPEED, 5, true);
            item.setItemMeta(meta);
        }
        return item;
    }
}
