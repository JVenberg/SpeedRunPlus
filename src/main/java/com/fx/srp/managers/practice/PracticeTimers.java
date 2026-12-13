package com.fx.srp.managers.practice;

import com.fx.srp.util.Chat;
import com.fx.srp.util.YamlStore;
import com.fx.srp.util.Tasks;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Personal practice timers: armed by a teleport, started by the first step, stopped by the goal. */
public class PracticeTimers {

    private static final long MAX_RUN_MS = 30L * 60 * 1000;
    private static final double STRUCTURE_RANGE = 128;
    // Stronghold tops sit at least ten blocks under sea level
    static final int STRONGHOLD_TOP = 60;
    // The portal room's inside, measured from its middle
    private static final double ROOM_HALF_LENGTH = 7;
    private static final double ROOM_HALF_WIDTH = 4.5;
    private static final double ROOM_HALF_HEIGHT = 3;
    private static final int RECORDS_FORMAT = 2;
    static final Set<Material> STRONGHOLD_BLOCKS = EnumSet.of(
            Material.STONE_BRICKS, Material.MOSSY_STONE_BRICKS, Material.CRACKED_STONE_BRICKS, Material.CHISELED_STONE_BRICKS,
            Material.INFESTED_STONE_BRICKS, Material.INFESTED_MOSSY_STONE_BRICKS, Material.INFESTED_CRACKED_STONE_BRICKS,
            Material.INFESTED_CHISELED_STONE_BRICKS, Material.STONE_BRICK_STAIRS, Material.STONE_BRICK_SLAB,
            Material.MOSSY_STONE_BRICK_STAIRS, Material.MOSSY_STONE_BRICK_SLAB, Material.END_PORTAL_FRAME);

    /** Players sent on one attempt; team time runs from first step to first finish. */
    public static final class Team {
        private final Set<UUID> members = new LinkedHashSet<>();
        private long startedAt;
        private boolean finished;
    }

    private static final class Timer {
        private final PracticeGoal goal;
        private final String key;
        private final String label;
        private final Location armedAt;
        private final Location target;
        /** How many of the goal item the player already carried, which don't count. */
        private final int baseline;
        private Team team;
        private long startedAt;
        /** Milliseconds from start to the split, or -1 before it. */
        private long split = -1;

        private Timer(PracticeGoal goal, String key, String label, Location armedAt, Location target, int baseline,
                Team team) {
            this.goal = goal;
            this.key = key;
            this.label = label;
            this.armedAt = armedAt;
            this.target = target;
            this.baseline = baseline;
            this.team = team;
        }
    }

    private final Plugin plugin;
    private final YamlStore recordsFile;
    private final YamlConfiguration records = new YamlConfiguration();
    /** Off when practice-pbs.yml couldn't be read, so saving never overwrites it. */
    private boolean recordsWritable = true;
    private final Map<UUID, Timer> timers = new HashMap<>();
    private final List<Runnable> recordListeners = new ArrayList<>();
    private BukkitTask ticker;

    public PracticeTimers(Plugin plugin) {
        this.plugin = plugin;
        this.recordsFile = new YamlStore(plugin.getDataFolder(), "practice-pbs.yml");
        if (loadRecords()) migrateRecords();
    }

    private boolean loadRecords() {
        if (!recordsFile.exists()) return true;
        try {
            records.load(recordsFile.file());
            return true;
        } catch (IOException | InvalidConfigurationException e) {
            recordsWritable = false;
            plugin.getLogger().log(Level.SEVERE, "Could not read " + recordsFile.file()
                    + ". Practice PBs are kept in memory only until it is fixed, and the file is left as it is.", e);
            return false;
        }
    }

    // Format 1 bastion and fortress times count a different goal, so they are dropped
    private void migrateRecords() {
        if (records.getInt("format", 1) >= RECORDS_FORMAT) return;
        for (String uuid : records.getKeys(false)) {
            ConfigurationSection section = records.getConfigurationSection(uuid);
            if (section == null) continue;
            for (String key : section.getKeys(false)) {
                if (key.startsWith("bastion") || key.equals("fortress")) YamlStore.remove(section, key);
            }
        }
        records.set("format", RECORDS_FORMAT);
        if (recordsFile.exists()) saveRecords();
    }

