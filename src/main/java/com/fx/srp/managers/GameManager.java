package com.fx.srp.managers;

import com.fx.srp.core.Phase;
import com.fx.srp.util.Chat;
import com.fx.srp.config.Text;
import com.fx.srp.util.Tasks;
import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.commands.Action;
import com.fx.srp.core.Mode;
import com.fx.srp.core.RunClock;
import com.fx.srp.managers.util.AfkManager;
import com.fx.srp.managers.util.LeaderboardManager;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.managers.util.PlayerStateStore;
import com.fx.srp.managers.util.RunStore;
import com.fx.srp.managers.util.WorldFreezer;
import com.fx.srp.managers.util.SeedManager;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.TriangulationManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.RunSnapshot;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.party.Invites;
import com.fx.srp.party.Parties;
import com.fx.srp.run.Run;
import com.fx.srp.run.RunFlow;
import com.fx.srp.run.RunPause;
import com.fx.srp.run.Runs;
import com.fx.srp.run.Shelf;
import com.fx.srp.run.Sidebar;
import com.fx.srp.run.Waypoints;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.util.time.TimeFormatter;
import lombok.Getter;
import lombok.NonNull;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.advancement.Advancement;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EnderSignal;
import org.bukkit.entity.Player;
import org.spigotmc.event.player.PlayerSpawnLocationEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.stream.Collectors;

/** Wires the run, party and practice classes together and routes player events to them. */
public class GameManager {

    private final Runs runs = new Runs();

    private final Parties parties;
    private final Invites battles;

    // Utilities
    private final WorldManager worldManager;
    @Getter private final SeedManager seedManager;
    private final AfkManager afkManager;
    private final LeaderboardManager leaderboardManager;
    private final TriangulationManager triangulationManager;
    @Getter private final SplitManager splitManager;
    private final RunStore runStore;
    @Getter private final PracticeManager practiceManager;

    private final Sidebar sidebar;
    private final RunFlow flow;
    private final RunPause pause;
    private final Shelf shelf;
    private final Waypoints waypoints;

    private static final long SAVE_INTERVAL_TICKS = 20L * 30;

    // Where members of a stopped run logged in, before being sent to the lobby
    private final Map<UUID, Location> joinLocations = new HashMap<>();

    /**
     * Constructs a new {@link GameManager} and initializes all sub-managers
     * and utilities.
     *
     * @param plugin the main {@link SpeedRunPlus} plugin instance
     */
    public GameManager(SpeedRunPlus plugin) {

        // Utilities
        this.afkManager = new AfkManager(plugin);
        this.leaderboardManager = new LeaderboardManager(plugin);
        this.seedManager = new SeedManager(plugin);
        this.triangulationManager = new TriangulationManager(plugin.getSettings());
        this.splitManager = new SplitManager(plugin);
        this.runStore = new RunStore(plugin);
        List<RunStore.SavedRun> savedRuns = runStore.load();
        Set<String> savedWorlds = new HashSet<>();
        savedRuns.forEach(saved -> savedWorlds.addAll(saved.getWorlds()));
        this.worldManager = new WorldManager(plugin, seedManager, savedWorlds);

        this.sidebar = new Sidebar(splitManager);
        this.flow = new RunFlow(this, worldManager, plugin.getSettings(), sidebar);
        this.pause = new RunPause(this, flow);
        this.shelf = new Shelf(this, runs, pause);
        this.waypoints = new Waypoints(runs);

        long inviteTimeoutMs = plugin.getSettings().maxRequestTimeMs;
        this.parties = new Parties(this, inviteTimeoutMs);
        this.battles = new Invites(Mode.BATTLE, inviteTimeoutMs, false, this::isInRun);

        this.practiceManager = new PracticeManager(plugin, this);

        savedRuns.forEach(this::restoreRun);
        practiceManager.start();
        saveRuns();
        Tasks.every(this::saveRuns, SAVE_INTERVAL_TICKS, SAVE_INTERVAL_TICKS);
    }

