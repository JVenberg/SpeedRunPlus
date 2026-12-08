package com.fx.srp.run;

import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Chat;
import com.fx.srp.util.Tasks;
import com.fx.srp.util.ui.TimerUtil;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Fresh worlds on the run's seed, for a solo restart or one battler's redo. */
public final class Resets {

    private final Runs runs;
    private final WorldManager worlds;

    public Resets(Runs runs, WorldManager worlds) {
        this.runs = runs;
        this.worlds = worlds;
    }

    /** Fresh worlds on the same seed; solo runs must be running, battlers still racing. */
    public void reset(Player player, Mode mode) {
        UUID uuid = player.getUniqueId();
        Optional<Run> found = runs.active(player).filter(run -> run.getMode() == mode)
                .filter(run -> mode != Mode.BATTLE || run.getStandings().isRacing(uuid));
        Optional<Speedrunner> runner = found.flatMap(run -> run.getRunner(uuid));
        if (found.isEmpty() || runner.isEmpty()) {
            Chat.error(player, RunFlow.NOT_IN_RUN);
            return;
        }
        Run run = found.get();
        if (mode == Mode.BATTLE) {
            Chat.info(player, "Resetting the world...");
            renew(run, runner.get(), () -> { });
            return;
        }
        if (run.getPhase() != Phase.RUNNING) {
            Chat.error(player, run.getPhase().isPaused()
                    ? "Resume the run before resetting it." : "Wait for the run to start before resetting it.");
            return;
        }
        run.getWaypoints().clear();
        run.setPhase(Phase.CREATING);
        Chat.info(player, "Resetting the world...");
        renew(run, runner.get(), () -> run.setPhase(Phase.RUNNING));
    }

    private void renew(Run run, Speedrunner runner, Runnable after) {
        Player player = runner.getPlayer();
        runner.freeze();
        worlds.recreateWorlds(List.of(player), runner.getWorldSet(), sets -> {
            WorldManager.WorldSet fresh = Objects.requireNonNull(sets.get(player.getUniqueId()));
            Tasks.run(() -> moveInto(run, runner, fresh, after));
        });
    }

    private void moveInto(Run run, Speedrunner runner, WorldManager.WorldSet fresh, Runnable after) {
        // The runner may have left the run, or it ended, while the worlds were made
        if (run.getPhase() == Phase.FINISHED || run.getRunner(runner.getUuid()).isEmpty()) {
            worlds.deleteWorldSets(List.of(fresh), () -> { });
            return;
        }
        Player player = runner.getPlayer();
        player.teleport(fresh.getSpawn());
        runner.resetState();
        runner.unfreeze();
        RunFlow.showGo(player);
        TimerUtil.createTimer(List.of(player), run.getClock());
        worlds.deleteWorldsForPlayers(List.of(runner), () -> {
            runner.setWorldSet(fresh);
            after.run();
        });
    }
}
