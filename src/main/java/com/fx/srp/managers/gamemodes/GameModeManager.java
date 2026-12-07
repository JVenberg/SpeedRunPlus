package com.fx.srp.managers.gamemodes;

import com.fx.srp.core.Phase;
import com.fx.srp.util.Chat;
import com.fx.srp.util.Tasks;
import com.fx.srp.SpeedRunPlus;
import com.fx.srp.config.Settings;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.WorldFreezer;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.run.Run;
import com.fx.srp.model.seed.SeedTypeDisplay;
import com.fx.srp.util.ui.Bearing;
import com.fx.srp.util.ui.SidebarView;
import com.fx.srp.util.ui.TimerUtil;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import lombok.NonNull;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Consumer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Abstract base class for managing game mode logic in SRP.
 *
 * <p>This class provides common functionality for all game modes, such as:
 * <ul>
 *     <li>Run initialization and state management</li>
 *     <li>Countdown timers before starting runs</li>
 *     <li>World creation and reset for players</li>
 *     <li>Run finishing and cleanup</li>
 *     <li>Scheduling repeated tick updates and run timeouts</li>
 * </ul>
 * </p>
 */
public abstract class GameModeManager implements IGameModeManager {

    protected final Settings settings;
    protected final SpeedRunPlus plugin;

    protected final GameManager gameManager;
    protected final WorldManager worldManager;

    private static final int RESUME_COUNTDOWN_SECONDS = 3;

    protected GameModeManager(SpeedRunPlus plugin, GameManager gameManager, WorldManager worldManager) {
        this.settings = plugin.getSettings();
        this.plugin = plugin;
        this.gameManager = gameManager;
        this.worldManager = worldManager;
    }

    @Override
    public void abort(@NonNull Run run, CommandSender sender, String reason) {
        // Notify each participant
        run.getOnlineRunners().forEach((speedrunner) -> {
            String message = ChatColor.RED + "Your run has been aborted" +
                    (sender instanceof Player ? " by: " + ChatColor.WHITE + sender.getName() : "") +
                    (reason != null ? ChatColor.RED + ", reason: " + ChatColor.WHITE + reason : "!");

            speedrunner.getPlayer().sendMessage(message);
        });

        finishRun(run, 0);
    }

    /* ==========================================================
     *                COMMON INITIALIZATION
     * ========================================================== */
    /**
     * Initializes a new run and setting the state to {@link Phase#CREATING}.
     *
     * @param run the run to initialize
     */
    protected void initializeRun(Run run) {
        run.setPhase(Phase.CREATING);
    }

    /* ==========================================================
     *                COMMON COUNTDOWN LOGIC
     * ========================================================== */
    /**
     * Starts a countdown before a run begins.
     *
     * <p>After a short delay, the run will transition to the running state,
     * the stopwatch will start, and players will be un-frozen.</p>
     *
     * @param run the run to start
     * @param players the collection of {@link Speedrunner}s participating
     */
    protected void startCountdown(Run run, Collection<Speedrunner> players) {
        run.setPhase(Phase.COUNTDOWN);
        setWorldsFrozen(run, true);
        // Delay slightly to let the world load
        Tasks.later(() -> start(run, players), 20L);
    }

