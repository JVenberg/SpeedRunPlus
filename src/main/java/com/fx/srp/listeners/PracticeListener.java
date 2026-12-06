package com.fx.srp.listeners;

import com.fx.srp.managers.practice.PracticeManager;
import lombok.AllArgsConstructor;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;

/** Routes events that matter in the practice grounds to the {@link PracticeManager}. */
@AllArgsConstructor
@SuppressWarnings("unused")
public class PracticeListener implements Listener {

    private final PracticeManager practiceManager;

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        practiceManager.handleWorldChange(event.getPlayer(), event.getFrom());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        practiceManager.handleDeath(event.getEntity());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        practiceManager.handleQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        practiceManager.handleMove(event.getPlayer(), event.getTo());
    }

    @EventHandler
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        practiceManager.handleAdvancement(event.getPlayer(), event.getAdvancement());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortalCreate(PortalCreateEvent event) {
        practiceManager.handlePortalCreate(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player) {
            practiceManager.handleBlazeRod((Player) event.getEntity(), event.getItem().getItemStack().getType());
        }
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof EnderDragon) practiceManager.handleDragonDeath(event.getEntity().getWorld());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        practiceManager.handlePortal(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        practiceManager.handleTeleport(event);
    }
}
