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
import com.fx.srp.util.ui.TimerUtil;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** Takes a run from world creation through the countdown; {@link RunEnd} ends it. */
public final class RunFlow {

    public static final String NOT_IN_RUN = "You are not in a speedrun!";
    private static final String GO = ChatColor.GREEN + "GO!";

    private final Runs runs;
    private final WorldManager worlds;
    private final Settings settings;
    private final Sidebar sidebar;
    private final RunEnd end;

    public RunFlow(Runs runs, WorldManager worlds, Settings settings, Sidebar sidebar) {
        this.runs = runs;
        this.worlds = worlds;
        this.settings = settings;
        this.sidebar = sidebar;
        this.end = new RunEnd(runs, worlds, sidebar);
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

    /** Creates fresh worlds on one seed for each battler, then counts the battle in. */
    public void launchBattle(Run run) {
        if (admitsBattle(run)) worlds.createWorldsForPlayers(run.getOnlinePlayers(), sets -> begin(run, sets));
    }

    /** A party battle on a seed of the leader's pick, told to every racer. */
    public void launchBattle(Run run, SeedPick pick) {
        if (!admitsBattle(run)) return;
        worlds.createWorldsForPlayers(run.getOnlinePlayers(), pick,
                message -> run.getOnlinePlayers().forEach(player -> player.sendMessage(message)),
                sets -> begin(run, sets));
    }

    /** Why the server refuses a battle of this many racers, if it does. */
    public Optional<String> battleSizeRefusal(int racers) {
        return racers <= settings.maxPlayers ? Optional.empty()
                : Optional.of("Battles are limited to " + settings.maxPlayers + " players, and yours has " + racers);
    }

    private boolean admitsBattle(Run run) {
        Optional<String> refusal = battleSizeRefusal(run.getRunners().size());
        refusal.ifPresentOrElse(reason -> run.getOnlinePlayers().forEach(player -> Chat.error(player, reason)),
                () -> create(run));
        return refusal.isEmpty();
    }

    /** Hands each runner their new worlds, or the leader's, and counts the run in. */
    public void begin(Run run, Map<UUID, WorldManager.WorldSet> sets) {
        WorldManager.WorldSet shared = Objects.requireNonNull(sets.get(run.getLeader().getUuid()));
        run.getRunners().forEach(runner -> runner.setWorldSet(sets.getOrDefault(runner.getUuid(), shared)));
        // Battlers who left while the worlds were made leave their sets behind
        worlds.deleteWorldSets(sets.values().stream().filter(set -> run.getRunners().stream()
                .noneMatch(runner -> set.equals(runner.getWorldSet()))).collect(Collectors.toList()), () -> { });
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

    static void showGo(Player player) {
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

    /** Shows the winner their time; a duel's other racer lost; bigger battles race for places. */
    public void win(Run run, Player winner) {
        end.win(run, winner);
    }

    /** Ends the run without a winner; an empty reason gives none. */
    public void abort(Run run, String reason) {
        end.abort(run, reason);
    }

    /** Aborts the run and frees its runners at once. */
    public void abortNow(Run run, String reason) {
        end.abortNow(run, reason);
    }

    /** Forfeits the run, freeing its runners at once if it ended. */
    public void forfeitNow(Run run, Player by, String reason) {
        end.forfeitNow(run, by, reason);
    }

    /** Ends the run because a player gave up or left; a battler is out instead. */
    public void forfeit(Run run, Player by, String reason) {
        end.forfeit(run, by, reason);
    }
}
