package com.fx.srp.managers.util;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.model.player.Speedrunner;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Keeps each runner's pre-run state in {@code saved-states/<uuid>.yml} while they are in a run,
 * marking players who need the lobby kit if their run ends while they are away.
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
     * Clears what a run that ended while the player was away left on them, and drops their saved state.
     *
     * @return {@code true} if the player had a saved state
     */
    public boolean restorePending(Player player) {
        if (!hasPending(player.getUniqueId())) return false;
        LobbyKit.clearAdvancements(player);
        LobbyKit.apply(player);
        delete(player.getUniqueId());
        logger.info("[SRP] Cleared what an ended run left on " + player.getName());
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
}
