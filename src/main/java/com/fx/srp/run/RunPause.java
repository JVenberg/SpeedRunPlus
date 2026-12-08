package com.fx.srp.run;

import com.fx.srp.core.Phase;
import com.fx.srp.managers.util.AfkManager;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Buttons;
import com.fx.srp.util.Chat;
import com.fx.srp.util.Tasks;
import com.fx.srp.util.ui.TimerUtil;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/** Pauses and resumes runs, and handles runners who leave, idle or come back. */
public final class RunPause {

    private static final int RESUME_SECONDS = 3;
    private static final String PAUSED = ChatColor.YELLOW + "PAUSED";

    private final Runs runs;
    private final RunFlow flow;
    private final SplitManager splits;
    private final AfkManager afk;

    public RunPause(Runs runs, RunFlow flow, SplitManager splits, AfkManager afk) {
        this.runs = runs;
        this.flow = flow;
        this.splits = splits;
        this.afk = afk;
    }

    /** Pauses the run at a player's request, or stops a resume countdown. */
    public void pause(Run run, Player by) {
        if (run.getPhase() == Phase.RESUMING) {
            stopResume(run);
            run.getOnlinePlayers().forEach(player -> Chat.info(player, by.getName() + " stopped the resume."));
        } else if (run.getPhase() == Phase.RUNNING) {
            suspend(run, by.getName() + " paused the run.");
        } else {
            Chat.error(by, run.getPhase() == Phase.PAUSED
                    ? "The run is already paused." : "The run has not started yet.");
        }
    }

    /** Pauses a running run for a reason, such as someone leaving. */
    public void pause(Run run, String reason) {
        if (run.getPhase() == Phase.RESUMING) stopResume(run);
        if (run.getPhase() == Phase.RUNNING) suspend(run, reason);
    }

    /** Pauses the run without telling anyone, so it can be stopped for later. */
    public void hold(Run run) {
        run.cancel(Run.Job.RESUME);
        if (run.getPhase() == Phase.RUNNING) halt(run);
        run.setPhase(Phase.PAUSED);
    }

    /** Counts down, then unfreezes everyone and restarts the clock. */
    public void resume(Run run, Player by) {
        if (run.getPhase() != Phase.PAUSED) {
            Chat.error(by, run.getPhase() == Phase.RESUMING
                    ? "The run is already resuming." : "The run is not paused.");
            return;
        }
        int offline = run.getRunners().size() - run.getOnlineRunners().size();
        String without = offline > 0 ? " without " + offline + " offline " + (offline == 1 ? "player" : "players") : "";
        String message = by.getName() + " is resuming the run" + without + ".";
        run.getOnlinePlayers().forEach(player -> Chat.info(player, message));
        run.setPhase(Phase.RESUMING);
        run.schedule(Run.Job.RESUME, Tasks.countdown(RESUME_SECONDS,
                () -> run.getPhase() == Phase.RESUMING,
                seconds -> run.getOnlinePlayers().forEach(player ->
                        player.sendTitle(ChatColor.YELLOW + "Resuming in " + seconds + "...", "", 0, 25, 0)),
                () -> unpause(run)));
    }

    /** Keeps a disconnecting player's place in the run, pausing it if it was running. */
    public void holdPlace(Run run, Player leaver) {
        if (run.getPhase() == Phase.RUNNING || run.getPhase() == Phase.RESUMING) {
            pause(run, leaver.getName() + " left the game, so the run is paused.");
            return;
        }
        run.getOnlinePlayers().stream().filter(player -> !player.equals(leaver)).forEach(player -> Chat.hint(player,
                leaver.getName() + ChatColor.YELLOW + " left the game. Their spot in the run is saved."));
    }

    /** A leaver quits coop runs, is out of battles, and ends solo runs. */
    public void leave(Run run, Player player) {
        switch (run.getMode()) {
            case COOP: leaveCoop(run, player); break;
            case BATTLE: flow.forfeit(run, player, "disconnected"); break;
            default: flow.abort(run, "");
        }
    }

    /** Watches runners for idleness: idle runs pause, duels end, and idle battlers are out. */
    public void watchIdle() {
        afk.startAfkChecker(this::unpausedRunners, player -> runs.active(player).ifPresent(run -> {
            if (run.holdsPlace()) pause(run, player.getName() + " has been idle, so the run is paused.");
            else if (run.racesForPlaces()) flow.forfeitNow(run, player, "AFK");
            else flow.abortNow(run, "AFK");
        }));
    }