    public RunFlow getFlow() {
        return flow;
    }

    public RunPause getPause() {
        return pause;
    }

    public Waypoints getWaypoints() {
        return waypoints;
    }

    public Sidebar getSidebar() {
        return sidebar;
    }

    public Parties getParties() {
        return parties;
    }

    /** The requests waiting in a mode; solo has none. */
    public Optional<Invites> invites(Mode mode) {
        switch (mode) {
            case COOP: return Optional.of(parties.getInvites());
            case BATTLE: return Optional.of(battles);
            default: return Optional.empty();
        }
    }

    /** Invites a player to a coop party, or challenges them to a battle. */
    public void request(Mode mode, Player sender, Player target) {
        if (mode == Mode.COOP) parties.request(sender, target);
        else battles.send(sender, target);
    }

    /** Joins the party that invited the player, or starts the battle they were challenged to. */
    public void accept(Mode mode, Player target) {
        if (mode == Mode.COOP) {
            parties.accept(target);
            return;
        }
        battles.take(target).ifPresent(challenger -> flow.launchBattle(new Run(Mode.BATTLE,
                List.of(new Speedrunner(challenger), new Speedrunner(target)), new RunClock(0))));
    }

    /** Turns down the request waiting for the player in a mode. */
    public void decline(Mode mode, Player target) {
        invites(mode).ifPresent(invites -> invites.decline(target));
    }

    /* ==========================================================
     *                      Run Management
     * ========================================================== */
    /**
     * Retrieves the active run a player is currently participating in.
     *
     * @param player the player
     * @return an {@link Optional} containing the {@link Run}, or empty if not in a run
     */
    public Optional<Run> getActiveRun(Player player) {
        if (player == null) return Optional.empty();
        return runs.active(player.getUniqueId());
    }

    /**
     * Retrieves the {@link Run}, active or stopped, based on a world.
     *
     * @param world the world
     * @return an {@link Optional} containing the {@link Run}, or empty if no run
     */
    public Optional<Run> getActiveRun(World world){
        if (world == null) return Optional.empty();
        return runs.inWorld(world);
    }

    /**
     * Checks whether a player is currently in any active speedrun.
     *
     * @param player the player
     * @return {@code true} if the player is in a run, {@code false} otherwise
     */
    public boolean isInRun(Player player) {
        return runs.isActive(player.getUniqueId());
    }

    /** Starts a solo run, or the coop run of the player's party. */
    public void startRun(Player player, Mode mode, SeedCategory.SeedType seedType, boolean op) {
        if (mode == Mode.COOP) {
            parties.start(player, seedType, op);
            return;
        }
        if (isInRun(player)) {
            Chat.error(player, "You are already in a speedrun!");
            return;
        }
        flow.launch(new Run(Mode.SOLO, List.of(new Speedrunner(player)), new RunClock(0)), seedType, op);
    }

    /**
     * Registers a new speedrun for all associated players.
     *
     * <p>Starts AFK monitoring as a side effect.</p>
     *
     * @param run the {@link Run} to register
     */
    public void registerRun(Run run) {
        practiceManager.releaseForRun(run.getRunners().stream().map(Speedrunner::getUuid).collect(Collectors.toList()));
        runs.add(run);

        // Start AFK monitoring once we have at least one active run
        startAfkMonitoring();
    }

    /**
     * Unregisters a speedrun and removes all participating players from the registry.
     *
     * <p>Stops AFK monitoring as a side effect.</p>
     *
     * @param run the {@link Run} to unregister
     */
    public void unregisterRun(Run run) {
        runs.remove(run);
        runsChanged();
    }

    /** Stops AFK checks once no run is active, and saves the runs. */
    public void runsChanged() {
        if (!runs.hasActive()) afkManager.stopAfkChecker();
        saveRuns();
    }