    /**
     * Arms a timer that starts when the player first moves away from where they stand now.
     *
     * @param key    the personal best this attempt counts towards
     * @param label  what the action bar calls the attempt
     * @param target where the goal is, for goals that need a place
     * @param team   the group sent together, or {@code null} for a solo attempt
     */
    public void arm(Player player, PracticeGoal goal, String key, String label, Location target, Team team) {
        cancel(player, null);
        if (team != null) team.members.add(player.getUniqueId());
        int baseline = goal.getItem() == null ? 0 : held(player, goal.getItem());
        timers.put(player.getUniqueId(), new Timer(goal, key, label, player.getLocation(), target, baseline, team));
        Chat.hint(player, "Timer: " + goal.summary() + ". It starts when you move.");
        if (ticker == null) ticker = Tasks.every(this::tick, 2L, 2L);
    }

    /** Arms a solo attempt. */
    public void arm(Player player, PracticeGoal goal, String key, String label, Location target) {
        arm(player, goal, key, label, target, null);
    }

    /** Drops the player's timer quietly. */
    public void cancel(Player player) {
        cancel(player, null);
    }

    /** Drops the player's timer, telling them why if {@code reason} is given. */
    public void cancel(Player player, String reason) {
        Timer timer = timers.remove(player.getUniqueId());
        if (timer == null) return;
        leaveTeam(player.getUniqueId(), timer);
        if (reason != null && timer.startedAt > 0) Chat.hint(player, "Timer stopped: " + reason + ".");
        player.sendActionBar("");
    }

    public void forget(UUID uuid) {
        Timer timer = timers.remove(uuid);
        if (timer != null) leaveTeam(uuid, timer);
    }

    // Finishers stay on the team so they hear later finishes; anyone who drops out leaves it
    private static void leaveTeam(UUID uuid, Timer timer) {
        if (timer.team != null) timer.team.members.remove(uuid);
    }

    public Optional<PracticeGoal> runningGoal(Player player) {
        Timer timer = timers.get(player.getUniqueId());
        return timer != null && timer.startedAt > 0 ? Optional.of(timer.goal) : Optional.empty();
    }

