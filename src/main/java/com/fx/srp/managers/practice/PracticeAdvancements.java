package com.fx.srp.managers.practice;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Gives back on leaving the advancements a player had on entering; stored on the player across restarts. */
final class PracticeAdvancements {

    private PracticeAdvancements() {
    }

    /** Remembers the player's advancements, unless an earlier visit's are still waiting to come back. */
    static void remember(Player player, NamespacedKey key) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (data.has(key, PersistentDataType.STRING)) return;
        StringBuilder saved = new StringBuilder();
        forEachTracked(advancement -> {
            Collection<String> criteria = player.getAdvancementProgress(advancement).getAwardedCriteria();
            if (!criteria.isEmpty()) saved.append(advancement.getKey()).append('=').append(String.join(",", criteria)).append('\n');
        });
        data.set(key, PersistentDataType.STRING, saved.toString());
    }

    /** Revokes every criterion earned since {@link #remember}. Revoking never fires advancement events. */
    static void restore(Player player, NamespacedKey key) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        String saved = data.get(key, PersistentDataType.STRING);
        if (saved == null) return;
        Map<String, Set<String>> before = new HashMap<>();
        for (String line : saved.split("\n")) {
            int split = line.indexOf('=');
            if (split > 0) before.put(line.substring(0, split), new HashSet<>(Arrays.asList(line.substring(split + 1).split(","))));
        }
        forEachTracked(advancement -> {
            AdvancementProgress progress = player.getAdvancementProgress(advancement);
            Set<String> kept = before.getOrDefault(advancement.getKey().toString(), Set.of());
            progress.getAwardedCriteria().stream().filter(criterion -> !kept.contains(criterion))
                    .forEach(progress::revokeCriteria);
        });
        data.remove(key);
    }

    // Recipe unlocks don't matter to runs, and skipping them keeps the stored text small
    private static void forEachTracked(Consumer<Advancement> action) {
        Bukkit.getServer().advancementIterator().forEachRemaining(advancement -> {
            if (!advancement.getKey().getKey().startsWith("recipes/")) action.accept(advancement);
        });
    }
}
