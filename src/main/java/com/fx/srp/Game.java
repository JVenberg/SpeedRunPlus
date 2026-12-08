package com.fx.srp;

import com.fx.srp.config.Settings;
import com.fx.srp.core.Mode;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.managers.util.AfkManager;
import com.fx.srp.managers.util.LeaderboardManager;
import com.fx.srp.managers.util.RunStore;
import com.fx.srp.managers.util.SeedManager;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.TriangulationManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.party.Parties;
import com.fx.srp.run.Resets;
import com.fx.srp.run.Restarts;
import com.fx.srp.run.Run;
import com.fx.srp.run.RunFlow;
import com.fx.srp.run.RunPause;
import com.fx.srp.run.Runs;
import com.fx.srp.run.Shelf;
import com.fx.srp.run.Sidebar;
import com.fx.srp.run.Waypoints;
import com.fx.srp.util.Tasks;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Builds the game's parts once, for the listeners, commands and menus to share. */
public final class Game {

    private static final long SAVE_INTERVAL_TICKS = 20L * 30;

    private final Settings settings;
    private final SeedManager seeds;
    private final SplitManager splits;
    private final AfkManager afk;
    private final LeaderboardManager leaderboard;
    private final TriangulationManager triangulation;
    private final RunStore store;
    private final WorldManager worlds;
    private final Runs runs;
    private final Sidebar sidebar;
    private final RunFlow flow;
    private final Resets resets;
    private final RunPause pause;
    private final Parties parties;
    private final Shelf shelf;
    private final Waypoints waypoints;
    private final PracticeManager practice;
    private final Restarts restarts;

    public Game(SpeedRunPlus plugin) {
        settings = plugin.getSettings();
        seeds = new SeedManager(plugin);
        splits = new SplitManager(plugin);
        afk = new AfkManager(plugin);
        leaderboard = new LeaderboardManager(plugin);
        triangulation = new TriangulationManager(settings);
        store = new RunStore(plugin);
        List<RunStore.SavedRun> saved = store.load();
        worlds = new WorldManager(plugin, seeds, Restarts.worldsOf(saved));
        runs = new Runs(this::save);
        sidebar = new Sidebar(splits);
        flow = new RunFlow(runs, worlds, settings, sidebar);
        resets = new Resets(runs, worlds);
        pause = new RunPause(runs, flow, splits, afk);
        parties = new Parties(runs, flow, pause, settings.maxRequestTimeMs);
        shelf = new Shelf(runs, flow, pause, parties);
        waypoints = new Waypoints(runs);
        practice = new PracticeManager(plugin, parties, runs);
        parties.listen(practice);
        runs.beforeAdd(this::admit);
        restarts = new Restarts(runs, flow, worlds, splits);
        restarts.restore(saved).stream().filter(run -> run.getMode() == Mode.COOP)
                .forEach(run -> parties.restore(run.getLeader().getUuid(), uuids(run)));
        practice.start();
        runs.save();
        Tasks.every(runs::save, SAVE_INTERVAL_TICKS, SAVE_INTERVAL_TICKS);
    }

    /** Remembers practice players and saved runs for after the restart, and ends the other runs. */
    public void shutdown() {
        practice.shutdown();
        restarts.shutdown();
    }

    // Runners leave their practice worlds before the run takes them, and idle runners are watched
    private void admit(Run run) {
        practice.releaseForRun(uuids(run));
        pause.watchIdle();
    }

    private void save(List<Run> held) {
        store.save(held, splits);
        if (!runs.hasActive()) afk.stopAfkChecker();
    }

    private static List<UUID> uuids(Run run) {
        return run.getRunners().stream().map(Speedrunner::getUuid).collect(Collectors.toList());
    }

    public Settings settings() {
        return settings;
    }

    public SeedManager seeds() {
        return seeds;
    }

    public SplitManager splits() {
        return splits;
    }

    public AfkManager afk() {
        return afk;
    }

    public LeaderboardManager leaderboard() {
        return leaderboard;
    }

    public TriangulationManager triangulation() {
        return triangulation;
    }

    public WorldManager worlds() {
        return worlds;
    }

    public Runs runs() {
        return runs;
    }

    public Sidebar sidebar() {
        return sidebar;
    }

    public RunFlow flow() {
        return flow;
    }

    public Resets resets() {
        return resets;
    }

    public RunPause pause() {
        return pause;
    }

    public Parties parties() {
        return parties;
    }

    public Shelf shelf() {
        return shelf;
    }

    public Waypoints waypoints() {
        return waypoints;
    }

    public PracticeManager practice() {
        return practice;
    }
}
