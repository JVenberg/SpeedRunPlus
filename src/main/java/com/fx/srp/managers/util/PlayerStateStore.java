package com.fx.srp.managers.util;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.model.player.Speedrunner;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.advancement.Advancement;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Keeps each runner's pre-run state in {@code saved-states/<uuid>.yml} while their inventory is cleared,
 * so a restart or crash during a run cannot lose it.
 *
 * <p>Provides a singleton instance accessible via {@link #getInstance()}.</p>
 */
public final class PlayerStateStore {

    private static final PlayerStateStore INSTANCE = new PlayerStateStore(SpeedRunPlus.getPlugin(SpeedRunPlus.class));

    private static final String INVENTORY = "inventory";
    private static final String ARMOR = "armor";
    private static final String SIZE = ".size";

    private final Logger logger = Bukkit.getLogger();
    private final File dir;

    private PlayerStateStore(SpeedRunPlus plugin) {
        this.dir = new File(plugin.getDataFolder(), "saved-states");
    }

    public static PlayerStateStore getInstance() {
        return INSTANCE;
    }

    /** Writes the runner's captured state to disk; does nothing if no state was captured. */
    public void save(Speedrunner runner) {
        if (runner.getSavedInventory() == null) return;
        Player player = runner.getPlayer();

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("name", player.getName());
        yaml.set("game-mode", runner.getSavedGameMode().name());
        yaml.set("level", runner.getSavedLevel());
        yaml.set("exp", (double) runner.getSavedExp());
        writeItems(yaml, INVENTORY, runner.getSavedInventory());
        writeItems(yaml, ARMOR, runner.getSavedArmor());

        List<Map<String, Object>> advancements = new ArrayList<>();
        runner.getSavedAdvancements().forEach((advancement, criteria) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", advancement.getKey().toString());
            entry.put("criteria", new ArrayList<>(criteria));
            advancements.add(entry);
        });
        yaml.set("advancements", advancements);

        File file = file(player.getUniqueId());
        File tmp = new File(dir, file.getName() + ".tmp");
        try {
            Files.createDirectories(dir.toPath());
            yaml.save(tmp);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            logger.warning("[SRP] Failed to save the pre-run state of " + player.getName() + ": " + e.getMessage());
        }
    }

    public void delete(UUID uuid) {
        try {
            Files.deleteIfExists(file(uuid).toPath());
        } catch (IOException e) {
            logger.warning("[SRP] Failed to delete saved state " + uuid + ": " + e.getMessage());
        }
    }

    /**
     * Gives a player back the pre-run state a run left on disk without restoring it.
     *
     * @return {@code true} if a saved state was restored
     */
    public boolean restorePending(Player player) {
        File file = file(player.getUniqueId());
        if (!file.exists()) return false;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (!yaml.contains(INVENTORY + SIZE) || !yaml.contains(ARMOR + SIZE)) {
            logger.warning("[SRP] Unreadable saved state for " + player.getName() + ", kept as " + file.getName() + ".bad");
            if (!file.renameTo(new File(dir, file.getName() + ".bad"))) delete(player.getUniqueId());
            return false;
        }

        Speedrunner runner = new Speedrunner(player, null);
        runner.setSavedGameMode(GameMode.valueOf(yaml.getString("game-mode", GameMode.SURVIVAL.name())));
        runner.setSavedLevel(yaml.getInt("level"));
        runner.setSavedExp((float) yaml.getDouble("exp"));
        runner.setSavedInventory(readItems(yaml, INVENTORY));
        runner.setSavedArmor(readItems(yaml, ARMOR));
        runner.setSavedAdvancements(readAdvancements(yaml));

        // A crash during the countdown or a pause leaves the player frozen
        player.setInvulnerable(false);
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
        runner.restoreState();
        logger.info("[SRP] Restored the pre-run state of " + player.getName() + " from disk");
        return true;
    }

    public boolean hasPending(UUID uuid) {
        return file(uuid).exists();
    }

    private File file(UUID uuid) {
        return new File(dir, uuid + ".yml");
    }

    private static void writeItems(YamlConfiguration yaml, String path, ItemStack[] items) {
        yaml.set(path + SIZE, items.length);
        for (int i = 0; i < items.length; i++) {
            if (items[i] != null) yaml.set(path + "." + i, items[i]);
        }
    }

    private static ItemStack[] readItems(YamlConfiguration yaml, String path) {
        ItemStack[] items = new ItemStack[yaml.getInt(path + SIZE)];
        for (int i = 0; i < items.length; i++) {
            items[i] = yaml.getItemStack(path + "." + i);
        }
        return items;
    }

    private static Map<Advancement, Set<String>> readAdvancements(YamlConfiguration yaml) {
        Map<String, Advancement> byKey = new HashMap<>();
        Bukkit.advancementIterator().forEachRemaining(advancement -> byKey.put(advancement.getKey().toString(), advancement));

        Map<Advancement, Set<String>> advancements = new HashMap<>();
        for (Map<?, ?> entry : yaml.getMapList("advancements")) {
            Advancement advancement = byKey.get(String.valueOf(entry.get("key")));
            Object criteria = entry.get("criteria");
            if (advancement == null || !(criteria instanceof List)) continue;
            Set<String> names = new HashSet<>();
            ((List<?>) criteria).forEach(name -> names.add(String.valueOf(name)));
            advancements.put(advancement, names);
        }
        return advancements;
    }
}
