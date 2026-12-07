package com.fx.srp.managers.util;

import com.fx.srp.util.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.UUID;

/** Marks runners in {@code saved-states/<uuid>.yml}; a marked player is cleared on join. */
public final class PlayerStateStore {

    private PlayerStateStore() {
    }

    public static void mark(Player player) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("name", player.getName());
        store(player.getUniqueId()).save(yaml);
    }

    public static void clear(UUID uuid) {
        store(uuid).delete();
    }

    public static boolean isMarked(UUID uuid) {
        return store(uuid).exists();
    }

    /** Clears a marked player's run leftovers; false when they had no mark. */
    public static boolean restorePending(Player player) {
        if (!isMarked(player.getUniqueId())) return false;
        LobbyKit.clearAdvancements(player);
        LobbyKit.apply(player);
        clear(player.getUniqueId());
        Bukkit.getLogger().info("[SRP] Cleared what an ended run left on " + player.getName());
        return true;
    }

    private static YamlStore store(UUID uuid) {
        File folder = new File(JavaPlugin.getProvidingPlugin(PlayerStateStore.class).getDataFolder(), "saved-states");
        return new YamlStore(folder, uuid + ".yml");
    }
}
