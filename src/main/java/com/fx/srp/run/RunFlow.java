package com.fx.srp.run;

import com.fx.srp.config.Settings;
import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.core.RunClock;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.seed.SeedPick;
import com.fx.srp.model.seed.SeedTypeDisplay;
import com.fx.srp.util.Buttons;
import com.fx.srp.util.Chat;
import com.fx.srp.util.Tasks;
import com.fx.srp.util.time.TimeFormatter;
import com.fx.srp.util.ui.TimerUtil;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Takes a run from world creation through the countdown to its win, abort or timeout. */
public final class RunFlow {

    public static final String NOT_IN_RUN = "You are not in a speedrun!";
    private static final String GO = ChatColor.GREEN + "GO!";
    private static final long WIN_DELAY_TICKS = 200L;

    private final Runs runs;
    private final WorldManager worlds;
    private final Settings settings;
    private final Sidebar sidebar;

    public RunFlow(Runs runs, WorldManager worlds, Settings settings, Sidebar sidebar) {
        this.runs = runs;
        this.worlds = worlds;
        this.settings = settings;
        this.sidebar = sidebar;
    }

    /** Starts a solo run for a player who is not in one. */
    public void startSolo(Player player, SeedPick pick) {
        if (runs.isActive(player)) {
            Chat.error(player, "You are already in a speedrun!");
            return;
        }
        launch(new Run(Mode.SOLO, List.of(new Speedrunner(player)), new RunClock(0)), pick);
    }

    private void create(Run run) {
        runs.add(run);
        run.getOnlinePlayers().forEach(player -> Chat.info(player, "Creating the world..."));
    }

    /** Creates the leader's worlds for a solo or coop run, then counts it in. */
    public void launch(Run run, SeedPick pick) {
        create(run);
        worlds.createWorldsForPlayers(List.of(run.getLeader().getPlayer()), pick,
                message -> run.getOnlinePlayers().forEach(player -> player.sendMessage(message)),
                sets -> begin(run, sets));
    }

    /** Creates fresh worlds for each battler, then counts the battle in. */
    public void launchBattle(Run run) {
        create(run);
        worlds.createWorldsForPlayers(run.getOnlinePlayers(), sets -> begin(run, sets));
    }

    /** Hands each runner their new worlds, or the leader's, and counts the run in. */
    public void begin(Run run, Map<UUID, WorldManager.WorldSet> sets) {
        WorldManager.WorldSet shared = Objects.requireNonNull(sets.get(run.getLeader().getUuid()));
        run.getRunners().forEach(runner -> runner.setWorldSet(sets.getOrDefault(runner.getUuid(), shared)));
        if (run.getPhase() != Phase.CREATING) {
            worlds.deleteWorldsForPlayers(run.worldOwners(), () -> { });
            return;
        }
        List<Speedrunner> runners = run.getRunners();
        runners.forEach(Speedrunner::freeze);
        runners.forEach(runner -> runner.getPlayer().teleport(runner.getWorldSet().getSpawn()));
        runners.forEach(Speedrunner::resetState);
        run.setPhase(Phase.COUNTDOWN);
        run.setWorldsFrozen(true);
        // A second for the new worlds to load
        Tasks.later(() -> countdown(run), 20L);
    }

    /** Takes over a run restored from disk, leaving it paused. */
    public void adopt(Run run) {
        run.setPhase(Phase.PAUSED);
        run.setWorldsFrozen(true);
        scheduleTick(run);
    }

    private void countdown(Run run) {
        if (run.getPhase() != Phase.COUNTDOWN) return;
        TimerUtil.createTimer(run.getOnlinePlayers(), run.getClock());
        String subtitle = run.getSeedType().map(SeedTypeDisplay::format).orElse("");
        Tasks.countdown(settings.countdownSeconds,
                () -> run.getPhase() == Phase.COUNTDOWN && run.getRunners().stream().allMatch(Speedrunner::isOnline),
                seconds -> run.getOnlinePlayers().forEach(player ->
                        player.sendTitle(ChatColor.YELLOW + "Starting in " + seconds + "...", subtitle, 0, 20, 0)),
                () -> go(run));
    }

    private void go(Run run) {
        run.setWorldsFrozen(false);
        run.getClock().start();
        run.getOnlineRunners().forEach(runner -> {
            showGo(runner.getPlayer());
            runner.unfreeze();
        });
        sendSeed(run);
        scheduleTick(run);
        run.setPhase(Phase.RUNNING);
        sidebar.track(run);
        scheduleTimeout(run);
    }

    private static void showGo(Player player) {
        player.sendTitle(GO, "", 0, 40, 20);
        Tasks.later(player::resetTitle, 40L);
    }

