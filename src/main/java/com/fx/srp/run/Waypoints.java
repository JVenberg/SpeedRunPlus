package com.fx.srp.run;

import com.fx.srp.util.Chat;
import com.fx.srp.util.ui.Bearing;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Named spots shared by everyone in a run, managed with {@code /srp wp}. */
public final class Waypoints {

    public static final int MAX = 6;
    public static final int MAX_NAME = 16;

    private final Runs runs;

    public Waypoints(Runs runs) {
        this.runs = runs;
    }

    /** Sets, removes, clears or lists waypoints, as {@code input} says. */
    public void handle(Player player, String input) {
        Optional<Run> found = runs.active(player.getUniqueId()).filter(Run::isInProgress);
        if (found.isEmpty()) {
            Chat.error(player, "Waypoints can only be set during a run.");
            return;
        }
        Run run = found.get();
        String text = Optional.ofNullable(ChatColor.stripColor(input)).orElse("").trim();
        String[] words = text.split("\\s+", 2);
        String verb = words[0].toLowerCase(Locale.ROOT);
        if (text.isEmpty()) list(run, player);
        else if ("clear".equalsIgnoreCase(text)) clear(run, player);
        else if (words.length == 2 && ("remove".equals(verb) || "delete".equals(verb))) remove(run, player, words[1]);
        else set(run, player, text);
    }

    private static void list(Run run, Player player) {
        if (run.getWaypoints().isEmpty()) {
            Chat.info(player, "No waypoints yet. Set one with /srp " + run.getMode().id() + " wp <name>.");
        }
        run.getWaypoints().forEach((name, location) -> player.sendMessage(ChatColor.GOLD + "◆ " + name + " "
                + ChatColor.GRAY + Bearing.coordinates(location)));
    }

    private static void clear(Run run, Player by) {
        run.getWaypoints().clear();
        announce(run, by, ChatColor.YELLOW + "cleared all waypoints");
    }

    private static void remove(Run run, Player by, String name) {
        Optional<String> found = find(run.getWaypoints(), name);
        if (found.isEmpty()) {
            Chat.error(by, "No waypoint named " + name + ".");
            return;
        }
        run.getWaypoints().remove(found.get());
        announce(run, by, ChatColor.YELLOW + "removed " + ChatColor.GOLD + found.get());
    }

    private static void set(Run run, Player by, String text) {
        Map<String, Location> waypoints = run.getWaypoints();
        String typed = text.length() > MAX_NAME ? text.substring(0, MAX_NAME) : text;
        Optional<String> existing = find(waypoints, typed);
        if (existing.isEmpty() && waypoints.size() >= MAX) {
            Chat.error(by, "A run can have " + MAX + " waypoints. Remove one with /srp "
                    + run.getMode().id() + " wp remove <name>.");
            return;
        }
        String name = existing.orElse(typed);
        Location location = by.getLocation();
        waypoints.put(name, location);
        announce(run, by, ChatColor.YELLOW + (existing.isPresent() ? "moved " : "set ") + ChatColor.GOLD
                + name + ChatColor.GRAY + " at " + Bearing.coordinates(location));
    }

    private static Optional<String> find(Map<String, Location> waypoints, String name) {
        return waypoints.keySet().stream().filter(key -> key.equalsIgnoreCase(name.trim())).findFirst();
    }

    private static void announce(Run run, Player by, String what) {
        String message = ChatColor.GOLD + "[Waypoint] " + ChatColor.WHITE + by.getName() + " " + what;
        run.getOnlinePlayers().forEach(player -> {
            player.sendMessage(message);
            if (!player.equals(by)) player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.2f);
        });
    }
}