    /* ==========================================================
     *                    Saved Runs
     * ========================================================== */
    /** Whether a player who disconnects keeps their place, and the run survives restarts. */
    public boolean holdsPlace(Run run) {
        return run.getMode().keepsPlace() && run.isInProgress();
    }

    /** Writes every run that survives restarts to disk. */
    public void saveRuns() {
        runStore.save(runs.all().stream().filter(this::holdsPlace).collect(Collectors.toList()), splitManager);
    }

    private void restoreRun(RunStore.SavedRun saved) {
        List<String> names = saved.getWorlds();
        Optional<WorldManager.WorldSet> worlds = worldManager.loadWorldSet(names.get(0), names.get(1), names.get(2),
                saved.getSeedType());
        String who = String.join(", ", saved.getMembers().values());
        if (worlds.isEmpty()) {
            Bukkit.getLogger().warning("[SRP] Could not restore the run of " + who + ": its worlds are gone");
            return;
        }

        RunClock clock = new RunClock(saved.getElapsed());
        List<Speedrunner> runners = new ArrayList<>();
        saved.getMembers().forEach((uuid, name) -> {
            Speedrunner runner = new Speedrunner(uuid, name);
            runner.setWorldSet(worlds.get());
            runner.setSnapshot(saved.getSnapshots().get(uuid));
            runners.add(runner);
        });
        Run run = new Run(saved.getMode() == Mode.SOLO || runners.size() == 1 ? Mode.SOLO : Mode.COOP, runners, clock);
        run.getWaypoints().putAll(saved.waypointLocations());
        if (saved.getSplitGroup() != null) splitManager.restoreTracking(run, saved.getSplitGroup(), saved::fillSplits);
        flow.adopt(run);
        if (saved.isStopped()) {
            run.setPhase(Phase.STOPPED);
            runs.addStopped(run);
        } else {
            registerRun(run);
        }
        if (run.getMode() == Mode.COOP) parties.restore(runners.get(0).getUuid(), saved.getMembers().keySet());

        Bukkit.getLogger().info("[SRP] Restored the " + (saved.isStopped() ? "stopped " : "paused ")
                + run.getMode().id()
                + " run of " + who + " at " + new TimeFormatter(clock.elapsedMs()).withHours().format());
    }

    /**
     * Finishes a speedrun awarding a win to a player and updates the leaderboard.
     *
     * @param run the {@link Run} to finish
     * @param player the winner
     */
    public void completeRun(Run run, @NonNull Player player) {
        splitManager.finish(run, player);
        flow.win(run, player);

        // Persist changes to the leaderboard
        leaderboardManager.finishRun(player, run.getClock().elapsedMs());
    }

    /**
     * Abort all active runs.
     */
    public void abortAllRuns() {
        runs.all().forEach(run -> {
            if (run.getPhase() == Phase.STOPPED) shelf.release(run);
            abortNow(run, "");
        });
    }

    /**
     * Saves solo and coop runs in progress so they wait, paused, for their players after the restart. Any other
     * run ends right away, returning its players to the lobby with their pre-run state, because a stopping plugin
     * cannot schedule the usual cleanup. Leftover worlds are removed on the next start.
     */
    public void shutdown() {
        practiceManager.shutdown();
        Location lobby = lobbySpawn();
        Set<Run> all = runs.all();
        List<Run> held = all.stream().filter(this::holdsPlace).collect(Collectors.toList());
        held.forEach(pause::suspendForShutdown);
        runStore.save(held, splitManager);
        all.removeAll(held);

        all.forEach(run -> {
            run.setPhase(Phase.FINISHED);
            splitManager.stopTracking(run);
            run.getRunners().stream().filter(Speedrunner::isOnline).forEach(runner -> {
                Player player = runner.getPlayer();
                runner.unfreeze();
                if (worldManager.getWorldOwnerUUID(player.getWorld()).isPresent()) player.teleport(lobby);
                runner.restoreState();
                Chat.info(player, "The server is stopping, so your run ended.");
            });
            runs.remove(run);
        });
    }