    private static void sendSeed(Run run) {
        run.getSeed().ifPresent(seed -> {
            String type = run.getSeedType()
                    .map(seedType -> ChatColor.GRAY + " (" + SeedTypeDisplay.format(seedType) + ChatColor.GRAY + ")")
                    .orElse("");
            TextComponent message = Buttons.copyable(ChatColor.YELLOW + "Seed: " + ChatColor.WHITE + seed + type,
                    String.valueOf(seed));
            run.getOnlinePlayers().forEach(player -> player.spigot().sendMessage(message));
        });
    }

    private void scheduleTick(Run run) {
        run.schedule(Run.Job.TICK, Tasks.every(() -> {
            if (!run.isInProgress()) return;
            run.getOnlinePlayers().forEach(player -> TimerUtil.updateTimer(player, run.getClock()));
            sidebar.render(run);
        }, 0L, 5L));
    }

    /** Aborts the run once the clock reaches the configured limit. */
    public void scheduleTimeout(Run run) {
        long ticks = Math.max(0L, settings.maxRunTimeMs - run.getClock().elapsedMs()) / 50L;
        run.schedule(Run.Job.TIMEOUT, Tasks.later(() -> {
            if (run.getPhase() == Phase.RUNNING) abort(run, "Times up!");
        }, ticks));
    }

    /** Gives the player fresh worlds on the same seed; a solo run must be running. */
    public void reset(Player player, Mode mode) {
        UUID uuid = player.getUniqueId();
        Optional<Run> found = runs.active(player).filter(run -> run.getMode() == mode);
        Optional<Speedrunner> runner = found.flatMap(run -> run.getRunner(uuid));
        if (found.isEmpty() || runner.isEmpty()) {
            Chat.error(player, NOT_IN_RUN);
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
        Player player = runner.getPlayer();
        player.teleport(fresh.getSpawn());
        runner.resetState();
        runner.unfreeze();
        showGo(player);
        TimerUtil.createTimer(List.of(player), run.getClock());
        worlds.deleteWorldsForPlayers(List.of(runner), () -> {
            runner.setWorldSet(fresh);
            after.run();
        });
    }

    /** Ends the run as a win, showing everyone the time; a battle's other runner lost. */
    public void win(Run run, Player winner) {
        run.setPhase(Phase.FINISHED);
        String time = ChatColor.ITALIC + "" + ChatColor.GRAY
                + new TimeFormatter(run.getClock().elapsedMs()).withHours().withSuperscriptMs().format();
        run.getOnlinePlayers().forEach(player -> {
            if (run.getMode() == Mode.BATTLE && !player.equals(winner)) {
                player.sendTitle(ChatColor.RED + "You lost! ",
                        ChatColor.GRAY + winner.getName() + ChatColor.RED + " won with a time of: " + time,
                        10, 140, 20);
            } else {
                player.sendTitle(ChatColor.GREEN + "You won! ", ChatColor.GREEN + "With a time of: " + time,
                        10, 140, 20);
            }
        });
        finish(run, WIN_DELAY_TICKS);
    }

    /** Ends the run without a winner; an empty reason gives none. */
    public void abort(Run run, String reason) {
        end(run, "", reason);
    }

    /** Aborts the run and frees its runners at once. */
    public void abortNow(Run run, String reason) {
        abort(run, reason);
        runs.remove(run);
    }

    /** Forfeits the run and frees its runners at once. */
    public void forfeitNow(Run run, Player by, String reason) {
        forfeit(run, by, reason);
        runs.remove(run);
    }

    /** Ends the run because a player gave up or left; a battle's opponent wins. */
    public void forfeit(Run run, Player by, String reason) {
        UUID uuid = by.getUniqueId();
        boolean battler = run.getMode() == Mode.BATTLE && run.getRunner(uuid).isPresent();
        Optional<Speedrunner> opponent = battler ? run.opponentOf(uuid) : Optional.empty();
        if (opponent.isPresent()) win(run, opponent.get().getPlayer());
        else end(run, " by: " + ChatColor.WHITE + by.getName(), reason);
    }

    private void end(Run run, String by, String reason) {
        String message = ChatColor.RED + "Your run has been aborted" + by
                + (reason.isEmpty() ? "!" : ChatColor.RED + ", reason: " + ChatColor.WHITE + reason);
        run.getOnlinePlayers().forEach(player -> player.sendMessage(message));
        finish(run, 0L);
    }

    private void finish(Run run, long delayTicks) {
        run.setPhase(Phase.FINISHED);
        sidebar.close(run);
        Tasks.later(() -> cleanUp(run), delayTicks);
    }

    private void cleanUp(Run run) {
        run.getClock().pause();
        run.cancelAll();
        List<Speedrunner> runners = run.getRunners();
        runners.forEach(Speedrunner::freeze);
        worlds.deleteWorldsForPlayers(run.worldOwners(), () -> { });
        Tasks.run(() -> runners.forEach(runner -> {
            runner.restoreState();
            runner.unfreeze();
        }));
        runs.remove(run);
        runs.save();
    }
}
