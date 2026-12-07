package com.fx.srp.listeners;

import com.fx.srp.Game;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.managers.util.PlayerStateStore;
import com.fx.srp.model.player.RunSnapshot;
import com.fx.srp.run.Run;
import com.fx.srp.run.Runs;
import com.fx.srp.run.Shelf;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.spigotmc.event.player.PlayerSpawnLocationEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Returns joining players to their run or the lobby, and holds leavers' places. */
public final class ConnectionListener implements Listener {

    private final Game game;
    // Where members of a stopped run logged in, before being sent to the lobby
    private final Map<UUID, Location> joinLocations = new HashMap<>();

    public ConnectionListener(Game game) {
        this.game = game;
    }

    /** Joiners in a run world, or whose run ended, spawn in the lobby. */
    @EventHandler
    public void onSpawnLocation(PlayerSpawnLocationEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        Runs runs = game.runs();
        if (runs.isActive(player)) return;
        game.practice().handleSpawnLocation(event);
        Location spawn = event.getSpawnLocation();
        boolean inRunWorld = isRunWorld(spawn.getWorld());
        boolean stopped = runs.isStopped(uuid);
        if (!inRunWorld && (stopped || !PlayerStateStore.isMarked(uuid))) return;
        if (inRunWorld && stopped) joinLocations.put(uuid, spawn);
        event.setSpawnLocation(LobbyKit.spawn());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Optional<Run> run = game.runs().active(player);
        if (run.isPresent()) {
            rejoin(run.get(), player);
            return;
        }
        Location left = joinLocations.remove(player.getUniqueId());
        if (isRunWorld(player.getWorld())) player.teleport(LobbyKit.spawn());
        boolean practicing = game.practice().handleJoin(player);
        Optional<Run> stopped = game.runs().stopped(player.getUniqueId());
        if (stopped.isPresent()) {
            keepState(stopped.get(), player, left != null ? left : player.getLocation());
            if (!practicing) LobbyKit.apply(player);
            player.spigot().sendMessage(Shelf.stoppedMessage(ChatColor.YELLOW + "Your run is stopped and saved: "));
        } else if (!practicing && !PlayerStateStore.restorePending(player)) {
            LobbyKit.apply(player);
        }
    }

    /** Solo and coop runs hold a leaver's place; other runs go on without them. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Optional<Run> run = game.runs().active(player);
        if (run.isPresent() && run.get().holdsPlace()) {
            game.pause().holdPlace(run.get(), player);
            game.runs().save();
            return;
        }
        run.ifPresent(found -> game.pause().leave(found, player));
        game.parties().quit(player);
    }

    private void rejoin(Run run, Player player) {
        if (run.holdsPlace()) game.pause().rejoin(run, player);
        else run.getRunner(player.getUniqueId()).ifPresent(runner -> runner.rebind(player));
    }

    // Members offline when their run stopped have their state saved at their next join
    private void keepState(Run stopped, Player player, Location at) {
        stopped.getRunner(player.getUniqueId()).filter(runner -> runner.getSnapshot() == null).ifPresent(runner -> {
            runner.setSnapshot(RunSnapshot.capture(player, at));
            game.runs().save();
        });
    }

    private boolean isRunWorld(World world) {
        return world != null && game.worlds().getWorldOwnerUUID(world).isPresent();
    }
}