    /**
     * Abort a player's active run.
     *
     * @param player the player's run to abort (including all other players in the same run)
     */
    public void abortRun(@NonNull Player player) {
        getActiveRun(player).ifPresent(run -> forfeit(run, player, ""));
    }

    /** Ends the run because a player gave up or was removed, freeing its runners at once. */
    public void forfeit(Run run, Player by, String reason) {
        flow.forfeit(run, by, reason);
        runs.remove(run);
    }

    private void abortNow(Run run, String reason) {
        flow.abort(run, reason);
        runs.remove(run);
    }

    /* ==========================================================
     *                  Stopping for later
     * ========================================================== */
    public void stopRun(Player player) {
        shelf.stop(player);
    }

    public void surrender(Player player) {
        shelf.surrender(player);
    }

    public boolean refusesNewRun(Player player, Mode mode) {
        return shelf.refusesNewRun(player, mode);
    }

    /** The stopped run a player belongs to, if any. */
    public Optional<Run> getStoppedRun(UUID uuid) {
        return runs.stopped(uuid);
    }

    /** The game mode of the player's stopped run, if they have one. */
    public Optional<Mode> stoppedRunMode(Player player) {
        return runs.stopped(player.getUniqueId()).map(Run::getMode);
    }

    /** The mode a mode-less {@code /srp <action>} means: the player's run, their stopped run, or the lobby. */
    public Mode shortcutMode(Player player) {
        return getActiveRun(player).map(Run::getMode)
                .or(() -> stoppedRunMode(player))
                .orElseGet(() -> lobbyMode(player));
    }

    public static Location lobbySpawn() {
        return Bukkit.getWorlds().get(0).getSpawnLocation().add(0.5, 0, 0.5);
    }

    private boolean isRunWorld(World world) {
        return world != null && worldManager.getWorldOwnerUUID(world).isPresent();
    }

