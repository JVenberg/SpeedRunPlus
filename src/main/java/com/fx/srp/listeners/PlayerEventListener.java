package com.fx.srp.listeners;

import com.fx.srp.Game;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.run.Run;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Optional;

/** Freezes runners in countdowns and pauses, and handles their deaths, respawns and advancements. */
public final class PlayerEventListener implements Listener {

    private final Game game;

    public PlayerEventListener(Game game) {
        this.game = game;
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        game.runs().runner(event.getPlayer()).ifPresent(runner -> {
            if (runner.isFrozen()) {
                event.setTo(event.getFrom());
                event.setCancelled(true);
            }
            game.afk().updateActivity(event.getPlayer());
        });
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        game.runs().runner(event.getPlayer()).ifPresent(runner -> {
            if (runner.isFrozen()) event.setCancelled(true);
            game.afk().updateActivity(event.getPlayer());
        });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Optional<Speedrunner> runner = game.runs().runner(event.getPlayer());
        if (runner.isPresent()) {
            event.setRespawnLocation(Run.respawnPoint(runner.get(), event.getRespawnLocation()));
        } else if (!game.practice().handleRespawn(event)) {
            event.setRespawnLocation(LobbyKit.spawn());
        }
    }

    // Outside runs, deaths keep everything, so the lobby does not fill with dropped guides
    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        if (game.runs().isActive(event.getEntity())) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        Player player = event.getPlayer();
        game.runs().active(player).ifPresent(run ->
                game.splits().handleAdvancement(run, player, event.getAdvancement()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (isFrozen(event.getDamager())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (isFrozen(event.getWhoClicked())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (isFrozen(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (isFrozen(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        LivingEntity target = event.getTarget();
        if (target != null && isFrozen(target)) event.setCancelled(true);
    }

    private boolean isFrozen(Entity entity) {
        return entity instanceof Player
                && game.runs().runner((Player) entity).map(Speedrunner::isFrozen).orElse(false);
    }
}