    private void start(Run run, Collection<Speedrunner> players) {
        if (run.getPhase() != Phase.COUNTDOWN) return;
        TimerUtil.createTimer(run.getOnlinePlayers(), run.getClock());

        new BukkitRunnable() {
            /* default */ int seconds = settings.countdownSeconds;

            @Override
            public void run() {
                // All players must stay online, and the run must not have ended
                if (run.getPhase() != Phase.COUNTDOWN || players.stream().anyMatch(p -> !p.getPlayer().isOnline())) {
                    cancel();
                    return;
                }

                // Countdown text (title)
                if (seconds > 0) {
                    String subtitle = run.getSeedType().map(SeedTypeDisplay::format).orElse("");

                    for (Speedrunner p : players) {
                        p.getPlayer().sendTitle(
                                ChatColor.YELLOW + "Starting in " + seconds + "...",
                                subtitle,
                                0, 20, 0
                        );
                    }
                    seconds--;
                    return;
                }

                setWorldsFrozen(run, false);

                // Start the clock
                run.getClock().start();

                // === START ===
                // Start text (title) and unfreeze
                players.forEach(p -> {
                    p.getPlayer().sendTitle(ChatColor.GREEN + "GO!", "", 0, 40, 20);
                    Tasks.later(() -> p.getPlayer().resetTitle(), 40L);
                    p.unfreeze();
                });
                sendSeed(run, players);

                // Begin timer HUD
                scheduleRepeatingTickTask(run, r -> {
                    players.forEach(p -> TimerUtil.updateTimer(p.getPlayer(), r.getClock()));
                    if (run.getMode().tracksSplits()) renderSidebar(r);
                });

                // Update speedrun state
                run.setPhase(Phase.RUNNING);
                if (run.getMode().tracksSplits()) gameManager.getSplitManager().startTracking(run);

                // Schedule timeout
                scheduleTimeoutTask(
                        run,
                        () -> abort(run, null, "Times up!")
                );

                cancel();
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    /* ==========================================================
     *                COMMON RESET LOGIC
     * ========================================================== */
    /**
     * Resets a player's world for a run by:
     * <ul>
     *     <li>Freezing the player</li>
     *     <li>Creating new worlds for the player</li>
     *     <li>Teleporting and restoring player state</li>
     *     <li>Deleting old worlds and assigning new ones</li>
     * </ul>
     *
     * @param run the run being reset
     * @param speedrunner the player to reset
     * @param afterWorldDeletion callback to run after old worlds are deleted
     */
    protected void recreateWorldsForReset(
            Run run,
            Speedrunner speedrunner,
            Runnable afterWorldDeletion
    ) {
        Player player = speedrunner.getPlayer();
        UUID uuid = player.getUniqueId();

        // Freeze player during reset
        speedrunner.freeze();

        // Create new worlds
        worldManager.recreateWorlds(List.of(player), speedrunner.getWorldSet(), sets -> {
            WorldManager.WorldSet newWorldSet = sets.get(uuid);

            Tasks.run(() -> {
                // Teleport- and reset state of player
                player.teleport(newWorldSet.getSpawn());
                speedrunner.resetState();

                // Unfreeze player & display title
                speedrunner.unfreeze();
                player.sendTitle(ChatColor.GREEN + "GO!", "", 0, 40, 20);
                Tasks.later(player::resetTitle, 40L);

                TimerUtil.createTimer(List.of(player), run.getClock());

                // Delete old worlds
                worldManager.deleteWorldsForPlayers(List.of(speedrunner), () -> {
                    // Assign new worlds
                    speedrunner.setWorldSet(newWorldSet);

                    // Callback
                    afterWorldDeletion.run();
                });
            });
        });
    }

    /* ==========================================================
     *                COMMON STOP LOGIC
     * ========================================================== */
    /**
     * Finishes a run, performing cleanup tasks including:
     * <ul>
     *     <li>Stopping the stopwatch and canceling scheduled tasks</li>
     *     <li>Freezing and restoring player states</li>
     *     <li>Deleting worlds via {@link WorldManager}</li>
     *     <li>Unregistering the run from {@link GameManager}</li>
     * </ul>
     *
     * @param run the run to finish
     */
    protected void finishRun(Run run, int delayTicks) {
        run.setPhase(Phase.FINISHED);
        if (run.getMode().tracksSplits()) renderSidebar(run);
        gameManager.getSplitManager().stopTracking(run);

        Tasks.later(() -> {
            // Perform cleanup
            cleanupAfterRun(run, () ->
                    worldManager.deleteWorldsForPlayers(run.getRunners(), () -> {})
            );

            // Remove from global speedrun registry
            gameManager.unregisterRun(run);

        }, delayTicks);
    }

    private void cleanupAfterRun(Run run, Runnable onWorldsDeleted) {
        run.getClock().pause();
        cancelTasks(run);

        // Update speedrun state
        run.setPhase(Phase.FINISHED);

        // Freeze all speedrunners
        List<Speedrunner> speedRunners = run.getRunners();
        speedRunners.forEach(Speedrunner::freeze);

        // Callback for managers to delete worlds
        onWorldsDeleted.run();

        // Restore player states
        Tasks.run(() -> speedRunners.forEach(speedRunner -> {
            speedRunner.restoreState();
            speedRunner.unfreeze();
        }));
    }

    /* ==========================================================
     *                COMMON TIMER LOGIC
     * ========================================================== */
    /**
     * Schedules a task to run after the maximum allowed run time has elapsed.
     *
     * <p>If the run is still running, the provided {@code timeoutHandler} is executed.</p>
     *
     * @param run the run to monitor
     * @param timeoutHandler the action to execute on timeout
     */
    protected void scheduleTimeoutTask(Run run, Runnable timeoutHandler) {
        long ticks = Math.max(0L, settings.maxRunTimeMs - run.getClock().elapsedMs()) / 50L;
        BukkitTask task = Tasks.later(() -> {
            if (run.getPhase() == Phase.RUNNING) {
                timeoutHandler.run();
            }
        }, ticks);

        run.schedule(Run.Job.TIMEOUT, task);
    }

    /**
     * Schedules a repeating task that executes every few ticks to update run-specific logic.
     *
     * <p>Typically used for updating player timers, HUDs, or other periodic tasks.</p>
     *
     * @param run the run associated with the task
     * @param tickAction the action to execute each tick
     */
    protected void scheduleRepeatingTickTask(Run run, Consumer<Run> tickAction) {
        BukkitTask task = Tasks.every(() -> {
            if (run.isInProgress()) {
                tickAction.accept(run);
            }},
            0L,
            5L
        );

        run.schedule(Run.Job.TICK, task);
    }

    /**
     * Cancels any scheduled timer update or timeout tasks associated with a run.
     *
     * @param run the run whose tasks should be canceled
     */
    protected void cancelTasks(Run run) {
        run.cancel(Run.Job.TICK);
        run.cancel(Run.Job.TIMEOUT);
    }

    /* ==========================================================
     *                       PAUSE / RESUME
     * ========================================================== */
    @Override
    public void pause(Run run, Player by) {
        if (run.getPhase() == Phase.RESUMING) {
            cancelResume(run, by.getName() + " stopped the resume.");
            return;
        }
        if (run.getPhase() != Phase.RUNNING) {
            Chat.error(by, (run.getPhase() == Phase.PAUSED
                    ? "The run is already paused." : "The run has not started yet."));
            return;
        }
        suspend(run, by.getName() + " paused the run.");
    }

    @Override
    public void pause(Run run, String reason) {
        if (run.getPhase() == Phase.RESUMING) cancelResume(run, null);
        if (run.getPhase() == Phase.RUNNING) suspend(run, reason);
    }

    @Override
    public void hold(Run run) {
        run.cancel(Run.Job.RESUME);
        if (run.getPhase() == Phase.RUNNING) halt(run);
        run.setPhase(Phase.PAUSED);
    }

    private void halt(Run run) {
        run.getClock().pause();
        run.setPhase(Phase.PAUSED);
        run.cancel(Run.Job.TIMEOUT);
        setWorldsFrozen(run, true);
    }

    private void suspend(Run run, String reason) {
        halt(run);

        TextComponent message = new TextComponent(ChatColor.YELLOW + reason + " ");
        message.addExtra(resumeButton(run));
        run.getOnlineRunners().forEach(runner -> {
            Player player = runner.getPlayer();
            runner.freeze();
            player.setInvulnerable(true);
            player.sendTitle(ChatColor.YELLOW + "PAUSED", ChatColor.GRAY + reason, 0, 60, 20);
            TimerUtil.setPaused(player, true);
            player.spigot().sendMessage(message);
        });
    }

    private void cancelResume(Run run, String message) {
        run.cancel(Run.Job.RESUME);
        run.setPhase(Phase.PAUSED);
        run.getOnlinePlayers().forEach(player -> {
            player.resetTitle();
            if (message != null) Chat.info(player, message);
        });
    }

    private static TextComponent resumeButton(Run run) {
        String resumeCommand = "/srp " + run.getMode().id() + " resume";
        TextComponent resume = new TextComponent(ChatColor.GREEN + "[Resume]");
        resume.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, resumeCommand));
        resume.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(resumeCommand).create()));
        return resume;
    }

    @Override
    public void resume(Run run, Player by) {
        if (run.getPhase() == Phase.RESUMING) {
            Chat.error(by, "The run is already resuming.");
            return;
        }
        if (run.getPhase() != Phase.PAUSED) {
            Chat.error(by, "The run is not paused.");
            return;
        }
        int offline = run.getRunners().size() - run.getOnlineRunners().size();
        String without = offline > 0 ? " without " + offline + " offline " + (offline == 1 ? "player" : "players") : "";
        run.getOnlinePlayers().forEach(player ->
                Chat.info(player, by.getName() + " is resuming the run" + without + "."));

        run.setPhase(Phase.RESUMING);
        run.schedule(Run.Job.RESUME, new BukkitRunnable() {
            /* default */ int seconds = RESUME_COUNTDOWN_SECONDS;

            @Override
            public void run() {
                if (run.getPhase() != Phase.RESUMING) {
                    cancel();
                    return;
                }
                if (seconds > 0) {
                    run.getOnlinePlayers().forEach(player ->
                            player.sendTitle(ChatColor.YELLOW + "Resuming in " + seconds + "...", "", 0, 25, 0));
                    seconds--;
                    return;
                }
                run.cancel(Run.Job.RESUME);
                unpause(run);
            }
        }.runTaskTimer(plugin, 0L, 20L));
    }

    private void unpause(Run run) {
        run.getOnlineRunners().forEach(runner -> {
            Player player = runner.getPlayer();
            runner.unfreeze();
            gameManager.refreshActivity(player);
            TimerUtil.setPaused(player, false);
            player.sendTitle(ChatColor.GREEN + "GO!", "", 0, 30, 10);
        });
        setWorldsFrozen(run, false);
        run.getClock().start();
        run.setPhase(Phase.RUNNING);
        scheduleTimeoutTask(run, () -> abort(run, null, "Times up!"));
    }

    /* ==========================================================
     *                   LEAVING AND REJOINING
     * ========================================================== */
    @Override
    public void holdPlace(Run run, Player leaver) {
        if (run.getPhase() == Phase.RUNNING || run.getPhase() == Phase.RESUMING) {
            pause(run, leaver.getName() + " left the game, so the run is paused.");
            return;
        }
        run.getOnlinePlayers().stream().filter(player -> !player.equals(leaver)).forEach(player ->
                Chat.hint(player, leaver.getName() + ChatColor.YELLOW + " left the game. Their spot in the run is saved."));
    }

    @Override
    public void rejoin(Run run, Player player) {
        Optional<Speedrunner> found = run.getRunner(player.getUniqueId());
        if (found.isEmpty()) return;
        Speedrunner runner = found.get();
        runner.rebind(player);
        runner.unfreeze();
        if (runner.getSnapshot() != null) {
            runner.getSnapshot().apply(player);
            runner.setSnapshot(null);
        }

        player.setScoreboard(Bukkit.getScoreboardManager().getNewScoreboard());
        TimerUtil.createTimer(List.of(player), run.getClock());
        WorldManager.WorldSet worlds = runner.getWorldSet();
        if (worlds != null && !worlds.contains(player.getWorld().getName())) player.teleport(worlds.getSpawn());
        gameManager.refreshActivity(player);

        String count = " (" + run.getOnlineRunners().size() + "/" + run.getRunners().size() + " online)";
        TextComponent message = new TextComponent(ChatColor.GRAY + player.getName() + ChatColor.YELLOW + " is back in the run" + count + ".");
        if (run.getPhase().isPaused()) {
            runner.freeze();
            player.setInvulnerable(true);
            TimerUtil.setPaused(player, true);
            player.sendTitle(ChatColor.YELLOW + "PAUSED", ChatColor.GRAY + "Welcome back", 0, 60, 20);
            message.addExtra(" ");
            message.addExtra(resumeButton(run));
        } else {
            player.sendTitle(ChatColor.GREEN + "GO!", ChatColor.GRAY + "Welcome back", 0, 40, 20);
        }
        run.getOnlinePlayers().forEach(online -> online.spigot().sendMessage(message));
    }

    @Override
    public void suspendForShutdown(Run run) {
        run.cancel(Run.Job.RESUME);
        run.getClock().pause();
        if (run.getPhase() != Phase.STOPPED) run.setPhase(Phase.PAUSED);
        cancelTasks(run);
        setWorldsFrozen(run, true);
        run.getOnlinePlayers().forEach(player -> player.sendMessage(ChatColor.YELLOW
                + "The server is stopping. Your run is saved and will be waiting, paused, when you rejoin."));
    }

    @Override
    public void adoptRestored(Run run) {
        run.setPhase(Phase.PAUSED);
        setWorldsFrozen(run, true);
        scheduleRepeatingTickTask(run, r -> {
            r.getOnlinePlayers().forEach(player -> TimerUtil.updateTimer(player, r.getClock()));
            if (run.getMode().tracksSplits()) renderSidebar(r);
        });
    }

    private void setWorldsFrozen(Run run, boolean frozen) {
        run.getRunners().stream()
                .map(Speedrunner::getWorldSet)
                .filter(Objects::nonNull)
                .distinct()
                .forEach(worlds -> WorldFreezer.setFrozen(worlds, frozen));
    }

    /* ==========================================================
     *                       SPLITS SIDEBAR
     * ========================================================== */
    private void sendSeed(Run run, Collection<Speedrunner> players) {
        Optional<Long> seed = run.getSeed();
        if (seed.isEmpty()) return;
        String type = run.getSeedType().map(seedType -> ChatColor.GRAY + " (" + SeedTypeDisplay.format(seedType) + ChatColor.GRAY + ")").orElse("");
        TextComponent message = new TextComponent(ChatColor.YELLOW + "Seed: " + ChatColor.WHITE + seed.get() + type);
        message.setClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, String.valueOf(seed.get())));
        message.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder("Click to copy").create()));
        players.forEach(p -> p.getPlayer().spigot().sendMessage(message));
    }

    /** Teammate lines shown to {@code viewer} below the splits. */
    protected List<String> extraSidebarLines(Run run, Player viewer, boolean withCoords) {
        return List.of();
    }

    private void renderSidebar(Run run) {
        SplitManager splitManager = gameManager.getSplitManager();
        List<String> fullSplits = splitManager.sidebarLines(run, false);
        List<String> compactSplits = splitManager.sidebarLines(run, true);
        run.getOnlineRunners().forEach(runner -> {
            Player viewer = runner.getPlayer();
            SidebarView view = gameManager.getSidebarView(viewer);
            TimerUtil.setVisible(viewer, view != SidebarView.OFF);
            if (view == SidebarView.OFF) return;

            List<String> places = new ArrayList<>();
            if (view.showsTeammates()) {
                places.addAll(extraSidebarLines(run, viewer, view.showsCoords()));
                run.getWaypoints().forEach((name, location) -> places.add(ChatColor.GOLD + "◆ " + name + " "
                        + Bearing.describe(viewer, location, view.showsCoords())));
            }

            // Full splits collapse to compact when they would push places off the sidebar
            List<String> splits = List.of();
            if (view.showsSplits()) {
                boolean fits = fullSplits.size() + 1 + places.size() <= TimerUtil.MAX_LINES;
                splits = view == SidebarView.FULL && fits ? fullSplits : compactSplits;
            }

            List<String> lines = new ArrayList<>(splits);
            if (!splits.isEmpty() && !places.isEmpty()) lines.add("");
            lines.addAll(places);
            TimerUtil.setLines(viewer, lines);
        });
    }
}
