package com.fx.srp.managers.util;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * What a player has in the lobby: an empty inventory, full health, adventure mode, and a guide book.
 */
public final class LobbyKit {

    private static final String CMD = "§2";
    private static final String TEXT = "§0";

    private static final List<String> PAGES = List.of(
            "§lSpeedrun Lobby§r\n\n"
                    + "Solo: " + CMD + "/srp start" + TEXT + "\n\n"
                    + "Coop: invite with\n" + CMD + "/srp coop request\n<name>" + TEXT + ". They type\n"
                    + CMD + "/srp coop accept" + TEXT + ".\nThen the leader types " + CMD + "/srp start" + TEXT + ".\n\n"
                    + "Press " + CMD + "J" + TEXT + " for a menu.",
            "§lThe lobby§r\n\n"
                    + "Right-click the signs. Booths for " + CMD + "Solo" + TEXT + ", " + CMD + "Coop" + TEXT + ", "
                    + CMD + "Battle" + TEXT + " and this " + CMD + "Guide" + TEXT + ".\n\n"
                    + "Practice hall to the south: one sign per drill. Sneak-click to go solo.\n\n"
                    + "PBs on the west wall, parkour through the east gate.",
            "§lSeed types§r\n\n"
                    + CMD + "/srp start village" + TEXT + "\n\n"
                    + "village, temple, shipwreck, ruined_portal or mapless. No type picks one for you.\n\n"
                    + CMD + "random" + TEXT + ": any of those\n"
                    + CMD + "unfiltered" + TEXT + ": any seed\n"
                    + CMD + "op" + TEXT + ": bastion and fortress much closer in the Nether.",
            "§lDuring a run§r\n\n"
                    + CMD + "/srp pause" + TEXT + "\n"
                    + CMD + "/srp resume" + TEXT + "\n"
                    + CMD + "/srp wp <name>" + TEXT + " marks a waypoint\n"
                    + CMD + "/srp here" + TEXT + " shares your spot\n"
                    + CMD + "/srp view" + TEXT + " sidebar\n"
                    + CMD + "/srp pb" + TEXT + " best times\n"
                    + CMD + "/srp leave" + TEXT + " quits a coop run",
            "§lDone for now?§r\n\n"
                    + CMD + "/srp stop" + TEXT + " saves the run and brings everyone here.\n\n"
                    + CMD + "/srp resume" + TEXT + " takes you all back, paused. Resume again to start the clock.\n\n"
                    + CMD + "/srp surrender" + TEXT + " ends the run for good.",
            "§lPractice§r\n\n"
                    + CMD + "/srp practice" + TEXT + " takes you and your party to your own survival worlds, walled off.\n\n"
                    + CMD + "tp bastion" + TEXT + ", " + CMD + "fortress" + TEXT + ", " + CMD + "village" + TEXT
                    + " and more take the party near a fresh one, with kits and timers.",
            "§lPractice drills§r\n\n"
                    + CMD + "tp stronghold hunt" + TEXT + ": find it with eyes.\n"
                    + CMD + "tp stronghold blind" + TEXT + ": get there from the nether.\n\n"
                    + "Bastion: get 12 pearls. Fortress: get 6 rods.\n\n"
                    + "Add " + CMD + "solo" + TEXT + " to go alone, " + CMD + "no-kit" + TEXT + " to keep your stuff.",
            "§lPortal room§r\n\n"
                    + CMD + "tp stronghold inside" + TEXT + ": start inside a stronghold, at least 30 blocks from the"
                    + " portal room.\n\n"
                    + "Find the room with the pie chart (" + CMD + "Shift+F3" + TEXT
                    + "): its spawner shows under blockentities.",
            "§lPractice, again§r\n\n"
                    + CMD + "/srp practice retry" + TEXT + " goes back to the last start, fresh kit and timer.\n\n"
                    + CMD + "bring" + TEXT + " pulls your party to you.\n\n"
                    + CMD + "rebuild" + TEXT + " makes new worlds with a new seed.\n\n"
                    + CMD + "/srp practice leave" + TEXT + " comes back.",
            "§lGood to know§r\n\n"
                    + "Logging off saves your spot and pauses the run.\n\n"
                    + "One saved run at a time: resume or surrender it before starting another.\n\n"
                    + CMD + "/srp help" + TEXT + " lists everything."
    );

    private LobbyKit() {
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
        Bukkit.getScheduler().runTaskLater(JavaPlugin.getProvidingPlugin(LobbyKit.class), () -> {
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
        meta.setPages(PAGES);
        book.setItemMeta(meta);
        return book;
    }
}
