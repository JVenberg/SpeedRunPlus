package com.fx.srp.managers;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.gamemodes.SoloManager;
import com.fx.srp.managers.gamemodes.BattleManager;
import com.fx.srp.managers.gamemodes.CoopManager;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.commands.Action;
import com.fx.srp.commands.GameMode;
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
import com.fx.srp.model.TriangulationResult;
import com.fx.srp.model.player.RunSnapshot;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.run.Speedrun;
import com.fx.srp.model.run.SoloSpeedrun;
import com.fx.srp.model.run.BattleSpeedrun;
import com.fx.srp.model.run.CoopSpeedrun;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.util.ui.Bearing;
import com.fx.srp.util.ui.SidebarView;
import com.fx.srp.util.time.ResumedStopWatch;
import com.fx.srp.util.time.TimeFormatter;
import lombok.Getter;
import lombok.NonNull;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Sound;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Central manager for SRP gameplay, responsible for coordinating active runs,
 * player management, event handling, and auxiliary utilities.
 *
 * <p>This class integrates:</p>
 * <ul>
 *     <li>Game mode managers ({@link SoloManager}, {@link BattleManager})</li>
 *     <li>AFK monitoring via {@link AfkManager}</li>
 *     <li>Leaderboard management via {@link LeaderboardManager}</li>
 *     <li>World management via {@link WorldManager}</li>
 * </ul>
 */
public class GameManager {

    private final ActiveRunRegistry runRegistry = ActiveRunRegistry.getINSTANCE();
    private final SpeedRunPlus plugin;

    // Game modes
    private final SoloManager soloManager;
    private final BattleManager battleManager;
    private final CoopManager coopManager;

    // Utilities
    private final WorldManager worldManager;
    private final SeedManager seedManager;
    private final AfkManager afkManager;
    private final LeaderboardManager leaderboardManager;
    private final TriangulationManager triangulationManager;
    @Getter private final SplitManager splitManager;
    private final RunStore runStore;
    @Getter private final PracticeManager practiceManager;

    public static final int MAX_WAYPOINTS = 6;
    public static final int MAX_WAYPOINT_NAME = 16;
    private static final long SAVE_INTERVAL_TICKS = 20L * 30;

    private static final String RESUME_OR_SURRENDER = "/srp resume to go back to it, or /srp surrender to end it.";

    private final Map<UUID, SidebarView> sidebarViews = new HashMap<>();

    // Member -> their stopped run, saved for later while they wait in the lobby
    private final Map<UUID, Speedrun> stoppedRuns = new HashMap<>();

    // Where members of a stopped run logged in, before being sent to the lobby
    private final Map<UUID, Location> joinLocations = new HashMap<>();

    /**
     * Constructs a new {@link GameManager} and initializes all sub-managers
     * and utilities.
     *
     * @param plugin the main {@link SpeedRunPlus} plugin instance
     */
    public GameManager(SpeedRunPlus plugin) {
        this.plugin = plugin;

        // Utilities
        this.afkManager = new AfkManager(plugin);
        this.leaderboardManager = new LeaderboardManager(plugin);
        this.seedManager = new SeedManager(plugin);
        this.triangulationManager = new TriangulationManager();
        this.splitManager = new SplitManager(plugin);
        this.runStore = new RunStore(plugin);
        List<RunStore.SavedRun> savedRuns = runStore.load();
        Set<String> savedWorlds = new HashSet<>();
        savedRuns.forEach(saved -> savedWorlds.addAll(saved.getWorlds()));
        this.worldManager = new WorldManager(plugin, seedManager, savedWorlds);

        // Game mode managers
        this.soloManager = new SoloManager(plugin, this, worldManager);
        this.battleManager = new BattleManager(plugin, this, worldManager);
        this.coopManager = new CoopManager(plugin, this, worldManager);

        // Bind managers to their game modes
        GameMode.SOLO.bindManager(soloManager);
        GameMode.BATTLE.bindManager(battleManager);
        GameMode.COOP.bindManager(coopManager);

        this.practiceManager = new PracticeManager(plugin, this);

        savedRuns.forEach(this::restoreRun);
        practiceManager.start();
        saveRuns();
        Bukkit.getScheduler().runTaskTimer(plugin, this::saveRuns, SAVE_INTERVAL_TICKS, SAVE_INTERVAL_TICKS);
    }

    /* ==========================================================
     *                      Run Management
     * ========================================================== */
    /**
     * Retrieves the active run a player is currently participating in.
     *
     * @param player the player
     * @return an {@link Optional} containing the {@link Speedrun}, or empty if not in a run
     */
    public Optional<Speedrun> getActiveRun(Player player) {
        if (player == null) return Optional.empty();
        return Optional.ofNullable(runRegistry.getActiveRun(player.getUniqueId()));
    }

