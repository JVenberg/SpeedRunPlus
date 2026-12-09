package com.fx.srp.managers.util;

import com.fx.srp.core.Phase;
import com.fx.srp.util.Chat;
import com.fx.srp.util.YamlStore;
import com.fx.srp.SpeedRunPlus;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.run.Run;
import com.fx.srp.model.splits.Split;
import com.fx.srp.model.splits.SplitTracker;
import lombok.Value;
import org.bukkit.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.advancement.Advancement;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Tracks splits for runs and stores each group's PB and best segments in {@code splits.yml}.
 *
 * <p>A group is the set of players who started a run together. The first player to reach a
 * milestone splits for the whole group.</p>
 */
public class SplitManager {

    private static final String GROUPS = "groups";
    private static final ChatColor GOLD = ChatColor.GOLD;
    private static final ChatColor GRAY = ChatColor.GRAY;
    private static final ChatColor WHITE = ChatColor.WHITE;
    private static final ChatColor YELLOW = ChatColor.YELLOW;

    private final YamlStore store;
    private final YamlConfiguration data;

    // Only touched on the main thread
    private final Map<Run, SplitTracker> trackers = new IdentityHashMap<>();
    private final Set<UUID> muted = new HashSet<>();

    public SplitManager(SpeedRunPlus plugin) {
        this.store = new YamlStore(plugin.getDataFolder(), "splits.yml");
        this.data = store.read();
    }

    /* ==========================================================
     *                       RUN LIFECYCLE
     * ========================================================== */

    /** Starts tracking a run that just began; counts an attempt for its group. */
    public void startTracking(Run run) {
        List<Player> players = playersOf(run);
        String key = groupKey(players.stream().map(Player::getUniqueId).collect(Collectors.toList()));
        String path = path(key);

        data.set(path + ".players", players.stream().map(Player::getName).collect(Collectors.toList()));
        data.set(path + ".attempts", data.getInt(path + ".attempts") + 1);
        save();

        trackers.put(run, new SplitTracker(key, readTimes(path + ".pb"), readTimes(path + ".best")));
    }

    public Optional<SplitTracker> trackerOf(Run run) {
        return Optional.ofNullable(trackers.get(run));
    }

    /**
     * Resumes tracking a run restored from disk, without counting a new attempt.
     *
     * @param run     the restored run
     * @param key     the group key the run was tracked under
     * @param fill    puts back the splits already reached
     */
    public void restoreTracking(Run run, String key, Consumer<SplitTracker> fill) {
        String path = path(key);
        SplitTracker tracker = new SplitTracker(key, readTimes(path + ".pb"), readTimes(path + ".best"));
        fill.accept(tracker);
        trackers.put(run, tracker);
    }

    public void stopTracking(Run run) {
        trackers.remove(run);
    }

    /** Runs {@code action} without letting the player's advancements count as splits. */
    public void withoutSplits(Player player, Runnable action) {
        muted.add(player.getUniqueId());
        try {
            action.run();
        } finally {
            muted.remove(player.getUniqueId());
        }
    }

    public void handleAdvancement(Run run, Player player, Advancement advancement) {
        if (run.getPhase() != Phase.RUNNING || muted.contains(player.getUniqueId())) return;
        SplitTracker tracker = trackers.get(run);
        if (tracker == null) return;

        NamespacedKey key = advancement.getKey();
        if (!NamespacedKey.MINECRAFT.equals(key.getNamespace())) return;
        Split.fromAdvancement(key.getKey())
                .filter(split -> !tracker.isReached(split))
                .ifPresent(split -> split(run, tracker, split, player));
    }

    /** Records the final split and saves a new PB when the time beats the old one. */
    public void finish(Run run, Player finisher) {
        SplitTracker tracker = trackers.get(run);
        if (tracker == null || tracker.isReached(Split.FINISH)) return;

        split(run, tracker, Split.FINISH, finisher);

        String path = path(tracker.getGroupKey());
        data.set(path + ".completions", data.getInt(path + ".completions") + 1);

        long time = tracker.getTime(Split.FINISH);
        Long oldPb = tracker.getPb().get(Split.FINISH);
        List<Player> players = playersOf(run);
        if (oldPb == null || time < oldPb) {
            writeTimes(path + ".pb", tracker.getTimes());
            String message = GOLD + "" + ChatColor.BOLD + "New personal best! " + WHITE + format(time)
                    + (oldPb != null ? GRAY + " (was " + format(oldPb) + ")" : "");
            players.forEach(player -> {
                player.sendMessage(message);
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            });
        } else {
            String message = YELLOW + "PB is still " + WHITE + format(oldPb)
                    + ChatColor.RED + " (" + delta(time - oldPb) + ")";
            players.forEach(player -> player.sendMessage(message));
        }
        save();
    }