    /** Puts a player who logged back in into the run they left. */
    public void rejoin(Run run, Player player) {
        Optional<Speedrunner> found = run.getRunner(player.getUniqueId());
        if (found.isEmpty()) return;
        Speedrunner runner = found.get();
        runner.rebind(player);
        runner.unfreeze();
        runner.restoreSnapshot();
        player.setScoreboard(Objects.requireNonNull(Bukkit.getScoreboardManager()).getNewScoreboard());
        TimerUtil.createTimer(List.of(player), run.getClock());
        WorldManager.WorldSet worlds = runner.getWorldSet();
        if (worlds != null && !worlds.contains(player.getWorld().getName())) player.teleport(worlds.getSpawn());
        afk.updateActivity(player);

        String count = " (" + run.getOnlineRunners().size() + "/" + run.getRunners().size() + " online)";
        TextComponent message = new TextComponent(ChatColor.GRAY + player.getName() + ChatColor.YELLOW
                + " is back in the run" + count + ".");
        if (run.getPhase().isPaused()) {
            freeze(runner, "Welcome back");
            message.addExtra(" ");
            message.addExtra(resumeButton(run));
        } else {
            player.sendTitle(ChatColor.GREEN + "GO!", ChatColor.GRAY + "Welcome back", 0, 40, 20);
        }
        run.getOnlinePlayers().forEach(online -> online.spigot().sendMessage(message));
    }

    /** Pauses a run quietly so it can be saved while the server stops. */
    public static void suspendForShutdown(Run run) {
        run.getClock().pause();
        if (run.getPhase() != Phase.STOPPED) run.setPhase(Phase.PAUSED);
        run.cancelAll();
        run.setWorldsFrozen(true);
        run.getOnlinePlayers().forEach(player -> Chat.info(player,
                "The server is stopping. Your run is saved and will be waiting, paused, when you rejoin."));
    }

    private void halt(Run run) {
        run.getClock().pause();
        run.setPhase(Phase.PAUSED);
        run.cancel(Run.Job.TIMEOUT);
        run.setWorldsFrozen(true);
    }

    private void suspend(Run run, String reason) {
        halt(run);
        TextComponent message = new TextComponent(ChatColor.YELLOW + reason + " ");
        message.addExtra(resumeButton(run));
        run.getOnlineRunners().forEach(runner -> {
            freeze(runner, reason);
            runner.getPlayer().spigot().sendMessage(message);
        });
    }

    private static void freeze(Speedrunner runner, String why) {
        Player player = runner.getPlayer();
        runner.freeze();
        player.setInvulnerable(true);
        TimerUtil.setPaused(player, true);
        player.sendTitle(PAUSED, ChatColor.GRAY + why, 0, 60, 20);
    }

    private static void stopResume(Run run) {
        run.cancel(Run.Job.RESUME);
        run.setPhase(Phase.PAUSED);
        run.getOnlinePlayers().forEach(Player::resetTitle);
    }

    private void unpause(Run run) {
        run.cancel(Run.Job.RESUME);
        run.getOnlineRunners().forEach(runner -> {
            Player player = runner.getPlayer();
            runner.unfreeze();
            afk.updateActivity(player);
            TimerUtil.setPaused(player, false);
            player.sendTitle(ChatColor.GREEN + "GO!", "", 0, 30, 10);
        });
        run.setWorldsFrozen(false);
        run.getClock().start();
        run.setPhase(Phase.RUNNING);
        flow.scheduleTimeout(run);
    }

    // The coop run goes on without the leaver, and ends when nobody is left in it
    private void leaveCoop(Run run, Player leaver) {
        Optional<Speedrunner> runner = run.getRunner(leaver.getUniqueId());
        if (runner.isEmpty()) return;
        runner.get().unfreeze();
        // Bukkit saves player data right after the quit event, so restore it here
        splits.withoutSplits(leaver, runner.get()::restoreState);
        if (!run.isInProgress() || !run.removeRunner(runner.get())) {
            flow.abort(run, leaver.getName() + " left the run!");
            return;
        }
        runs.removePlayer(leaver.getUniqueId());
        runs.save();
        int left = run.getRunners().size();
        String message = ChatColor.GRAY + leaver.getName() + ChatColor.YELLOW + " left the run. " + left
                + (left == 1 ? " player is" : " players are") + " still in it.";
        run.getOnlinePlayers().forEach(player -> player.sendMessage(message));
        if (run.getOnlinePlayers().isEmpty()) pause(run, leaver.getName() + " left the run.");
    }

    private List<Player> unpausedRunners() {
        return runs.activePlayers().stream().map(Bukkit::getPlayer).filter(Objects::nonNull)
                .filter(player -> runs.active(player).map(run -> !run.getPhase().isPaused()).orElse(true))
                .collect(Collectors.toList());
    }

    private static TextComponent resumeButton(Run run) {
        return Buttons.of(ChatColor.GREEN + "[Resume]", "/srp " + run.getMode().id() + " resume");
    }
}
