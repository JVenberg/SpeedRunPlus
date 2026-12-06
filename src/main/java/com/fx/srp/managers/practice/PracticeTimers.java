package com.fx.srp.managers.practice;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Personal practice timers: armed by a teleport, started by the first step, stopped by the goal. */
public class PracticeTimers {

    private static final long MAX_RUN_MS = 30L * 60 * 1000;
    private static final double BASTION_RANGE = 128;

    private static final Set<Material> BASTION_BLOCKS = EnumSet.of(
            Material.POLISHED_BLACKSTONE_BRICKS, Material.CRACKED_POLISHED_BLACKSTONE_BRICKS,
            Material.POLISHED_BLACKSTONE, Material.CHISELED_POLISHED_BLACKSTONE, Material.GILDED_BLACKSTONE,
            Material.POLISHED_BLACKSTONE_BRICK_SLAB, Material.POLISHED_BLACKSTONE_BRICK_STAIRS,
            Material.POLISHED_BLACKSTONE_SLAB, Material.POLISHED_BLACKSTONE_STAIRS);

    private static final class Timer {
        private final PracticeGoal goal;
        private final String key;
        private final String label;
        private final Location armedAt;
        private final Location target;
        private long startedAt;

        private Timer(PracticeGoal goal, String key, String label, Location armedAt, Location target) {
            this.goal = goal;
            this.key = key;
            this.label = label;
            this.armedAt = armedAt;
            this.target = target;
        }
    }

    private final Plugin plugin;
    private final File recordsFile;
    private final YamlConfiguration records;
    private final Map<UUID, Timer> timers = new HashMap<>();
    private BukkitTask ticker;

    public PracticeTimers(Plugin plugin) {
        this.plugin = plugin;
        this.recordsFile = new File(plugin.getDataFolder(), "practice-pbs.yml");
        this.records = YamlConfiguration.loadConfiguration(recordsFile);
    }

