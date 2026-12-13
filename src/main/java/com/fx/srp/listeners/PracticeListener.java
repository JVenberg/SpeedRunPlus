package com.fx.srp.listeners;

import com.fx.srp.managers.practice.PiedarWorld;
import com.fx.srp.managers.practice.PracticeManager;
import lombok.AllArgsConstructor;
import org.bukkit.Location;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.inventory.EquipmentSlot;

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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortalCreate(PortalCreateEvent event) {
        practiceManager.handlePortalCreate(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player) {
            practiceManager.handlePickup((Player) event.getEntity());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        Location at = event.getInventory().getLocation();
        if (at != null && event.getPlayer() instanceof Player) {
            practiceManager.handleChest((Player) event.getPlayer(), at.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRangeBreak(BlockBreakEvent event) {
        if (!PiedarWorld.isRange(event.getBlock().getWorld())) return;
        if (PiedarWorld.isBoard(event.getBlock())) {
            event.setCancelled(true);
            return;
        }
        event.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        practiceManager.handleChest(event.getPlayer(), event.getBlock());
    }

    @EventHandler
    public void onRangeSign(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.getClickedBlock() == null) return;
        Player player = event.getPlayer();
        if (practiceManager.getPiedar().handleSignClick(player, event.getClickedBlock())) event.setCancelled(true);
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
