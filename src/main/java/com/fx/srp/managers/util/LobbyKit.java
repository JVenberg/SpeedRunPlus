package com.fx.srp.managers.util;

import com.fx.srp.config.Text;
import com.fx.srp.util.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BookMeta;


/**
 * What a player has in the lobby: an empty inventory, full health, adventure mode, and a guide book.
 */
public final class LobbyKit {

    private LobbyKit() {
    }

    /** Where players arrive in the lobby: the middle of the main world's spawn block. */
    public static Location spawn() {
        return Bukkit.getWorlds().get(0).getSpawnLocation().add(0.5, 0, 0.5);
    }

    /**
     * Resets the player for the lobby and hands them the guide.
     *
     * @param player the player
     */
    public static void apply(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(null);
        inventory.setItemInOffHand(null);
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));

        player.setGameMode(GameMode.ADVENTURE);
        AttributeInstance maxHealth = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        player.setHealth(maxHealth != null ? maxHealth.getValue() : 20.0);
        player.setFoodLevel(20);
        player.setSaturation(20f);
        player.setLevel(0);
        player.setExp(0f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setWalkSpeed(0.2f);
        player.setFlySpeed(0.1f);
        player.setInvulnerable(false);
        player.setBedSpawnLocation(null, true);
        player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());

        inventory.setItem(0, guide());

        // Multiverse sets the world's game mode a tick after a world change
        Tasks.later(() -> {
            if (player.isOnline() && player.getWorld().equals(Bukkit.getWorlds().get(0))) player.setGameMode(GameMode.ADVENTURE);
        }, 5L);
    }

    /** Revokes every advancement, without the chat messages awarding them back would cause. */
    public static void clearAdvancements(Player player) {
        Bukkit.getServer().advancementIterator().forEachRemaining(advancement -> {
            AdvancementProgress progress = player.getAdvancementProgress(advancement);
            progress.getAwardedCriteria().forEach(progress::revokeCriteria);
        });
    }

    /** A fresh copy of the guide book. */
    public static ItemStack guide() {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        if (meta == null) return book;
        meta.setTitle("Speedrun Guide");
        meta.setAuthor("SpeedRunPlus");
        meta.setPages(Text.lines("guide"));
        book.setItemMeta(meta);
        return book;
    }
}
