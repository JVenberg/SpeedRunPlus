package com.fx.srp.listeners;

import com.fx.srp.managers.GameManager;
import lombok.AllArgsConstructor;
import org.bukkit.entity.Entity;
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
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.spigotmc.event.player.PlayerSpawnLocationEvent;

/**
 * Listens for player-related events and delegates handling to {@link GameManager}.
 *
 * <p>This listener captures events relevant to SRP gameplay, including movement,
 * interaction, respawn, and quit events.</p>
 */
@AllArgsConstructor
@SuppressWarnings("unused")
public class PlayerEventListener implements Listener {

    private final GameManager gameManager;

    /**
     * Handles {@link PlayerMoveEvent}.
     *
     * @param event the movement event triggered by a player
     */
    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        gameManager.handlePlayerMove(event.getPlayer(), event);
    }

    /**
     * Handles {@link PlayerInteractEvent}.
     *
     * @param event the interaction event triggered by a player
     */
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        gameManager.handlePlayerInteract(event.getPlayer(), event);
    }

    /**
     * Handles {@link PlayerRespawnEvent}.
     *
     * @param event the respawn event triggered for a player
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        gameManager.handlePlayerRespawn(event);
    }

    /**
     * Handles {@link PlayerQuitEvent}.
     *
     * @param event the quit event triggered when a player leaves the server
     */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        gameManager.handlePlayerJoin(event.getPlayer());
    }

    @EventHandler
    public void onSpawnLocation(PlayerSpawnLocationEvent event) {
        gameManager.handleSpawnLocation(event);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        gameManager.handlePlayerQuit(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        gameManager.handlePlayerDeath(event);
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        gameManager.handleAdvancement(event.getPlayer(), event.getAdvancement());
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
        if (isFrozen(event.getTarget())) event.setCancelled(true);
    }

    private boolean isFrozen(Entity entity) {
        return entity instanceof Player && gameManager.isFrozen((Player) entity);
    }
}

