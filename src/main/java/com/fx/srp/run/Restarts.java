package com.fx.srp.run;

import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.core.RunClock;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.managers.util.RunStore.SavedRun;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Chat;
import com.fx.srp.util.time.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Saves solo and coop runs when the server stops, and brings them back on start. */
public final class Restarts {

    private final Runs runs;
    private final RunFlow flow;
    private final WorldManager worlds;
    private final SplitManager splits;

    public Restarts(Runs runs, RunFlow flow, WorldManager worlds, SplitManager splits) {
        this.runs = runs;
        this.flow = flow;
        this.worlds = worlds;
        this.splits = splits;
    }

    /** The worlds of the saved runs, which startup cleanup keeps. */
    public static Set<String> worldsOf(List<SavedRun> saved) {
        return saved.stream().flatMap(run -> run.getWorlds().stream()).collect(Collectors.toSet());
    }

    /** Brings back each saved run whose worlds are left, paused or stopped as it was. */
    public List<Run> restore(List<SavedRun> saved) {
        return saved.stream().map(this::restore).flatMap(Optional::stream).collect(Collectors.toList());
    }

    /** Saves runs that hold their place for the restart and ends the rest. */
    public void shutdown() {
        List<Run> ending = runs.all().stream().filter(run -> !run.holdsPlace()).collect(Collectors.toList());
        runs.all().stream().filter(Run::holdsPlace).forEach(RunPause::suspendForShutdown);
        runs.save();
        // A stopping plugin cannot schedule the usual cleanup; leftover worlds go on the next start
        ending.forEach(this::endNow);
    }

    private Optional<Run> restore(SavedRun saved) {
        List<String> names = saved.getWorlds();
        Optional<WorldManager.WorldSet> set = worlds.loadWorldSet(names.get(0), names.get(1), names.get(2),
                saved.getSeedType());
        String who = String.join(", ", saved.getMembers().values());
        if (set.isEmpty()) {
            Bukkit.getLogger().warning("[SRP] Could not restore the run of " + who + ": its worlds are gone");
            return Optional.empty();
        }
        Run run = rebuild(saved, set.get());
        if (saved.isStopped()) {
            run.setPhase(Phase.STOPPED);
            runs.addStopped(run);
        } else {
            runs.add(run);
        }
        Bukkit.getLogger().info("[SRP] Restored the " + (saved.isStopped() ? "stopped " : "paused ")
                + run.getMode().id() + " run of " + who + " at "
                + new TimeFormatter(run.getClock().elapsedMs()).withHours().format());
        return Optional.of(run);
    }

    private Run rebuild(SavedRun saved, WorldManager.WorldSet set) {
        List<Speedrunner> runners = new ArrayList<>();
        saved.getMembers().forEach((uuid, name) -> {
            Speedrunner runner = new Speedrunner(uuid, name);
            runner.setWorldSet(set);
            Optional.ofNullable(saved.getSnapshots().get(uuid)).ifPresent(runner::setSnapshot);
            runners.add(runner);
        });
        Mode mode = saved.getMode() == Mode.SOLO || runners.size() == 1 ? Mode.SOLO : Mode.COOP;
        Run run = new Run(mode, runners, new RunClock(saved.getElapsed()));
        run.getWaypoints().putAll(saved.waypointLocations());
        String group = saved.getSplitGroup();
        if (group != null) splits.restoreTracking(run, group, saved::fillSplits);
        flow.adopt(run);
        return run;
    }

    private void endNow(Run run) {
        run.setPhase(Phase.FINISHED);
        splits.stopTracking(run);
        Location lobby = LobbyKit.spawn();
        run.getOnlineRunners().forEach(runner -> {
            Player player = runner.getPlayer();
            runner.unfreeze();
            if (worlds.getWorldOwnerUUID(player.getWorld()).isPresent()) player.teleport(lobby);
            runner.restoreState();
            Chat.info(player, "The server is stopping, so your run ended.");
        });
        runs.remove(run);
    }
}