    /**
     * Retrieves the {@link Speedrun}, active or stopped, based on a world.
     *
     * @param world the world
     * @return an {@link Optional} containing the {@link Speedrun}, or empty if no run
     */
    public Optional<Speedrun> getActiveRun(World world){
        if (world == null) return Optional.empty();
        return distinctRuns().stream()
                .filter(run -> run.getSpeedrunners().stream().anyMatch(runner ->
                        runner.getWorldSet() != null && runner.getWorldSet().contains(world.getName())
                ))
                .findFirst();
    }

    /**
     * Checks whether a player is currently in any active speedrun.
     *
     * @param player the player
     * @return {@code true} if the player is in a run, {@code false} otherwise
     */
    public boolean isInRun(Player player) {
        return runRegistry.isPlayerInAnyRun(player.getUniqueId());
    }

    /**
     * Registers a new speedrun for all associated players.
     *
     * <p>Starts AFK monitoring as a side effect.</p>
     *
     * @param run the {@link Speedrun} to register
     */
    public void registerRun(Speedrun run) {
        practiceManager.releaseForRun(run.getSpeedrunners().stream().map(Speedrunner::getUuid).collect(Collectors.toList()));
        run.getSpeedrunners().forEach(player ->
                runRegistry.addRun(player.getUuid(), run)
        );

        // Start AFK monitoring once we have at least one active run
        startAfkMonitoring();
    }

    /**
     * Unregisters a speedrun and removes all participating players from the registry.
     *
     * <p>Stops AFK monitoring as a side effect.</p>
     *
     * @param run the {@link Speedrun} to unregister
     */
    public void unregisterRun(Speedrun run) {
        run.getSpeedrunners().forEach(player ->
                runRegistry.removeRun(player.getUuid())
        );

        // Stop AFK monitoring when there are no active runs
        if (runRegistry.getAllRuns().isEmpty()) {
            afkManager.stopAfkChecker();
        }
        saveRuns();
    }

    /* ==========================================================
     *                    Saved Runs
     * ========================================================== */
    /** Whether a player who disconnects keeps their place, and the run survives restarts. */
    public boolean holdsPlace(Speedrun run) {
        return (run instanceof SoloSpeedrun || run instanceof CoopSpeedrun) && run.isInProgress();
    }

    /** Writes every run that survives restarts to disk. */
    public void saveRuns() {
        runStore.save(distinctRuns().stream().filter(this::holdsPlace).collect(Collectors.toList()), splitManager);
    }

    // Active and stopped runs, each once
    private Set<Speedrun> distinctRuns() {
        Set<Speedrun> runs = Collections.newSetFromMap(new IdentityHashMap<>());
        runs.addAll(runRegistry.getAllRuns());
        runs.addAll(stoppedRuns.values());
        return runs;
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

        ResumedStopWatch stopWatch = new ResumedStopWatch(saved.getElapsed());
        List<Speedrunner> runners = new ArrayList<>();
        saved.getMembers().forEach((uuid, name) -> {
            Speedrunner runner = new Speedrunner(uuid, name, stopWatch);
            runner.setWorldSet(worlds.get());
            runner.setSnapshot(saved.getSnapshots().get(uuid));
            runners.add(runner);
        });
        Speedrun run = saved.getMode() == GameMode.SOLO || runners.size() == 1
                ? new SoloSpeedrun(GameMode.SOLO, runners.get(0), stopWatch, saved.getSeed())
                : new CoopSpeedrun(GameMode.COOP, runners.get(0), runners.subList(1, runners.size()), stopWatch,
                        saved.getSeed());
        run.setSeedType(saved.getSeedType());
        run.getWaypoints().putAll(saved.waypointLocations());
        if (saved.getSplitGroup() != null) splitManager.restoreTracking(run, saved.getSplitGroup(), saved::fillSplits);
        run.getGameMode().getManager().adoptRestored(run);
        if (saved.isStopped()) {
            run.setStopped(true);
            runners.forEach(runner -> stoppedRuns.put(runner.getUuid(), run));
        } else {
            registerRun(run);
        }
        if (run instanceof CoopSpeedrun) coopManager.restoreParty(runners.get(0).getUuid(), saved.getMembers().keySet());

        Bukkit.getLogger().info("[SRP] Restored the " + (saved.isStopped() ? "stopped " : "paused ")
                + run.getGameMode().name().toLowerCase(Locale.ROOT)
                + " run of " + who + " at " + new TimeFormatter(stopWatch).withHours().format());
    }