    /** The team of the player's timer, created for a solo one, so others can join. */
    public Optional<Team> joinable(Player player) {
        Timer timer = timers.get(player.getUniqueId());
        if (timer == null) return Optional.empty();
        if (timer.team == null) {
            timer.team = new Team();
            timer.team.members.add(player.getUniqueId());
            timer.team.startedAt = timer.startedAt;
        }
        return Optional.of(timer.team);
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

    /** Starts an armed timer on the first step, and checks splits reached by walking. */
    public void onMove(Player player, Location to) {
        Timer timer = timers.get(player.getUniqueId());
        if (timer == null) return;
        if (timer.startedAt == 0) {
            Location from = timer.armedAt;
            if (from.getWorld() != to.getWorld()) return;
            double dx = to.getX() - from.getX();
            double dz = to.getZ() - from.getZ();
            // Sinking after a landing in water isn't the player moving
            boolean movedVertically = !to.getBlock().isLiquid() && Math.abs(to.getY() - from.getY()) > 0.6;
            if (dx * dx + dz * dz > 0.01 || movedVertically) start(timer);
            return;
        }
        if (timer.split >= 0 || timer.target == null || to.getWorld() != timer.target.getWorld()
                || horizontalDistance(to, timer.target) > STRUCTURE_RANGE) return;
        Material below = to.clone().subtract(0, 0.2, 0).getBlock().getType();
        Material feet = to.getBlock().getType();
        if (timer.goal == PracticeGoal.BASTION && (BastionType.isBastionBlock(below) || BastionType.isBastionBlock(feet))) {
            split(player, timer);
        } else if (timer.goal == PracticeGoal.HUNT && to.getWorld().getEnvironment() == World.Environment.NORMAL
                && to.getBlockY() <= STRONGHOLD_TOP && (STRONGHOLD_BLOCKS.contains(below) || STRONGHOLD_BLOCKS.contains(feet))) {
            split(player, timer);
        } else if (timer.goal == PracticeGoal.ROOM && inPortalRoom(to, timer.target)) {
            complete(player);
        }
    }

    // The room target sits in its middle, looking towards its door
    private static boolean inPortalRoom(Location at, Location room) {
        Vector door = room.getDirection();
        double dx = at.getX() - room.getX();
        double dz = at.getZ() - room.getZ();
        double along = dx * door.getX() + dz * door.getZ();
        double across = dx * door.getZ() - dz * door.getX();
        return Math.abs(along) <= ROOM_HALF_LENGTH && Math.abs(across) <= ROOM_HALF_WIDTH
                && Math.abs(at.getY() - room.getY()) <= ROOM_HALF_HEIGHT;
    }

    private static void start(Timer timer) {
        timer.startedAt = System.currentTimeMillis();
        if (timer.team != null && timer.team.startedAt == 0) timer.team.startedAt = timer.startedAt;
    }

    /** Finishes the player's timer if it is running towards {@code goal}. */
    public void reach(Player player, PracticeGoal goal) {
        if (runningGoal(player).filter(goal::equals).isPresent()) complete(player);
    }

    /** Finishes the player's timer if it is running towards {@code goal} and its target is {@code block}. */
    public void reachAt(Player player, PracticeGoal goal, Block block) {
        Timer timer = timers.get(player.getUniqueId());
        if (timer != null && timer.target != null && block.equals(timer.target.getBlock())) reach(player, goal);
    }

    /** Finishes timers whose goal is getting to the End. */
    public void enteredEnd(Player player) {
        Optional<PracticeGoal> goal = runningGoal(player);
        if (goal.filter(g -> g == PracticeGoal.END || g == PracticeGoal.HUNT).isPresent()) complete(player);
    }

    /** Re-counts held items next tick, after a pickup has landed in the inventory. */
    public void checkItemsSoon(Player player) {
        Timer timer = timers.get(player.getUniqueId());
        if (timer == null || timer.goal.getItem() == null) return;
        Tasks.run(() -> checkItems(player));
    }

    private void checkItems(Player player) {
        Timer timer = timers.get(player.getUniqueId());
        if (timer == null || timer.startedAt == 0 || timer.goal.getItem() == null || !player.isOnline()) return;
        int gained = held(player, timer.goal.getItem()) - timer.baseline;
        if (timer.goal == PracticeGoal.BLAZE_ROD && gained > 0 && timer.split < 0) split(player, timer);
        if (gained >= timer.goal.getAmount()) complete(player);
    }

    /** How many of an item the player carries in the main inventory and offhand. */
    static int held(Player player, Material item) {
        PlayerInventory inventory = player.getInventory();
        int count = 0;
        for (ItemStack stack : inventory.getStorageContents()) {
            if (stack != null && stack.getType() == item) count += stack.getAmount();
        }
        ItemStack offhand = inventory.getItemInOffHand();
        if (offhand.getType() == item) count += offhand.getAmount();
        return count;
    }

    private void split(Player player, Timer timer) {
        timer.split = System.currentTimeMillis() - timer.startedAt;
        Chat.hint(player, "Split, " + timer.goal.getSplit() + ": " + ChatColor.WHITE + format(timer.split));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.5f);
    }

