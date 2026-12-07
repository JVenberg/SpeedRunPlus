package com.fx.srp.listeners;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.fx.srp.Game;
import com.fx.srp.config.Settings;
import com.fx.srp.core.Phase;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.run.Run;
import org.bukkit.Location;
import org.bukkit.entity.EnderSignal;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;

import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Records the eyes of ender players throw, for assisted triangulation in runs and practice. */
public final class EyeListener implements Listener {

    private final Game game;

    public EyeListener(Game game) {
        this.game = game;
    }

    /** Records an eye thrown in a runner's overworld, or in the practice grounds. */
    @EventHandler
    public void onEyeThrow(EntitySpawnEvent event) {
        if (!(event.getEntity() instanceof EnderSignal) || !game.settings().assistedTriangulation) return;
        EnderSignal eye = (EnderSignal) event.getEntity();
        Location from = eye.getLocation();
        // The thrower is the nearest player within a block of where the eye appears
        Optional<Player> thrower = from.getNearbyPlayers(1).stream()
                .min(Comparator.comparingDouble(player -> player.getLocation().distance(from)));
        if (thrower.isEmpty()) return;
        Player player = thrower.get();
        Optional<Run> run = game.runs().active(player);
        if (run.isEmpty()) {
            game.practice().handleEyeThrow(player, eye);
            return;
        }
        if (run.get().getPhase() != Phase.RUNNING) return;
        run.get().getRunner(player.getUniqueId())
                .filter(runner -> runner.getWorldSet().getOverworld().getName().equals(eye.getWorld().getName()))
                .ifPresent(runner -> game.triangulation().addThrow(player, runner.getEyeThrows(), eye));
    }

    /** Gives probabilistic triangulation where the thrower stood and looked when their eye broke or dropped. */
    @EventHandler
    public void onEyeRemoved(EntityRemoveFromWorldEvent event) {
        if (!(event.getEntity() instanceof EnderSignal) || !readsThrower()) return;
        EnderSignal eye = (EnderSignal) event.getEntity();
        Optional<Speedrunner> thrower = throwerOf(eye);
        if (thrower.isEmpty()) {
            game.practice().handleEyeRemoved(eye);
            return;
        }
        Speedrunner runner = thrower.get();
        runner.getEyeThrows().stream().filter(thrown -> thrown.getUuid().equals(eye.getUniqueId())).findFirst()
                .ifPresent(thrown -> {
                    Player player = runner.getPlayer();
                    thrown.setPlayerPosition(player.getLocation());
                    thrown.setPlayerViewDirection(player.getEyeLocation().getDirection().setY(0).normalize());
                    game.triangulation().tryTriangulation(runner);
                });
    }

    // Deterministic triangulation needs only the eyes' flights
    private boolean readsThrower() {
        Settings settings = game.settings();
        return settings.assistedTriangulation
                && !"DETERMINISTIC".equals(settings.triangulationStrategy.toUpperCase(Locale.ROOT));
    }

    private Optional<Speedrunner> throwerOf(EnderSignal eye) {
        UUID id = eye.getUniqueId();
        return game.runs().inWorld(eye.getWorld()).stream().flatMap(run -> run.getRunners().stream())
                .filter(runner -> runner.getEyeThrows().stream().anyMatch(thrown -> thrown.getUuid().equals(id)))
                .findFirst();
    }
}