    /**
     * Arms a timer that starts when the player first moves away from where they stand now.
     *
     * @param key    the personal best this attempt counts towards
     * @param label  what the action bar calls the attempt
     * @param target where the goal is, for goals that need a place
     */
    public void arm(Player player, PracticeGoal goal, String key, String label, Location target) {
        timers.put(player.getUniqueId(), new Timer(goal, key, label, player.getLocation(), target));
        player.sendMessage(ChatColor.GRAY + "Timer: " + goal.getDescription() + ". It starts when you move.");
        if (ticker == null) ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 2L, 2L);
    }

    /** Drops the player's timer, telling them why if {@code reason} is given. */
    public void cancel(Player player, String reason) {
        Timer timer = timers.remove(player.getUniqueId());
        if (timer == null) return;
        if (reason != null && timer.startedAt > 0) player.sendMessage(ChatColor.GRAY + "Timer stopped: " + reason + ".");
        player.sendActionBar("");
    }

    public void forget(UUID uuid) {
        timers.remove(uuid);
    }

    public Optional<PracticeGoal> runningGoal(Player player) {
        Timer timer = timers.get(player.getUniqueId());
        return timer != null && timer.startedAt > 0 ? Optional.of(timer.goal) : Optional.empty();
    }

    public boolean isEmpty() {
        return timers.isEmpty();
    }

    /** What the client menu shows of the player's timer, if one is armed. */
    public Optional<Status> status(UUID uuid) {
        Timer timer = timers.get(uuid);
        if (timer == null) return Optional.empty();
        long elapsed = timer.startedAt > 0 ? System.currentTimeMillis() - timer.startedAt : -1;
        return Optional.of(new Status(timer.goal, timer.label, elapsed));
    }

    /** A read-only view of one timer. */
    @Getter
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Status {
        private final PracticeGoal goal;
        private final String label;
        /** Milliseconds since the first step, or -1 while the timer waits for it. */
        private final long elapsed;
    }

    /** Starts an armed timer on the first step, and checks goals reached by walking. */
    public void onMove(Player player, Location to) {
        Timer timer = timers.get(player.getUniqueId());
        if (timer == null) return;
        if (timer.startedAt == 0) {
            Location from = timer.armedAt;
            if (from.getWorld() != to.getWorld()) return;
            double dx = to.getX() - from.getX();
            double dz = to.getZ() - from.getZ();
            if (dx * dx + dz * dz > 0.01 || Math.abs(to.getY() - from.getY()) > 0.6) timer.startedAt = System.currentTimeMillis();
            return;
        }
        if (timer.goal == PracticeGoal.BASTION && timer.target != null && to.getWorld() == timer.target.getWorld()
                && horizontalDistance(to, timer.target) <= BASTION_RANGE) {
            Material below = to.clone().subtract(0, 0.2, 0).getBlock().getType();
            Material feet = to.getBlock().getType();
            if (BASTION_BLOCKS.contains(below) || BASTION_BLOCKS.contains(feet)) complete(player);
        }
    }

    /** Finishes the player's timer if it is running towards {@code goal}. */
    public void reach(Player player, PracticeGoal goal) {
        if (runningGoal(player).filter(goal::equals).isPresent()) complete(player);
    }

    private void complete(Player player) {
        Timer timer = timers.remove(player.getUniqueId());
        if (timer == null) return;
        long time = System.currentTimeMillis() - timer.startedAt;
        String path = player.getUniqueId() + "." + timer.key;
        long best = records.getLong(path, 0L);
        boolean record = best == 0 || time < best;
        if (record) {
            records.set(path, time);
            saveRecords();
        }
        String pb = record
                ? ChatColor.GOLD + "New PB!" + (best > 0 ? ChatColor.GRAY + " (was " + format(best) + ")" : "")
                : ChatColor.GRAY + "PB " + format(best);
        player.sendTitle(ChatColor.GREEN + format(time), pb, 5, 50, 15);
        player.sendMessage(ChatColor.GREEN + timer.label + ": " + ChatColor.WHITE + format(time) + "  " + pb);
        player.playSound(player.getLocation(), record ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        player.sendActionBar("");
    }

    /** Lists the player's practice personal bests. */
    public void sendRecords(Player player) {
        ConfigurationSection section = records.getConfigurationSection(player.getUniqueId().toString());
        if (section == null || section.getKeys(false).isEmpty()) {
            player.sendMessage(ChatColor.GRAY + "No practice PBs yet. A /srp practice tp starts a timer.");
            return;
        }
        player.sendMessage(ChatColor.GREEN + "Practice PBs:");
        section.getKeys(false).stream().sorted().forEach(key ->
                player.sendMessage(ChatColor.YELLOW + "  " + key.replace('-', ' ') + ChatColor.WHITE + " " + format(section.getLong(key))));
    }

    private void tick() {
        if (timers.isEmpty()) {
            ticker.cancel();
            ticker = null;
            return;
        }
        long now = System.currentTimeMillis();
        timers.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            Timer timer = entry.getValue();
            if (player == null) return true;
            if (timer.startedAt == 0) {
                player.sendActionBar(ChatColor.GRAY + timer.label + ": move to start");
                return false;
            }
            long elapsed = now - timer.startedAt;
            if (elapsed > MAX_RUN_MS) {
                player.sendActionBar("");
                player.sendMessage(ChatColor.GRAY + "Timer stopped after 30 minutes.");
                return true;
            }
            player.sendActionBar(ChatColor.YELLOW + timer.label + " " + ChatColor.WHITE + format(elapsed));
            return false;
        });
    }

    private static double horizontalDistance(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    static String format(long millis) {
        long minutes = millis / 60000;
        long seconds = (millis / 1000) % 60;
        return String.format("%d:%02d.%03d", minutes, seconds, millis % 1000);
    }

    private void saveRecords() {
        try {
            records.save(recordsFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "[SRP] Could not save practice-pbs.yml", e);
        }
    }
}
