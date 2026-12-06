package com.fx.srp.managers.gamemodes;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.config.ConfigHandler;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.WorldFreezer;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.run.Speedrun;
import com.fx.srp.model.seed.SeedTypeDisplay;
import com.fx.srp.util.ui.Bearing;
import com.fx.srp.util.ui.SidebarView;
import com.fx.srp.util.ui.TimerUtil;
import lombok.AllArgsConstructor;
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
import java.util.Locale;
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
 *
 * @param <T> the specific type of {@link Speedrun} this manager handles
 */
@AllArgsConstructor
public abstract class GameModeManager<T extends Speedrun> implements IGameModeManager {

    protected final ConfigHandler configHandler = ConfigHandler.getInstance();
    protected final SpeedRunPlus plugin;

    protected final GameManager gameManager;
    protected final WorldManager worldManager;

    private static final int RESUME_COUNTDOWN_SECONDS = 3;

    @Override
    public void abort(@NonNull Speedrun run, CommandSender sender, String reason) {
        // Notify each participant
        run.getOnlineSpeedrunners().forEach((speedrunner) -> {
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
     * Initializes a new run and setting the state to {@link Speedrun.State#CREATING_WORLDS}.
     *
     * @param run the run to initialize
     */
    protected void initializeRun(T run) {
        run.setState(Speedrun.State.CREATING_WORLDS);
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
    protected void startCountdown(T run, Collection<Speedrunner> players) {
        run.setState(Speedrun.State.COUNTDOWN);
        setWorldsFrozen(run, true);
        // Delay slightly to let the world load
        Bukkit.getScheduler().runTaskLater(plugin, () -> start(run, players), 20L);
    }

    private void start(T run, Collection<Speedrunner> players) {
        if (run.getState() != Speedrun.State.COUNTDOWN) return;
        run.initializeTimers();

        new BukkitRunnable() {
            /* default */ int seconds = configHandler.getTimerCountdown();

            @Override
            public void run() {
                // All players must stay online, and the run must not have ended
                if (run.getState() != Speedrun.State.COUNTDOWN || players.stream().anyMatch(p -> !p.getPlayer().isOnline())) {
                    cancel();
                    return;
                }

                // Countdown text (title)
                if (seconds > 0) {
                    String subtitle = run.getSeedType() != null ? SeedTypeDisplay.format(run.getSeedType()) : "";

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

                // Start stopwatch
                run.getStopWatch().reset();
                run.getStopWatch().start();

                // === START ===
                // Start text (title) and unfreeze
                players.forEach(p -> {
                    p.getPlayer().sendTitle(ChatColor.GREEN + "GO!", "", 0, 40, 20);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> p.getPlayer().resetTitle(), 40L);
                    p.unfreeze();
                });
                sendSeed(run, players);

                // Begin timer HUD
                scheduleRepeatingTickTask(run, r -> {
                    players.forEach(p -> TimerUtil.updateTimer(p.getPlayer(), r.getStopWatch()));
                    if (tracksSplits()) renderSidebar(r);
                });

                // Update speedrun state
                run.setState(Speedrun.State.RUNNING);
                if (tracksSplits()) gameManager.getSplitManager().startTracking(run);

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
     * @param speedrunner the player to reset
     * @param seed optional seed for world generation
     * @param afterWorldDeletion callback to run after old worlds are deleted
     */
    protected void recreateWorldsForReset(
            Speedrunner speedrunner,
            Long seed,
            Runnable afterWorldDeletion
    ) {
        Player player = speedrunner.getPlayer();
        UUID uuid = player.getUniqueId();

        // Freeze player during reset
        speedrunner.freeze();

        // Create new worlds
        worldManager.createWorldsForPlayers(List.of(player), seed, sets -> {
            WorldManager.WorldSet newWorldSet = sets.get(uuid);

            Bukkit.getScheduler().runTask(plugin, () -> {
                // Teleport- and reset state of player
                player.teleport(newWorldSet.getSpawn());
                speedrunner.resetState();

                // Unfreeze player & display title
                speedrunner.unfreeze();
                player.sendTitle(ChatColor.GREEN + "GO!", "", 0, 40, 20);
                Bukkit.getScheduler().runTaskLater(plugin, player::resetTitle, 40L);

                TimerUtil.createTimer(List.of(player), speedrunner.getStopWatch());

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
    protected void finishRun(Speedrun run, int delayTicks) {
        run.setState(Speedrun.State.FINISHED);
        if (tracksSplits()) renderSidebar(run);
        gameManager.getSplitManager().stopTracking(run);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            // Perform cleanup
            cleanupAfterRun(run, () ->
                    worldManager.deleteWorldsForPlayers(run.getSpeedrunners(), () -> {})
            );

            // Remove from global speedrun registry
            gameManager.unregisterRun(run);

        }, delayTicks);
    }

    private void cleanupAfterRun(Speedrun run, Runnable onWorldsDeleted) {
        try {
            run.getStopWatch().stop();
        } catch (IllegalStateException neverStarted) {
            // The run ended before its countdown finished
        }
        cancelTasks(run);

        // Update speedrun state
        run.setState(Speedrun.State.CLEANING);

        // Freeze all speedrunners
        List<Speedrunner> speedRunners = run.getSpeedrunners();
        speedRunners.forEach(Speedrunner::freeze);

        // Callback for managers to delete worlds
        onWorldsDeleted.run();

        // Restore player states
        Bukkit.getScheduler().runTask(plugin, () -> speedRunners.forEach(speedRunner -> {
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
    protected void scheduleTimeoutTask(Speedrun run, Runnable timeoutHandler) {
        long ticks = Math.max(0L, configHandler.getMaxRunTime() - run.getStopWatch().getTime()) / 50L;
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (run.getState() == Speedrun.State.RUNNING) {
                timeoutHandler.run();
            }
        }, ticks);

        run.setTimeoutTask(task);
    }

    /**
     * Schedules a repeating task that executes every few ticks to update run-specific logic.
     *
     * <p>Typically used for updating player timers, HUDs, or other periodic tasks.</p>
     *
     * @param run the run associated with the task
     * @param tickAction the action to execute each tick
     */
    protected void scheduleRepeatingTickTask(T run, Consumer<T> tickAction) {
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (run.isInProgress()) {
                tickAction.accept(run);
            }},
            0L,
            5L
        );

        run.setTimerUpdateTask(task);
    }

    /**
     * Cancels any scheduled timer update or timeout tasks associated with a run.
     *
     * @param run the run whose tasks should be canceled
     */
    protected void cancelTasks(Speedrun run) {
        if (run.getTimerUpdateTask() != null) run.getTimerUpdateTask().cancel(); run.setTimerUpdateTask(null);
        if (run.getTimeoutTask() != null) run.getTimeoutTask().cancel(); run.setTimeoutTask(null);
    }

    /* ==========================================================
     *                       PAUSE / RESUME
     * ========================================================== */
    @Override
    public void pause(Speedrun run, Player by) {
        if (run.getResumeTask() != null) {
            cancelResume(run, by.getName() + " stopped the resume.");
            return;
        }
        if (run.getState() != Speedrun.State.RUNNING) {
            by.sendMessage(ChatColor.RED + (run.getState() == Speedrun.State.PAUSED
                    ? "The run is already paused." : "The run has not started yet."));
            return;
        }
        suspend(run, by.getName() + " paused the run.");
    }

    @Override
    public void pause(Speedrun run, String reason) {
        if (run.getResumeTask() != null) cancelResume(run, null);
        if (run.getState() == Speedrun.State.RUNNING) suspend(run, reason);
    }

    @Override
    public void hold(Speedrun run) {
        if (run.getResumeTask() != null) run.getResumeTask().cancel();
        run.setResumeTask(null);
        if (run.getState() == Speedrun.State.RUNNING) halt(run);
    }

    private void halt(Speedrun run) {
        run.getStopWatch().suspend();
        run.setState(Speedrun.State.PAUSED);
        if (run.getTimeoutTask() != null) run.getTimeoutTask().cancel();
        run.setTimeoutTask(null);
        setWorldsFrozen(run, true);
    }

    private void suspend(Speedrun run, String reason) {
        halt(run);

        TextComponent message = new TextComponent(ChatColor.YELLOW + reason + " ");
        message.addExtra(resumeButton(run));
        run.getOnlineSpeedrunners().forEach(runner -> {
            Player player = runner.getPlayer();
            runner.freeze();
            player.setInvulnerable(true);
            player.sendTitle(ChatColor.YELLOW + "PAUSED", ChatColor.GRAY + reason, 0, 60, 20);
            TimerUtil.setPaused(player, true);
            player.spigot().sendMessage(message);
        });
    }

    private void cancelResume(Speedrun run, String message) {
        run.getResumeTask().cancel();
        run.setResumeTask(null);
        run.getOnlinePlayers().forEach(player -> {
            player.resetTitle();
            if (message != null) player.sendMessage(ChatColor.YELLOW + message);
        });
    }

    private static TextComponent resumeButton(Speedrun run) {
        String resumeCommand = "/srp " + run.getGameMode().name().toLowerCase(Locale.ROOT) + " resume";
        TextComponent resume = new TextComponent(ChatColor.GREEN + "[Resume]");
        resume.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, resumeCommand));
        resume.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(resumeCommand).create()));
        return resume;
    }

    @Override
    public void resume(Speedrun run, Player by) {
        if (run.getState() != Speedrun.State.PAUSED) {
            by.sendMessage(ChatColor.RED + "The run is not paused.");
            return;
        }
        if (run.getResumeTask() != null) {
            by.sendMessage(ChatColor.RED + "The run is already resuming.");
            return;
        }
        int offline = run.getSpeedrunners().size() - run.getOnlineSpeedrunners().size();
        String without = offline > 0 ? " without " + offline + " offline " + (offline == 1 ? "player" : "players") : "";
        run.getOnlinePlayers().forEach(player ->
                player.sendMessage(ChatColor.YELLOW + by.getName() + " is resuming the run" + without + "."));

        run.setResumeTask(new BukkitRunnable() {
            /* default */ int seconds = RESUME_COUNTDOWN_SECONDS;

            @Override
            public void run() {
                if (run.getState() != Speedrun.State.PAUSED) {
                    cancel();
                    run.setResumeTask(null);
                    return;
                }
                if (seconds > 0) {
                    run.getOnlinePlayers().forEach(player ->
                            player.sendTitle(ChatColor.YELLOW + "Resuming in " + seconds + "...", "", 0, 25, 0));
                    seconds--;
                    return;
                }
                cancel();
                run.setResumeTask(null);
                unpause(run);
            }
        }.runTaskTimer(plugin, 0L, 20L));
    }

    private void unpause(Speedrun run) {
        run.getOnlineSpeedrunners().forEach(runner -> {
            Player player = runner.getPlayer();
            runner.unfreeze();
            gameManager.refreshActivity(player);
            TimerUtil.setPaused(player, false);
            player.sendTitle(ChatColor.GREEN + "GO!", "", 0, 30, 10);
        });
        setWorldsFrozen(run, false);
        run.getStopWatch().resume();
        run.setState(Speedrun.State.RUNNING);
        scheduleTimeoutTask(run, () -> abort(run, null, "Times up!"));
    }

    /* ==========================================================
     *                   LEAVING AND REJOINING
     * ========================================================== */
    @Override
    public void holdPlace(Speedrun run, Player leaver) {
        if (run.getState() == Speedrun.State.RUNNING || run.getResumeTask() != null) {
            pause(run, leaver.getName() + " left the game, so the run is paused.");
            return;
        }
        run.getOnlinePlayers().stream().filter(player -> !player.equals(leaver)).forEach(player ->
                player.sendMessage(ChatColor.GRAY + leaver.getName() + ChatColor.YELLOW + " left the game. Their spot in the run is saved."));
    }

    @Override
    public void rejoin(Speedrun run, Player player) {
        Optional<Speedrunner> found = run.getSpeedrunner(player.getUniqueId());
        if (found.isEmpty()) return;
        Speedrunner runner = found.get();
        runner.rebind(player);
        runner.unfreeze();
        if (runner.getSnapshot() != null) {
            runner.getSnapshot().apply(player);
            runner.setSnapshot(null);
        }

        player.setScoreboard(Bukkit.getScoreboardManager().getNewScoreboard());
        TimerUtil.createTimer(List.of(player), run.getStopWatch());
        WorldManager.WorldSet worlds = runner.getWorldSet();
        if (worlds != null && !worlds.contains(player.getWorld().getName())) player.teleport(worlds.getSpawn());
        gameManager.refreshActivity(player);

        String count = " (" + run.getOnlineSpeedrunners().size() + "/" + run.getSpeedrunners().size() + " online)";
        TextComponent message = new TextComponent(ChatColor.GRAY + player.getName() + ChatColor.YELLOW + " is back in the run" + count + ".");
        if (run.getState() == Speedrun.State.PAUSED) {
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
    public void suspendForShutdown(Speedrun run) {
        if (run.getResumeTask() != null) run.getResumeTask().cancel();
        run.setResumeTask(null);
        if (run.getState() == Speedrun.State.RUNNING) run.getStopWatch().suspend();
        run.setState(Speedrun.State.PAUSED);
        cancelTasks(run);
        setWorldsFrozen(run, true);
        run.getOnlinePlayers().forEach(player -> player.sendMessage(ChatColor.YELLOW
                + "The server is stopping. Your run is saved and will be waiting, paused, when you rejoin."));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void adoptRestored(Speedrun run) {
        run.setState(Speedrun.State.PAUSED);
        setWorldsFrozen(run, true);
        scheduleRepeatingTickTask((T) run, r -> {
            r.getOnlinePlayers().forEach(player -> TimerUtil.updateTimer(player, r.getStopWatch()));
            if (tracksSplits()) renderSidebar(r);
        });
    }

    private void setWorldsFrozen(Speedrun run, boolean frozen) {
        run.getSpeedrunners().stream()
                .map(Speedrunner::getWorldSet)
                .filter(Objects::nonNull)
                .distinct()
                .forEach(worlds -> WorldFreezer.setFrozen(worlds, frozen));
    }

    /* ==========================================================
     *                       SPLITS SIDEBAR
     * ========================================================== */
    private void sendSeed(Speedrun run, Collection<Speedrunner> players) {
        if (run.getSeed() == null) return;
        String type = run.getSeedType() != null ? ChatColor.GRAY + " (" + SeedTypeDisplay.format(run.getSeedType()) + ChatColor.GRAY + ")" : "";
        TextComponent message = new TextComponent(ChatColor.YELLOW + "Seed: " + ChatColor.WHITE + run.getSeed() + type);
        message.setClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, String.valueOf(run.getSeed())));
        message.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder("Click to copy").create()));
        players.forEach(p -> p.getPlayer().spigot().sendMessage(message));
    }

    /** Whether runs of this game mode record splits. */
    protected boolean tracksSplits() {
        return false;
    }

    /** Teammate lines shown to {@code viewer} below the splits. */
    protected List<String> extraSidebarLines(T run, Player viewer, boolean withCoords) {
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private void renderSidebar(Speedrun run) {
        SplitManager splitManager = gameManager.getSplitManager();
        List<String> fullSplits = splitManager.sidebarLines(run, false);
        List<String> compactSplits = splitManager.sidebarLines(run, true);
        run.getOnlineSpeedrunners().forEach(runner -> {
            Player viewer = runner.getPlayer();
            SidebarView view = gameManager.getSidebarView(viewer);
            TimerUtil.setVisible(viewer, view != SidebarView.OFF);
            if (view == SidebarView.OFF) return;

            List<String> places = new ArrayList<>();
            if (view.showsTeammates()) {
                places.addAll(extraSidebarLines((T) run, viewer, view.showsCoords()));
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