    private void split(Run run, SplitTracker tracker, Split split, Player player) {
        long time = run.getClock().elapsedMs();
        boolean gold = tracker.record(split, time);
        writeTimes(path(tracker.getGroupKey()) + ".best", tracker.getBestSegments());
        save();

        Long delta = tracker.getDelta(split);
        StringBuilder message = new StringBuilder()
                .append(GOLD).append("[Split] ").append(YELLOW).append(split.getLabel())
                .append(' ').append(WHITE).append(format(time));
        if (delta != null) message.append(' ').append(deltaColor(gold, delta)).append(delta(delta));
        if (gold) message.append(GOLD).append(" ★ best segment");
        message.append(GRAY).append(" (").append(player.getName()).append(')');

        String text = message.toString();
        playersOf(run).forEach(p -> {
            p.sendMessage(text);
            if (split == Split.FINISH) return;
            if (gold) p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            else p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.6f);
        });
    }

    /* ==========================================================
     *                       DISPLAY
     * ========================================================== */

    /**
     * Sidebar lines: reached splits in the order they happened, then the rest with PB times.
     * Compact keeps only the last reached split and the next one.
     */
    public List<String> sidebarLines(Run run, boolean compact) {
        SplitTracker tracker = trackers.get(run);
        if (tracker == null) return List.of();

        List<String> reached = new ArrayList<>();
        for (Split split : tracker.getOrder()) {
            Long delta = tracker.getDelta(split);
            boolean gold = tracker.isGold(split);
            String comparison = delta != null ? " " + deltaColor(gold, delta) + delta(delta) : gold ? GOLD + " ★" : "";
            reached.add(YELLOW + split.getLabel() + " " + WHITE + clock(tracker.getTime(split), false) + comparison);
        }
        List<String> upcoming = new ArrayList<>();
        for (Split split : Split.values()) {
            if (tracker.isReached(split)) continue;
            Long pbTime = tracker.getPb().get(split);
            upcoming.add(GRAY + split.getLabel() + " " + (pbTime != null ? clock(pbTime, false) : "-"));
        }

        if (!compact) {
            reached.addAll(upcoming);
            return reached;
        }
        List<String> lines = new ArrayList<>();
        if (!reached.isEmpty()) lines.add(reached.get(reached.size() - 1));
        if (!upcoming.isEmpty()) lines.add(upcoming.get(0));
        return lines;
    }

    /** Group key of a tracked run, so {@code /srp <mode> pb} shows the group that is playing. */
    public Optional<String> groupKeyOf(Run run) {
        return Optional.ofNullable(trackers.get(run)).map(SplitTracker::getGroupKey);
    }

    /** Sends a group's attempts, PB splits and best segments, or the viewer's groups if it has none. */
    public void sendSummary(Player viewer, String key) {
        Optional<GroupRecord> found = key.isEmpty() ? Optional.empty() : record(key);
        if (found.isEmpty()) {
            viewer.sendMessage(YELLOW + "No runs recorded for this group yet.");
            sendGroupsOf(viewer);
            return;
        }

        GroupRecord group = found.get();
        Chat.success(viewer, "===== Splits: " + String.join(", ", group.getPlayers()) + " =====");
        viewer.sendMessage(YELLOW + "Attempts " + WHITE + group.getAttempts()
                + YELLOW + ", completions " + WHITE + group.getCompletions());
        viewer.sendMessage(YELLOW + "PB " + WHITE + group.time(Split.FINISH).map(SplitManager::format).orElse("none yet"));

        for (Split split : Split.values()) {
            viewer.sendMessage(GRAY + " " + split.getLabel() + ": " + WHITE + group.time(split).map(SplitManager::format).orElse("-")
                    + GRAY + "  best segment " + GOLD + group.bestSegment(split).map(SplitManager::format).orElse("-"));
        }
        group.sumOfBest().ifPresent(sum -> viewer.sendMessage(YELLOW + "Sum of best " + GOLD + format(sum)));
    }

    private void sendGroupsOf(Player viewer) {
        List<String> lines = recordsOf(viewer.getUniqueId()).stream()
                .map(group -> GRAY + " " + String.join(", ", group.getPlayers()) + ": " + WHITE + group.getAttempts()
                        + " attempts, PB " + group.time(Split.FINISH).map(SplitManager::format).orElse("-"))
                .collect(Collectors.toList());
        if (lines.isEmpty()) return;
        viewer.sendMessage(YELLOW + "Your groups:");
        lines.forEach(viewer::sendMessage);
    }

    /* ==========================================================
     *                       RECORDS
     * ========================================================== */

    /** What {@code splits.yml} keeps for one group. */
    @Value
    public static final class GroupRecord {
        String key;
        List<String> players;
        int attempts;
        int completions;
        Map<Split, Long> pb;
        Map<Split, Long> best;

        /** When the PB run reached the split. */
        public Optional<Long> time(Split split) {
            return Optional.ofNullable(pb.get(split));
        }

        public Optional<Long> bestSegment(Split split) {
            return Optional.ofNullable(best.get(split));
        }

        /** The best segments added up, once every split has one. */
        public Optional<Long> sumOfBest() {
            if (!best.keySet().containsAll(Arrays.asList(Split.values()))) return Optional.empty();
            return Optional.of(best.values().stream().mapToLong(Long::longValue).sum());
        }
    }

    public Optional<GroupRecord> record(String key) {
        ConfigurationSection group = data.getConfigurationSection(path(key));
        if (group == null) return Optional.empty();
        return Optional.of(new GroupRecord(key, group.getStringList("players"), group.getInt("attempts"),
                group.getInt("completions"), readTimes(path(key) + ".pb"), readTimes(path(key) + ".best")));
    }

    /** Every group the player has run in. */
    public List<GroupRecord> recordsOf(UUID player) {
        ConfigurationSection groups = data.getConfigurationSection(GROUPS);
        if (groups == null) return List.of();
        String uuid = player.toString();
        return groups.getKeys(false).stream().filter(key -> key.contains(uuid))
                .map(this::record).flatMap(Optional::stream).collect(Collectors.toList());
    }

    /* ==========================================================
     *                       HELPERS
     * ========================================================== */

    public static String groupKey(Collection<UUID> uuids) {
        return uuids.stream().map(UUID::toString).sorted().collect(Collectors.joining("_"));
    }

    private static String path(String key) {
        return GROUPS + "." + key;
    }

    private static List<Player> playersOf(Run run) {
        return run.getRunners().stream()
                .filter(Speedrunner::isOnline)
                .map(Speedrunner::getPlayer)
                .collect(Collectors.toList());
    }

    private Map<Split, Long> readTimes(String path) {
        Map<Split, Long> times = new EnumMap<>(Split.class);
        ConfigurationSection section = data.getConfigurationSection(path);
        if (section == null) return times;
        section.getKeys(false).forEach(name -> Split.fromName(name).ifPresent(split -> times.put(split, section.getLong(name))));
        return times;
    }

    private void writeTimes(String path, Map<Split, Long> times) {
        YamlStore.remove(data, path);
        times.forEach((split, time) -> data.set(path + "." + split.name(), time));
    }

    private void save() {
        store.save(data);
    }

    private static ChatColor deltaColor(boolean gold, long delta) {
        if (gold) return GOLD;
        return delta <= 0 ? ChatColor.GREEN : ChatColor.RED;
    }

    /** A run time to the tenth, as splits and PBs show it. */
    public static String format(long ms) {
        return clock(ms, true);
    }

    private static String clock(long ms, boolean tenths) {
        long totalSeconds = ms / 1000;
        long hours = totalSeconds / 3600;
        long minutes = totalSeconds % 3600 / 60;
        long seconds = totalSeconds % 60;
        String base = hours > 0
                ? String.format("%d:%02d:%02d", hours, minutes, seconds)
                : String.format("%d:%02d", minutes, seconds);
        return tenths ? base + "." + ms % 1000 / 100 : base;
    }

    private static String delta(long ms) {
        String sign = ms <= 0 ? "-" : "+";
        long abs = Math.abs(ms);
        return abs < 60_000 ? sign + abs / 1000 + "." + abs % 1000 / 100 : sign + clock(abs, false);
    }
}