    /* ==========================================================
     *                    Player management
     * ========================================================== */
    /**
     * Returns a list of all {@link Player}s currently participating in any active run.
     *
     * @return list of players
     */
    public List<Player> getAllPlayersInRuns() {
        return runs.activePlayers().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    /**
     * Retrieves the {@link Speedrunner} object representing a player in their active run.
     *
     * @param player the player
     * @return an {@link Optional} containing the {@link Speedrunner}, or empty if not in a run
     */
    public Optional<Speedrunner> getRunner(Player player) {
        return getActiveRun(player).flatMap(run -> run.getRunner(player.getUniqueId()));
    }

    /**
     * Get the speedrunner responsible for throwing an eye of ender in a given world
     */
    public Optional<Speedrunner> getEyeThrower(EnderSignal enderSignal) {
        return getActiveRun(enderSignal.getWorld())
                .map(Run::getRunners)
                .stream()
                .flatMap(List::stream)
                .filter(sr -> sr.getEyeThrows().stream()
                        .anyMatch(eyeThrow -> eyeThrow.getUuid().equals(enderSignal.getUniqueId()))
                )
                .findFirst();
    }

    /* ==========================================================
     *                    Event management
     * ========================================================== */
    /**
     * Try performing assisted triangulation
     */
    public void tryTriangulation(Speedrunner speedrunner) {
        // Try performing the assisted triangulation
        triangulationManager.tryTriangulation(speedrunner);
    }

    /**
     * Handles player movement events.
     *
     * <p>Freezes movement if the player is marked as frozen and updates AFK activity.</p>
     *
     * @param player the player who moved
     * @param event the {@link PlayerMoveEvent} triggered
     */
    public void handlePlayerMove(Player player, PlayerMoveEvent event) {
        getRunner(player).ifPresent(runner -> {
            if (runner.isFrozen()) {
                event.setTo(event.getFrom());
                event.setCancelled(true);
            }
            afkManager.updateActivity(player);
        });
    }

    /**
     * Handles player interaction events.
     *
     * <p>Cancels interactions if the player is frozen and updates AFK activity.</p>
     *
     * @param player the player who interacted
     * @param event the {@link PlayerInteractEvent} triggered
     */
    public void handlePlayerInteract(Player player, PlayerInteractEvent event) {
        getRunner(player).ifPresent(runner -> {
            if (runner.isFrozen()) {
                event.setCancelled(true);
            }
            afkManager.updateActivity(player);
        });
    }

    // A battle ends when either runner leaves; the opponent wins
    private void leave(Run run, Player player) {
        switch (run.getMode()) {
            case COOP: parties.leaveRun(run, player); break;
            case BATTLE: flow.forfeit(run, player, "Your opponent has left the game!"); break;
            default: flow.abort(run, "");
        }
    }

    /**
     * Handles player quit events. A solo or coop run in progress keeps the player's place and pauses;
     * other runs are told the player left.
     *
     * @param player the player who quit
     */
    public void handlePlayerQuit(Player player) {
        Optional<Run> run = getActiveRun(player);
        if (run.isPresent() && holdsPlace(run.get())) {
            pause.holdPlace(run.get(), player);
            saveRuns();
            return;
        }
        run.ifPresent(r -> leave(r, player));
        parties.quit(player);
    }

    /**
     * Sends a player who is not in an active run, but would log in inside a run world or whose run ended
     * while they were offline, to the lobby spawn.
     *
     * @param event the spawn location event for a joining player
     */
    public void handleSpawnLocation(PlayerSpawnLocationEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (getActiveRun(player).isPresent()) return;
        practiceManager.handleSpawnLocation(event);
        Location spawn = event.getSpawnLocation();
        boolean inRunWorld = isRunWorld(spawn.getWorld());
        boolean stopped = runs.isStopped(uuid);
        if (!inRunWorld && (stopped || !PlayerStateStore.isMarked(uuid))) return;
        if (inRunWorld && stopped) joinLocations.put(uuid, spawn);
        event.setSpawnLocation(lobbySpawn());
    }

    /**
     * Puts a player who logs back in into the run they left. A member of a stopped run who was offline when it
     * stopped has their run state saved and waits in the lobby. Anyone else gets the lobby kit.
     *
     * @param player the joining player
     */
    public void handlePlayerJoin(Player player) {
        Optional<Run> run = getActiveRun(player);
        if (run.isPresent()) {
            if (holdsPlace(run.get())) pause.rejoin(run.get(), player);
            else getRunner(player).ifPresent(runner -> runner.rebind(player));
            return;
        }
        Location left = joinLocations.remove(player.getUniqueId());
        if (isRunWorld(player.getWorld())) player.teleport(lobbySpawn());

        boolean practicing = practiceManager.handleJoin(player);
        Optional<Run> stopped = runs.stopped(player.getUniqueId());
        if (stopped.isPresent()) {
            stopped.get().getRunner(player.getUniqueId()).filter(runner -> runner.getSnapshot() == null).ifPresent(runner -> {
                runner.setSnapshot(RunSnapshot.capture(player, left != null ? left : player.getLocation()));
                saveRuns();
            });
            if (!practicing) LobbyKit.apply(player);
            player.spigot().sendMessage(Shelf.stoppedMessage(ChatColor.YELLOW + "Your run is stopped and saved: "));
            return;
        }
        if (practicing) return;
        if (!PlayerStateStore.restorePending(player)) LobbyKit.apply(player);
    }

    /**
     * Keeps the inventory of a player who dies outside a run, so the lobby does not fill with dropped guides.
     *
     * @param event the death event
     */
    public void handlePlayerDeath(PlayerDeathEvent event) {
        if (getActiveRun(event.getEntity()).isPresent()) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
    }

    /**
     * Removes a single player from the run registry, leaving the rest of their run active.
     *
     * @param player the player to remove
     */
    public void removeFromRun(Player player) {
        runs.removePlayer(player.getUniqueId());
    }

    /**
     * Records a split when a player in a run earns a milestone advancement.
     *
     * @param player      the player who earned the advancement
     * @param advancement the advancement
     */
    public void handleAdvancement(Player player, Advancement advancement) {
        getActiveRun(player).ifPresent(run -> splitManager.handleAdvancement(run, player, advancement));
    }

    /** Restarts the player's AFK clock, so time spent paused does not count. */
    public void refreshActivity(Player player) {
        afkManager.updateActivity(player);
    }

    /** Whether the player is frozen by a countdown or a pause. */
    public boolean isFrozen(Player player) {
        return getRunner(player).map(Speedrunner::isFrozen).orElse(false);
    }

    /**
     * Pauses or resumes the player's run. Resuming a stopped run brings back everyone in it who is online, paused.
     *
     * @param player  the player asking
     * @param pausing {@code true} to pause, {@code false} to resume
     */
    public void pauseRun(Player player, boolean pausing) {
        Optional<Run> found = getActiveRun(player);
        if (found.isEmpty()) {
            boolean stopped = runs.isStopped(player.getUniqueId());
            if (stopped && !pausing) shelf.resume(player);
            else Chat.error(player, stopped ? Shelf.IS_STOPPED : RunFlow.NOT_IN_RUN);
            return;
        }
        Run run = found.get();
        if (!Action.PAUSE.supports(run.getMode())) {
            Chat.error(player, "This kind of run cannot be paused.");
            return;
        }
        if (pausing) pause.pause(run, player);
        else pause.resume(run, player);
    }

    /**
     * The coop party the player is in, members included.
     *
     * @param player the player
     * @return the party's member UUIDs, if any
     */
    public Optional<List<UUID>> partyOf(Player player) {
        return parties.partyOf(player);
    }

    /** Restores a party saved with a practice set, unless its players joined other parties. */
    public void restoreParty(UUID leader, Collection<UUID> members) {
        parties.restore(leader, members);
    }

    /**
     * The mode a mode-less command means for a player outside a run: coop in a party, otherwise solo.
     *
     * @param player the player
     * @return the game mode
     */
    public Mode lobbyMode(Player player) {
        return parties.partyOf(player).isPresent() ? Mode.COOP : Mode.SOLO;
    }

    /**
     * Keeps mobs in a newly loaded chunk of a run world in step with whether the run is frozen.
     *
     * @param chunk the chunk
     */
    public void handleChunkLoad(Chunk chunk) {
        if (worldManager.getWorldOwnerUUID(chunk.getWorld()).isEmpty()) return;
        Tasks.run(() -> {
            if (!chunk.isLoaded()) return;
            boolean frozen = isFrozenRunWorld(chunk.getWorld());
            Arrays.stream(chunk.getEntities()).forEach(entity -> WorldFreezer.setFrozen(entity, frozen));
        });
    }

    /**
     * Whether a world belongs to a run that is paused or counting down to its start.
     *
     * @param world the world
     * @return {@code true} if the world's run is frozen
     */
    public boolean isFrozenRunWorld(World world) {
        if (world == null || worldManager.getWorldOwnerUUID(world).isEmpty()) return false;
        return getActiveRun(world).map(run -> run.getPhase().isPaused()
                || run.getPhase() == Phase.COUNTDOWN).orElse(false);
    }

    /**
     * Shows the PB and best segments of the group the player is running with.
     *
     * @param player   the player asking
     * @param gameMode the game mode the command was run for
     */
    public void sendPersonalBest(Player player, Mode gameMode) {
        String key = getActiveRun(player).flatMap(splitManager::groupKeyOf).orElseGet(() -> gameMode == Mode.COOP
                ? parties.partyOf(player).map(SplitManager::groupKey).orElse("")
                : SplitManager.groupKey(List.of(player.getUniqueId())));
        splitManager.sendSummary(player, key);
    }

    /**
     * Handles player respawn events.
     *
     * <p>Delegates to the active run to manage respawning.</p>
     *
     * @param event the {@link PlayerRespawnEvent} triggered
     */
    public void handlePlayerRespawn(PlayerRespawnEvent event) {
        Optional<Speedrunner> runner = getRunner(event.getPlayer());
        if (runner.isPresent()) {
            getActiveRun(event.getPlayer()).ifPresent(run -> event.setRespawnLocation(Run.respawnPoint(runner.get(), event.getRespawnLocation())));
            return;
        }
        if (practiceManager.handleRespawn(event)) return;
        event.setRespawnLocation(lobbySpawn());
    }

    /* ==========================================================
     *                      AFK Monitoring
     * ========================================================== */
    private void startAfkMonitoring() {
        afkManager.startAfkChecker(
                () -> getAllPlayersInRuns().stream()
                        .filter(player -> getActiveRun(player).map(run -> !run.getPhase().isPaused()).orElse(true))
                        .collect(Collectors.toList()),
                player -> getActiveRun(player).ifPresent(run -> {
                    if (holdsPlace(run)) pause.pause(run, player.getName() + " has been idle, so the run is paused.");
                    else abortNow(run, "AFK");
                })
        );
    }

    /* ==========================================================
     *                     Utilities
     * ========================================================== */
    /**
     * Send a help message based on the number of eyes thrown
     */
    public void sendTriangulationHelpMessage(Speedrunner speedrunner) {
        if (speedrunner.getEyeThrows().size() == 1) triangulationManager.sendFirstEyeMessage(speedrunner);
        if (speedrunner.getEyeThrows().size() > 2) triangulationManager.sendRecalculationMessage(speedrunner);
    }

    /**
     * Restart a player's assisted triangulation, if enabled
     */
    public void resetTriangulation(CommandSender sender) {
        if (!(sender instanceof Player)) return;

        Player player = (Player) sender;
        Optional<Speedrunner> speedrunner = getRunner(player);
        if (speedrunner.isPresent()) triangulationManager.resetTriangulation(speedrunner.get());
        else practiceManager.resetTriangulation(player);
    }

    /**
     * Unload the podium
     */
    public void unloadPodium(){
        leaderboardManager.unloadPodium();
    }

    /**
     * Load the podium
     */
    public void loadPodium() {
        leaderboardManager.loadPodium();
    }

    /**
     * Add filtered seeds to the seed files
     */
    public void addSeed(SeedCategory.SeedType seedType, Integer amount, CommandSender sender) {
        if (seedType == null || amount == null) return;
        seedManager.addSeedAsync(seedType, amount, sender);
    }

    /**
     * Send a help message to the given {@link CommandSender}
     *
     * @param sender the {@link CommandSender} to send command help
     */
    public void sendHelpMessage(CommandSender sender) {
        sendHelpMessage(sender, null);
    }

    /**
     * Sends the commands of one game mode, or of every mode when {@code mode} is {@code null}.
     *
     * @param sender the {@link CommandSender} to send command help
     * @param mode   the game mode to show, or {@code null} for all
     */
    public void sendHelpMessage(CommandSender sender, Mode mode) {
        List<String> lines = new ArrayList<>(Text.lines("help.header"));
        lines.addAll(Text.lines("help." + (mode == null ? "all" : mode.name().toLowerCase(Locale.ROOT))));
        if (mode == null || mode == Mode.COOP) lines.addAll(Text.lines("help.disconnect"));
        if (mode != Mode.BATTLE) lines.addAll(Text.lines("help.seeds"));
        lines.addAll(Text.lines("help.footer"));
        lines.forEach(sender::sendMessage);
    }

    /**
     * Send an admin help message to the given {@link CommandSender}
     *
     * @param sender the {@link CommandSender} to send admin command help
     */
    public void sendAdminHelpMessage(CommandSender sender) {
        Text.lines("admin-help").forEach(sender::sendMessage);
    }
}
