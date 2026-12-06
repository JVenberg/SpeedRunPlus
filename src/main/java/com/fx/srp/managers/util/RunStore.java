package com.fx.srp.managers.util;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.commands.GameMode;
import com.fx.srp.model.player.RunSnapshot;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.run.Speedrun;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.model.splits.Split;
import com.fx.srp.model.splits.SplitTracker;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Keeps in-progress and stopped runs on disk, so they survive a server restart and wait, paused, for their players.
 */
public class RunStore {

    private static final long MAX_AGE_MS = TimeUnit.DAYS.toMillis(7);
    private static final String RUNS = "runs";

    private final Logger logger = Bukkit.getLogger();
    private final File file;

    public RunStore(SpeedRunPlus plugin) {
        this.file = new File(plugin.getDataFolder(), "saved-runs.yml");
    }

    /** A run as it was saved. */
    @Getter
    public static class SavedRun {
        private GameMode mode;
        private final Map<UUID, String> members = new LinkedHashMap<>();
        private long elapsed;
        private Long seed;
        private SeedCategory.SeedType seedType;
        private final List<String> worlds = new ArrayList<>();
        private String splitGroup;
        private final List<Map<?, ?>> splits = new ArrayList<>();
        private final List<Map<?, ?>> waypoints = new ArrayList<>();
        private boolean stopped;
        private final Map<UUID, RunSnapshot> snapshots = new LinkedHashMap<>();

        /** Puts the saved splits back into a tracker. */
        public void fillSplits(SplitTracker tracker) {
            for (Map<?, ?> entry : splits) {
                Split.fromName(String.valueOf(entry.get("split"))).ifPresent(split -> tracker.restore(
                        split, number(entry.get("time")), number(entry.get("segment")), Boolean.TRUE.equals(entry.get("gold"))));
            }
        }

        /** The saved waypoints whose worlds are loaded. */
        public Map<String, Location> waypointLocations() {
            Map<String, Location> locations = new LinkedHashMap<>();
            for (Map<?, ?> entry : waypoints) {
                World world = Bukkit.getWorld(String.valueOf(entry.get("world")));
                if (world == null) continue;
                locations.put(String.valueOf(entry.get("name")), new Location(world,
                        decimal(entry.get("x")), decimal(entry.get("y")), decimal(entry.get("z"))));
            }
            return locations;
        }

        private static long number(Object value) {
            return value instanceof Number ? ((Number) value).longValue() : 0L;
        }

        private static double decimal(Object value) {
            return value instanceof Number ? ((Number) value).doubleValue() : 0d;
        }
    }

    /**
     * Writes the given runs, replacing what was saved before; with no runs the file is removed.
     *
     * @param runs         the runs to keep
     * @param splitManager where the runs' splits are tracked
     */
    public void save(Collection<Speedrun> runs, SplitManager splitManager) {
        if (runs.isEmpty()) {
            try {
                Files.deleteIfExists(file.toPath());
            } catch (IOException e) {
                logger.warning("[SRP] Failed to delete " + file.getName() + ": " + e.getMessage());
            }
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("saved-at", System.currentTimeMillis());
        int index = 0;
        for (Speedrun run : runs) {
            WorldManager.WorldSet worlds = run.getSpeedrunners().get(0).getWorldSet();
            if (worlds == null) continue;
            String path = RUNS + "." + index++;
            yaml.set(path + ".mode", run.getGameMode().name());
            yaml.set(path + ".elapsed", run.getStopWatch().getTime());
            if (run.getSeed() != null) yaml.set(path + ".seed", run.getSeed());
            if (run.getSeedType() != null) yaml.set(path + ".seed-type", run.getSeedType().name());
            yaml.set(path + ".worlds", List.of(worlds.getOverworld().getName(), worlds.getNether().getName(),
                    worlds.getEnd().getName()));
            if (run.isStopped()) yaml.set(path + ".stopped", true);
            for (Speedrunner runner : run.getSpeedrunners()) {
                yaml.set(path + ".members." + runner.getUuid(), runner.getName());
                if (runner.getSnapshot() != null) {
                    runner.getSnapshot().write(yaml.createSection(path + ".snapshots." + runner.getUuid()));
                }
            }

            splitManager.trackerOf(run).ifPresent(tracker -> {
                yaml.set(path + ".split-group", tracker.getGroupKey());
                List<Map<String, Object>> splits = new ArrayList<>();
                for (Split split : tracker.getOrder()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("split", split.name());
                    entry.put("time", tracker.getTime(split));
                    entry.put("segment", tracker.getSegment(split));
                    entry.put("gold", tracker.isGold(split));
                    splits.add(entry);
                }
                yaml.set(path + ".splits", splits);
            });

            List<Map<String, Object>> waypoints = new ArrayList<>();
            run.getWaypoints().forEach((name, location) -> {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("name", name);
                entry.put("world", location.getWorld().getName());
                entry.put("x", location.getX());
                entry.put("y", location.getY());
                entry.put("z", location.getZ());
                waypoints.add(entry);
            });
            yaml.set(path + ".waypoints", waypoints);
        }

        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try {
            Files.createDirectories(file.getParentFile().toPath());
            yaml.save(tmp);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            logger.warning("[SRP] Failed to save runs: " + e.getMessage());
        }
    }

    /**
     * Reads the saved runs. Runs untouched for over a week are dropped, so their worlds get cleaned up.
     *
     * @return the saved runs, possibly empty
     */
    public List<SavedRun> load() {
        List<SavedRun> runs = new ArrayList<>();
        if (!file.exists()) return runs;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (System.currentTimeMillis() - yaml.getLong("saved-at") > MAX_AGE_MS) {
            logger.info("[SRP] Saved runs are over a week old, discarding them");
            return runs;
        }
        ConfigurationSection section = yaml.getConfigurationSection(RUNS);
        if (section == null) return runs;

        for (String key : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(key);
            if (entry == null) continue;
            try {
                SavedRun run = new SavedRun();
                run.mode = GameMode.valueOf(entry.getString("mode"));
                run.elapsed = entry.getLong("elapsed");
                run.seed = entry.contains("seed") ? entry.getLong("seed") : null;
                run.seedType = entry.contains("seed-type") ? parseSeedType(entry.getString("seed-type")) : null;
                run.worlds.addAll(entry.getStringList("worlds"));
                ConfigurationSection members = entry.getConfigurationSection("members");
                if (members != null) {
                    members.getKeys(false).forEach(uuid -> run.members.put(UUID.fromString(uuid), members.getString(uuid)));
                }
                run.splitGroup = entry.getString("split-group");
                run.splits.addAll(entry.getMapList("splits"));
                run.waypoints.addAll(entry.getMapList("waypoints"));
                run.stopped = entry.getBoolean("stopped");
                ConfigurationSection snapshots = entry.getConfigurationSection("snapshots");
                if (snapshots != null) {
                    for (String uuid : snapshots.getKeys(false)) {
                        ConfigurationSection snapshot = snapshots.getConfigurationSection(uuid);
                        if (snapshot != null) run.snapshots.put(UUID.fromString(uuid), RunSnapshot.read(snapshot));
                    }
                }
                if (run.worlds.size() == 3 && !run.members.isEmpty()) runs.add(run);
            } catch (IllegalArgumentException | NullPointerException e) {
                logger.warning("[SRP] Skipping unreadable saved run " + key + ": " + e.getMessage());
            }
        }
        return runs;
    }

    private static SeedCategory.SeedType parseSeedType(String name) {
        return "RANDOM".equals(name) ? SeedCategory.SeedType.UNFILTERED : SeedCategory.SeedType.valueOf(name);
    }
}