    private void complete(Player player) {
        Timer timer = timers.remove(player.getUniqueId());
        if (timer == null) return;
        long now = System.currentTimeMillis();
        long time = now - timer.startedAt;
        String path = player.getUniqueId() + "." + timer.key;
        long best = records.getLong(path, 0L);
        boolean record = best == 0 || time < best;
        if (record) {
            records.set(path, time);
            saveRecords();
            recordListeners.forEach(Runnable::run);
        }
        String pb = record
                ? ChatColor.GOLD + "New PB!" + (best > 0 ? ChatColor.GRAY + " (was " + format(best) + ")" : "")
                : ChatColor.GRAY + "PB " + format(best);
        String split = timer.split >= 0 ? ChatColor.GRAY + "  split " + format(timer.split) : "";
        String teamTime = teamTime(timer, now);
        player.sendTitle(ChatColor.GREEN + format(time), pb, 5, 50, 15);
        Chat.success(player, timer.label + ": " + ChatColor.WHITE + format(time) + "  " + pb + split + teamTime);
        player.playSound(player.getLocation(), record ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        player.sendActionBar("");
        if (timer.team == null) return;
        String news = ChatColor.AQUA + player.getName() + ChatColor.GRAY + " finished " + timer.label + ": "
                + ChatColor.WHITE + format(time) + (record ? ChatColor.GOLD + " (PB)" : "") + teamTime;
        for (UUID member : timer.team.members) {
            Player other = Bukkit.getPlayer(member);
            if (other != null && other != player) other.sendMessage(news);
        }
    }

    // Only the first finish of a group sets the team time
    private static String teamTime(Timer timer, long now) {
        Team team = timer.team;
        if (team == null || team.members.size() < 2 || team.finished || team.startedAt == 0) return "";
        team.finished = true;
        return ChatColor.GRAY + "  team time " + ChatColor.WHITE + format(now - team.startedAt);
    }

    /** Runs {@code listener} each time a new personal best is saved. */
    public void onRecord(Runnable listener) {
        recordListeners.add(listener);
    }

    /** Every player's best time in milliseconds, by player and then by drill key. */
    public Map<UUID, Map<String, Long>> allRecords() {
        Map<UUID, Map<String, Long>> all = new HashMap<>();
        for (String uuid : records.getKeys(false)) {
            ConfigurationSection section = records.getConfigurationSection(uuid);
            if (section == null) continue;
            Map<String, Long> times = new HashMap<>();
            section.getKeys(false).forEach(key -> times.put(key, section.getLong(key)));
            all.put(UUID.fromString(uuid), times);
        }
        return all;
    }

    /** The player's personal bests in milliseconds, by drill in the hall's order. */
    public Map<Drill, Long> bestsOf(UUID player) {
        ConfigurationSection section = records.getConfigurationSection(player.toString());
        Map<Drill, Long> bests = new LinkedHashMap<>();
        if (section == null) return bests;
        Drill.all().stream().filter(drill -> section.contains(drill.key()))
                .forEach(drill -> bests.put(drill, section.getLong(drill.key())));
        section.getKeys(false).forEach(key -> Drill.byKey(key)
                .ifPresent(drill -> bests.putIfAbsent(drill, section.getLong(key))));
        return bests;
    }

    /** Lists the player's practice personal bests. */
    public void sendRecords(Player player) {
        Map<Drill, Long> bests = bestsOf(player.getUniqueId());
        if (bests.isEmpty()) {
            Chat.hint(player, "No practice PBs yet. A /srp practice tp starts a timer.");
            return;
        }
        Chat.success(player, "Practice PBs:");
        bests.forEach((drill, time) -> Chat.info(player, "  " + drill.label() + ChatColor.WHITE + " " + format(time)));
    }

    private void tick() {
        if (timers.isEmpty()) {
            ticker.cancel();
            ticker = null;
            return;
        }
        long now = System.currentTimeMillis();
        List<Player> counting = new ArrayList<>();
        timers.entrySet().removeIf(entry -> {
            Player player = Bukkit.getPlayer(entry.getKey());
            Timer timer = entry.getValue();
            if (player == null) {
                leaveTeam(entry.getKey(), timer);
                return true;
            }
            if (timer.startedAt == 0) {
                player.sendActionBar(ChatColor.GRAY + timer.label + ": move to start");
                return false;
            }
            long elapsed = now - timer.startedAt;
            if (elapsed > MAX_RUN_MS) {
                player.sendActionBar("");
                Chat.hint(player, "Timer stopped after 30 minutes.");
                leaveTeam(entry.getKey(), timer);
                return true;
            }
            String split = timer.split >= 0 ? ChatColor.GRAY + "  " + timer.goal.getSplit() + " " + format(timer.split) : "";
            player.sendActionBar(ChatColor.YELLOW + timer.label + " " + ChatColor.WHITE + format(elapsed) + split);
            if (timer.goal.getItem() != null) counting.add(player);
            return false;
        });
        counting.forEach(this::checkItems);
    }

    private static double horizontalDistance(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    public static String format(long millis) {
        long minutes = millis / 60000;
        long seconds = (millis / 1000) % 60;
        return String.format("%d:%02d.%03d", minutes, seconds, millis % 1000);
    }

    private void saveRecords() {
        if (!recordsWritable) return;
        recordsFile.save(records);
    }
}