    /**
     * Finishes a speedrun awarding a win to a player and updates the leaderboard.
     *
     * <p>Delegates to the appropriate manager depending on the run type
     * (e.g.: {@link BattleSpeedrun}).</p>
     *
     * @param run the {@link Speedrun} to finish
     * @param player the winner
     */
    public void completeRun(Speedrun run, @NonNull Player player) {
        splitManager.finish(run, player);
        if (run instanceof SoloSpeedrun) soloManager.stop(player);
        if (run instanceof BattleSpeedrun) battleManager.stop(player);
        if (run instanceof CoopSpeedrun) coopManager.stop(player);

        // Persist changes to the leaderboard
        leaderboardManager.finishRun(player, run.getStopWatch().getTime());
    }

    /**
     * Abort all active runs.
     */
    public void abortAllRuns() {
        distinctRuns().forEach(run -> {
            if (run.isStopped()) discardStopped(run, null, null);
            else abortRun(run, null, null);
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
        Set<Speedrun> runs = distinctRuns();
        List<Speedrun> held = runs.stream().filter(this::holdsPlace).collect(Collectors.toList());
        held.forEach(run -> run.getGameMode().getManager().suspendForShutdown(run));
        runStore.save(held, splitManager);
        runs.removeAll(held);

        runs.forEach(run -> {
            run.setState(Speedrun.State.FINISHED);
            splitManager.stopTracking(run);
            run.getSpeedrunners().stream().filter(Speedrunner::isOnline).forEach(runner -> {
                Player player = runner.getPlayer();
                runner.unfreeze();
                if (worldManager.getWorldOwnerUUID(player.getWorld()).isPresent()) player.teleport(lobby);
                runner.restoreState();
                player.sendMessage(ChatColor.YELLOW + "The server is stopping, so your run ended.");
            });
            run.getSpeedrunners().forEach(runner -> runRegistry.removeRun(runner.getUuid()));
        });
    }

    /**
     * Abort a player's active run.
     *
     * @param player the player's run to abort (including all other players in the same run)
     */
    public void abortRun(@NonNull Player player) {
        getActiveRun(player).ifPresent(run -> abortRun(run, player, null));
    }

    /**
     * Abort an active run.
     *
     * @param run the {@code Speedrun} to abort
     */
    public void abortRun(@NonNull Speedrun run, CommandSender sender, String reason) {
        // Delegate to the appropriate manager for mode-specific cleanup
        run.getGameMode().getManager().abort(run, sender, reason);

        run.getSpeedrunners().forEach(runner ->
                runRegistry.removeRun(runner.getUuid())
        );
    }

    /* ==========================================================
     *                  Stopping for later
     * ========================================================== */
    /**
     * Stops the player's run. A solo or coop run is saved for later and everyone in it goes to the lobby;
     * a battle ends.
     *
     * @param player the player asking
     */
    public void stopRun(Player player) {
        Optional<Speedrun> found = getActiveRun(player);
        if (found.isEmpty()) {
            player.sendMessage(ChatColor.RED + (stoppedRuns.containsKey(player.getUniqueId())
                    ? "Your run is already stopped. " + RESUME_OR_SURRENDER : "You are not in a speedrun!"));
            return;
        }
        Speedrun run = found.get();
        if (!(run instanceof SoloSpeedrun || run instanceof CoopSpeedrun)) {
            abortRun(run, player, null);
            return;
        }
        if (!run.isInProgress()) {
            player.sendMessage(ChatColor.RED + "The run hasn't started yet. Use /srp surrender to cancel it.");
            return;
        }
        shelve(run, player);
    }

    /**
     * Ends the player's run for good, whether it is active or stopped.
     *
     * @param player the player asking
     */
    public void surrender(Player player) {
        Optional<Speedrun> active = getActiveRun(player);
        if (active.isPresent()) {
            abortRun(active.get(), player, "surrendered");
            return;
        }
        Speedrun stopped = stoppedRuns.get(player.getUniqueId());
        if (stopped == null) {
            player.sendMessage(ChatColor.RED + "You are not in a speedrun!");
            return;
        }
        discardStopped(stopped, player, "surrendered");
    }

    /**
     * Refuses a new run while the player, or anyone in their coop party, has a stopped run.
     *
     * @param player the player starting a run
     * @param mode   the mode of the new run
     * @return {@code true} if the run must not start
     */
    public boolean refusesNewRun(Player player, GameMode mode) {
        List<UUID> group = mode == GameMode.COOP
                ? coopManager.partyOf(player).orElse(List.of(player.getUniqueId()))
                : List.of(player.getUniqueId());
        Optional<UUID> holder = group.stream().filter(stoppedRuns::containsKey).findFirst();
        if (holder.isEmpty()) return false;
        if (holder.get().equals(player.getUniqueId())) {
            player.spigot().sendMessage(stoppedMessage(ChatColor.RED + "Your run is stopped. Finish it first: "));
        } else {
            String name = stoppedRuns.get(holder.get()).getSpeedrunner(holder.get()).map(Speedrunner::getName).orElse("Someone");
            player.sendMessage(ChatColor.GRAY + name + ChatColor.RED + " has a stopped run. They need to /srp resume or /srp surrender it first.");
        }
        return true;
    }

    /** Whether the player belongs to a stopped run. */
    public boolean hasStoppedRun(Player player) {
        return stoppedRuns.containsKey(player.getUniqueId());
    }

    /** The stopped run a player belongs to, if any. */
    public Optional<Speedrun> getStoppedRun(UUID uuid) {
        return Optional.ofNullable(stoppedRuns.get(uuid));
    }

    /** The game mode of the player's stopped run, if they have one. */
    public Optional<GameMode> stoppedRunMode(Player player) {
        return Optional.ofNullable(stoppedRuns.get(player.getUniqueId())).map(Speedrun::getGameMode);
    }

    /** The mode a mode-less {@code /srp <action>} means: the player's run, their stopped run, or the lobby. */
    public GameMode shortcutMode(Player player) {
        return getActiveRun(player).map(Speedrun::getGameMode)
                .or(() -> stoppedRunMode(player))
                .orElseGet(() -> lobbyMode(player));
    }

    private void shelve(Speedrun run, Player by) {
        run.getGameMode().getManager().hold(run);
        run.setStopped(true);
        run.getSpeedrunners().forEach(runner -> {
            stoppedRuns.put(runner.getUuid(), run);
            runRegistry.removeRun(runner.getUuid());
        });
        if (runRegistry.getAllRuns().isEmpty()) afkManager.stopAfkChecker();

        Location lobby = lobbySpawn();
        TextComponent message = stoppedMessage(ChatColor.GRAY + by.getName() + ChatColor.YELLOW + " stopped the run. It's saved: ");
        run.getSpeedrunners().forEach(runner -> {
            if (!runner.isOnline()) {
                runner.detach();
                return;
            }
            Player player = runner.getPlayer();
            runner.unfreeze();
            runner.setSnapshot(RunSnapshot.capture(player, player.getLocation()));
            runner.detach();
            player.leaveVehicle();
            player.teleport(lobby);
            player.resetTitle();
            LobbyKit.apply(player);
            player.spigot().sendMessage(message);
        });
        saveRuns();
    }

    private void unshelve(Speedrun run, Player by) {
        run.getSpeedrunners().forEach(runner -> stoppedRuns.remove(runner.getUuid()));
        run.setStopped(false);
        registerRun(run);
        run.getSpeedrunners().forEach(runner -> {
            Player player = Bukkit.getPlayer(runner.getUuid());
            if (player != null) run.getGameMode().getManager().rejoin(run, player);
        });
        run.getOnlinePlayers().forEach(player -> player.sendMessage(ChatColor.GRAY + by.getName() + ChatColor.YELLOW
                + " brought the run back. It's paused: /srp resume when everyone is ready."));
        saveRuns();
    }

    private void discardStopped(Speedrun run, CommandSender by, String reason) {
        run.getSpeedrunners().forEach(runner -> {
            stoppedRuns.remove(runner.getUuid());
            runner.setSnapshot(null);
            Player player = Bukkit.getPlayer(runner.getUuid());
            if (player != null) {
                runner.rebind(player);
                runner.unfreeze();
            }
        });
        run.setStopped(false);
        abortRun(run, by, reason);
    }

    private static TextComponent stoppedMessage(String text) {
        TextComponent message = new TextComponent(text);
        message.addExtra(button(ChatColor.GREEN + "[Resume]", "/srp resume"));
        message.addExtra(" ");
        message.addExtra(button(ChatColor.RED + "[Surrender]", "/srp surrender"));
        return message;
    }

    private static TextComponent button(String label, String command) {
        TextComponent button = new TextComponent(label);
        button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(command).create()));
        return button;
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
        return runRegistry.getAllPlayersInRuns().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    /**
     * Returns a list of all {@link Player}s currently participating in a given active run.
     *
     * @return list of players
     */
    public List<Player> getAllPlayersInRun(Speedrun run) {
        return runRegistry.getAllPlayersInRun(run).stream()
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
    public Optional<Speedrunner> getSpeedrunner(Player player) {
        return getActiveRun(player).flatMap(run -> run.getSpeedrunners().stream()
                .filter(runner -> runner.getUuid().equals(player.getUniqueId()))
                .findFirst());
    }

    /**
     * Get the speedrunner responsible for throwing an eye of ender in a given world
     */
    public Optional<Speedrunner> getEyeThrower(EnderSignal enderSignal) {
        return getActiveRun(enderSignal.getWorld())
                .map(Speedrun::getSpeedrunners)
                .stream()
                .flatMap(List::stream)
                .filter(sr -> sr.getEyeThrows().find(enderSignal.getUniqueId()).isPresent())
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
        getSpeedrunner(player).ifPresent(runner -> {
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
        getSpeedrunner(player).ifPresent(runner -> {
            if (runner.isFrozen()) {
                event.setCancelled(true);
            }
            afkManager.updateActivity(player);
        });
    }

    /**
     * Handles player quit events. A solo or coop run in progress keeps the player's place and pauses;
     * other runs are told the player left.
     *
     * @param player the player who quit
     */
    public void handlePlayerQuit(Player player) {
        Optional<Speedrun> run = getActiveRun(player);
        if (run.isPresent() && holdsPlace(run.get())) {
            run.get().getGameMode().getManager().holdPlace(run.get(), player);
            saveRuns();
            return;
        }
        run.ifPresent(r -> r.onPlayerLeave(player));
        coopManager.handleQuit(player);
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
        boolean stopped = stoppedRuns.containsKey(uuid);
        if (!inRunWorld && (stopped || !PlayerStateStore.getInstance().hasPending(uuid))) return;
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
        Optional<Speedrun> run = getActiveRun(player);
        if (run.isPresent()) {
            if (holdsPlace(run.get())) run.get().getGameMode().getManager().rejoin(run.get(), player);
            else getSpeedrunner(player).ifPresent(runner -> runner.rebind(player));
            return;
        }
        Location left = joinLocations.remove(player.getUniqueId());
        if (isRunWorld(player.getWorld())) player.teleport(lobbySpawn());

        boolean practicing = practiceManager.handleJoin(player);
        Speedrun stopped = stoppedRuns.get(player.getUniqueId());
        if (stopped != null) {
            stopped.getSpeedrunner(player.getUniqueId()).filter(runner -> runner.getSnapshot() == null).ifPresent(runner -> {
                runner.setSnapshot(RunSnapshot.capture(player, left != null ? left : player.getLocation()));
                saveRuns();
            });
            if (!practicing) LobbyKit.apply(player);
            player.spigot().sendMessage(stoppedMessage(ChatColor.YELLOW + "Your run is stopped and saved: "));
            return;
        }
        if (practicing) return;
        if (!PlayerStateStore.getInstance().restorePending(player)) LobbyKit.apply(player);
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
        runRegistry.removeRun(player.getUniqueId());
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
        return getSpeedrunner(player).map(Speedrunner::isFrozen).orElse(false);
    }

    /**
     * Pauses or resumes the player's run. Resuming a stopped run brings back everyone in it who is online, paused.
     *
     * @param player the player asking
     * @param pause  {@code true} to pause, {@code false} to resume
     */
    public void pauseRun(Player player, boolean pause) {
        Optional<Speedrun> found = getActiveRun(player);
        if (found.isEmpty()) {
            Speedrun stopped = stoppedRuns.get(player.getUniqueId());
            if (stopped != null && !pause) unshelve(stopped, player);
            else player.sendMessage(ChatColor.RED + (stopped != null ? "Your run is stopped. " + RESUME_OR_SURRENDER
                    : "You are not in a speedrun!"));
            return;
        }
        Speedrun run = found.get();
        if (!run.getGameMode().getActions().contains(Action.PAUSE)) {
            player.sendMessage(ChatColor.RED + "This kind of run cannot be paused.");
            return;
        }
        if (pause) run.getGameMode().getManager().pause(run, player);
        else run.getGameMode().getManager().resume(run, player);
    }

    /**
     * Sets, removes, clears or lists the waypoints everyone in the player's run sees in their sidebar.
     *
     * @param player the player asking
     * @param input  a name to set at the player's position, "remove name", "clear", or empty to list
     */
    public void handleWaypoint(Player player, String input) {
        Optional<Speedrun> found = getActiveRun(player).filter(Speedrun::isInProgress);
        if (found.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Waypoints can only be set during a run.");
            return;
        }
        Speedrun run = found.get();
        Map<String, Location> waypoints = run.getWaypoints();
        String text = ChatColor.stripColor(input == null ? "" : input).trim();
        String[] words = text.split("\\s+", 2);
        String verb = words[0].toLowerCase(Locale.ROOT);

        if (text.isEmpty()) {
            if (waypoints.isEmpty()) {
                player.sendMessage(ChatColor.YELLOW + "No waypoints yet. Set one with /srp "
                        + run.getGameMode().name().toLowerCase(Locale.ROOT) + " wp <name>.");
            }
            waypoints.forEach((name, location) -> player.sendMessage(ChatColor.GOLD + "◆ " + name + " "
                    + ChatColor.GRAY + Bearing.coordinates(location)));
            return;
        }
        if (text.equalsIgnoreCase("clear")) {
            waypoints.clear();
            announceWaypoint(run, player, ChatColor.YELLOW + "cleared all waypoints");
            return;
        }
        if (words.length == 2 && (verb.equals("remove") || verb.equals("delete"))) {
            Optional<String> name = findWaypoint(waypoints, words[1]);
            if (name.isEmpty()) {
                player.sendMessage(ChatColor.RED + "No waypoint named " + words[1] + ".");
                return;
            }
            waypoints.remove(name.get());
            announceWaypoint(run, player, ChatColor.YELLOW + "removed " + ChatColor.GOLD + name.get());
            return;
        }

        String name = text.length() > MAX_WAYPOINT_NAME ? text.substring(0, MAX_WAYPOINT_NAME) : text;
        Optional<String> existing = findWaypoint(waypoints, name);
        if (existing.isEmpty() && waypoints.size() >= MAX_WAYPOINTS) {
            player.sendMessage(ChatColor.RED + "A run can have " + MAX_WAYPOINTS + " waypoints. Remove one with /srp "
                    + run.getGameMode().name().toLowerCase(Locale.ROOT) + " wp remove <name>.");
            return;
        }
        Location location = player.getLocation();
        waypoints.put(existing.orElse(name), location);
        announceWaypoint(run, player, ChatColor.YELLOW + (existing.isPresent() ? "moved " : "set ") + ChatColor.GOLD
                + existing.orElse(name) + ChatColor.GRAY + " at " + Bearing.coordinates(location));
    }

    private static Optional<String> findWaypoint(Map<String, Location> waypoints, String name) {
        return waypoints.keySet().stream().filter(key -> key.equalsIgnoreCase(name.trim())).findFirst();
    }

    private void announceWaypoint(Speedrun run, Player by, String what) {
        String message = ChatColor.GOLD + "[Waypoint] " + ChatColor.WHITE + by.getName() + " " + what;
        run.getOnlinePlayers().forEach(player -> {
            player.sendMessage(message);
            if (!player.equals(by)) player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.2f);
        });
    }

    /** The player's chosen sidebar view, {@link SidebarView#FULL} until they pick one. */
    public SidebarView getSidebarView(Player player) {
        return sidebarViews.getOrDefault(player.getUniqueId(), SidebarView.FULL);
    }

    /**
     * Sets the player's sidebar view, kept until the server restarts.
     *
     * @param player   the player
     * @param view     the view to show, or {@code null} to switch to the next one
     * @param gameMode the game mode the command was run for, used in the reply
     */
    public void setSidebarView(Player player, SidebarView view, GameMode gameMode) {
        SidebarView chosen = view != null ? view : getSidebarView(player).next();
        sidebarViews.put(player.getUniqueId(), chosen);
        player.sendMessage(ChatColor.YELLOW + "Sidebar: " + ChatColor.WHITE + chosen.describe()
                + ChatColor.GRAY + ". /srp view to switch.");
    }

    /**
     * The coop party the player is in, members included.
     *
     * @param player the player
     * @return the party's member UUIDs, if any
     */
    public Optional<List<UUID>> partyOf(Player player) {
        return coopManager.partyOf(player);
    }

    /** Restores a party saved with a practice set, unless its players joined other parties. */
    public void restoreParty(UUID leader, Collection<UUID> members) {
        coopManager.restoreParty(leader, members);
    }

    /**
     * The mode a mode-less command means for a player outside a run: coop in a party, otherwise solo.
     *
     * @param player the player
     * @return the game mode
     */
    public GameMode lobbyMode(Player player) {
        return coopManager.partyOf(player).isPresent() ? GameMode.COOP : GameMode.SOLO;
    }

    /**
     * Keeps mobs in a newly loaded chunk of a run world in step with whether the run is frozen.
     *
     * @param chunk the chunk
     */
    public void handleChunkLoad(Chunk chunk) {
        if (worldManager.getWorldOwnerUUID(chunk.getWorld()).isEmpty()) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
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
        return getActiveRun(world).map(run -> run.getState() == Speedrun.State.PAUSED
                || run.getState() == Speedrun.State.COUNTDOWN).orElse(false);
    }

    /**
     * Shows the PB and best segments of the group the player is running with.
     *
     * @param player   the player asking
     * @param gameMode the game mode the command was run for
     */
    public void sendPersonalBest(Player player, GameMode gameMode) {
        String key = getActiveRun(player).flatMap(splitManager::groupKeyOf).orElseGet(() -> gameMode == GameMode.COOP
                ? coopManager.partyOf(player).map(SplitManager::groupKey).orElse("")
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
        Optional<Speedrunner> runner = getSpeedrunner(event.getPlayer());
        if (runner.isPresent()) {
            getActiveRun(event.getPlayer()).ifPresent(run -> run.onPlayerRespawn(runner.get(), event));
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
                        .filter(player -> getActiveRun(player).map(run -> run.getState() != Speedrun.State.PAUSED).orElse(true))
                        .collect(Collectors.toList()),
                player -> getActiveRun(player).ifPresent(run -> {
                    if (holdsPlace(run)) {
                        run.getGameMode().getManager().pause(run, player.getName() + " has been idle, so the run is paused.");
                    } else {
                        abortRun(run, null, "AFK");
                    }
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
        Optional<Speedrunner> speedrunner = getSpeedrunner(player);
        if (speedrunner.isPresent()) triangulationManager.resetTriangulation(speedrunner.get());
        else practiceManager.resetTriangulation(player);
    }

    /** The stronghold the player last triangulated in their current run, or else in their practice worlds. */
    public Optional<TriangulationResult> getStronghold(Player player) {
        Optional<Speedrunner> speedrunner = getSpeedrunner(player);
        if (speedrunner.isPresent()) return speedrunner.get().getEyeThrows().getStronghold();
        return practiceManager.getStronghold(player);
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
    public void sendHelpMessage(CommandSender sender, GameMode mode) {
        ChatColor green = ChatColor.GREEN;
        ChatColor yellow = ChatColor.YELLOW;
        ChatColor white = ChatColor.WHITE;

        sender.sendMessage(green + "===== SpeedRunPlus Help =====");
        if (mode == null) {
            sender.sendMessage(yellow + "/srp start [seed type]" + white + " - Start a run: coop if you're in a party, otherwise solo");
            sender.sendMessage(yellow + "/srp pause" + white + ", " + yellow + "/srp resume" + white + " - Pause the clock and freeze the world");
            sender.sendMessage(yellow + "/srp wp <name>" + white + " - Mark your spot (" + yellow + "wp remove <name>" + white + ", "
                    + yellow + "wp clear" + white + ", or " + yellow + "wp" + white + " to list)");
            sender.sendMessage(yellow + "/srp view [view]" + white + " - Switch your sidebar; with no view, cycles");
            sender.sendMessage(yellow + "/srp here [note]" + white + " - Share your coordinates with your team");
            sender.sendMessage(yellow + "/srp stop" + white + " - Save the run for later and send everyone to the lobby; "
                    + yellow + "/srp resume" + white + " brings you all back, paused");
            sender.sendMessage(yellow + "/srp surrender" + white + " - End the run for good");
            sender.sendMessage(yellow + "/srp pb" + white + ", " + yellow + "/srp reset" + white + ", "
                    + yellow + "/srp leave" + white + " - Use whichever mode you're in");
            sender.sendMessage(yellow + "/srp coop request <player>" + white + ", " + yellow + "accept" + white + ", " + yellow + "decline"
                    + white + " - Build a coop party");
            sender.sendMessage(yellow + "/srp practice [solo]" + white + " - Go to your party's own practice worlds, built on first use; your party comes along");
            sender.sendMessage(yellow + "/srp practice tp <place> [no-kit] [solo]" + white + " - Take your party near a fresh structure, with kits and timers ("
                    + yellow + "tp bastion treasure" + white + ", " + yellow + "tp stronghold inside" + white + ", "
                    + yellow + "tp stronghold hunt" + white + ", " + yellow + "tp stronghold blind" + white + ")");
            sender.sendMessage(yellow + "/srp practice retry [solo]" + white + ", " + yellow + "kit <kit>" + white + ", " + yellow + "bring" + white + ", "
                    + yellow + "pb" + white + ", " + yellow + "leave" + white + " - Back to the last start, and the rest");
            sender.sendMessage(yellow + "/srp practice rebuild [seed]" + white + " - New practice worlds for your party; "
                    + yellow + "rebuild cancel" + white + " stops a countdown, " + yellow + "info" + white + " shows the seed and slots");
            sender.sendMessage(yellow + "/srp parkour quit" + white + " - Leave the lobby parkour; right-click any lobby sign to use it");
            sender.sendMessage(yellow + "/srp solo" + white + ", " + yellow + "/srp coop" + white + ", "
                    + yellow + "/srp battle" + white + " - Show one mode's full commands");
        }
        if (mode == GameMode.SOLO) {
            sender.sendMessage(yellow + "/srp solo start [seed type]" + white + " - Start a solo speedrun");
            sender.sendMessage(yellow + "/srp solo reset" + white + " - Reset your solo speedrun");
            sender.sendMessage(yellow + "/srp solo stop" + white + " - Save your run for later and go to the lobby");
            sender.sendMessage(yellow + "/srp solo surrender" + white + " - End your run for good");
            sender.sendMessage(yellow + "/srp solo pb" + white + " - Show your PB and best segments");
            sender.sendMessage(yellow + "/srp solo view [view]" + white + " - Switch your sidebar; with no view, cycles");
            sender.sendMessage(yellow + "/srp solo pause" + white + ", " + yellow + "/srp solo resume" + white + " - Pause the clock and freeze the world");
            sender.sendMessage(yellow + "/srp solo wp <name>" + white + " - Mark your spot in your sidebar");
            sender.sendMessage(yellow + "/srp solo wp remove <name>" + white + ", " + yellow + "wp clear" + white + ", " + yellow + "wp" + white + " - Remove, clear, or list waypoints");
        }
        if (mode == GameMode.BATTLE) {
            sender.sendMessage(yellow + "/srp battle request <player>" + white + " - Challenge a player to a battle");
            sender.sendMessage(yellow + "/srp battle accept" + white + " - Accept a request to battle");
            sender.sendMessage(yellow + "/srp battle decline" + white + " - Decline a request to battle");
            sender.sendMessage(yellow + "/srp battle surrender" + white + " (or " + yellow + "stop" + white + ") - Surrender the battle speedrun");
        }
        if (mode == GameMode.COOP) {
            sender.sendMessage(yellow + "/srp coop request <player>" + white + " - Invite a player to your coop party");
            sender.sendMessage(yellow + "/srp coop accept" + white + " - Join the party that invited you");
            sender.sendMessage(yellow + "/srp coop decline" + white + " - Decline a party invite");
            sender.sendMessage(yellow + "/srp coop start [seed type]" + white + " - Start a run for your whole party (leader)");
            sender.sendMessage(yellow + "/srp coop leave" + white + " - Leave your party (leader disbands it); mid-run, quit the run");
            sender.sendMessage(yellow + "/srp coop stop" + white + " - Save the run for later and send everyone to the lobby");
            sender.sendMessage(yellow + "/srp coop surrender" + white + " - End the run for good, for everyone");
            sender.sendMessage(yellow + "/srp coop pb" + white + " - Show your party's PB and best segments");
            sender.sendMessage(yellow + "/srp coop here [note]" + white + " - Share your coordinates with your team");
            sender.sendMessage(yellow + "/srp coop view [view]" + white + " - Switch your sidebar; with no view, cycles");
            sender.sendMessage(yellow + "/srp coop pause" + white + ", " + yellow + "/srp coop resume" + white + " - Pause the clock and freeze the world");
            sender.sendMessage(yellow + "/srp coop wp <name>" + white + " - Mark your spot in everyone's sidebar");
            sender.sendMessage(yellow + "/srp coop wp remove <name>" + white + ", " + yellow + "wp clear" + white + ", " + yellow + "wp" + white + " - Remove, clear, or list waypoints");
            sender.sendMessage(white + "Disconnecting mid-run keeps your spot and pauses the run; rejoin to pick up where you left off.");
        }
        if (mode == null) {
            sender.sendMessage(white + "Disconnecting mid-run keeps your spot and pauses the run; rejoin to pick up where you left off.");
        }
        if (mode != GameMode.BATTLE) {
            sender.sendMessage(white + "Seed types: village, temple, shipwreck, ruined_portal, mapless, random (any of those), "
                    + "or unfiltered (a plain random seed). With no type, one of the five is picked by weight. "
                    + "Add op for a stricter filter, e.g. start village op: the bastion is within 32 blocks instead of 96, "
                    + "and the fortress within 112 of it instead of 256. Mapless op also brings spawn and a ravine closer "
                    + "and guarantees 2 TNT; shipwreck op brings the ravine closer. ruined_portal has no op version.");
            sender.sendMessage(white + "Sidebar views: full, compact (last and next split), coords (teammates and waypoints), "
                    + "timer, off.");
        }
        sender.sendMessage(green + "===========================");
    }

    /**
     * Send an admin help message to the given {@link CommandSender}
     *
     * @param sender the {@link CommandSender} to send admin command help
     */
    public void sendAdminHelpMessage(CommandSender sender) {
        ChatColor red = ChatColor.RED;
        ChatColor white = ChatColor.WHITE;

        sender.sendMessage(red + "===== SpeedRunPlus Help =====");
        sender.sendMessage(red + "/srp admin help" + white + " - Show this help message");
        sender.sendMessage("");
        sender.sendMessage(red + "/srp admin stop" + white + " - Stop all speedruns");
        sender.sendMessage(red + "/srp admin stop <player>" + white + " - Stop another player's speedrun");
        sender.sendMessage("");
        sender.sendMessage(red + "/srp admin podium <load|unload>" + white + " - Load/Unload the podium");
        sender.sendMessage("");
        sender.sendMessage(red + "/srp admin seed <type> <amount>" + white + " - Add new filtered seeds");
        sender.sendMessage("");
        sender.sendMessage(red + "/srp admin practice list" + white + " - List practice world sets and load slots");
        sender.sendMessage(red + "/srp admin practice unload <id>" + white + " - Save and unload a set");
        sender.sendMessage(red + "/srp admin practice delete <id>" + white + " - Delete a set's worlds");
        sender.sendMessage("");
        sender.sendMessage(red + "/srp admin hub rebuild" + white + " - Clear and rebuild the lobby hub around the lobby spawn");
        sender.sendMessage(red + "===========================");
    }
}
