package com.fx.srp.listeners;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.fx.srp.config.ConfigHandler;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.WorldFreezer;
import com.fx.srp.model.EyeThrow;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.run.Speedrun;
import lombok.AllArgsConstructor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.EnderSignal;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.ChunkLoadEvent;

import java.util.Optional;
import java.util.Locale;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Set;

/**
 * Listens for world-related events relevant to SRP gameplay and delegates
 * handling to {@link GameManager}.
 *
 * <p>This listener currently handles events such as entity deaths, specifically
 * the Ender Dragon, to determine if a speedrun has been completed.</p>
 */
@AllArgsConstructor
@SuppressWarnings("unused")
public class WorldEventListener implements Listener {

    private final GameManager gameManager;

    private final ConfigHandler configHandler = ConfigHandler.getInstance();

    private static final Set<SpawnReason> BLOCKED_WHILE_PAUSED = EnumSet.of(SpawnReason.NATURAL, SpawnReason.SPAWNER,
            SpawnReason.PATROL, SpawnReason.RAID, SpawnReason.REINFORCEMENTS, SpawnReason.VILLAGE_DEFENSE, SpawnReason.TRAP,
            SpawnReason.JOCKEY, SpawnReason.MOUNT, SpawnReason.NETHER_PORTAL, SpawnReason.LIGHTNING);

    /**
     * Handles {@link PlayerTeleportEvent} for determining when a run is completed.
     *
     * <p>This ensures that teleport events in the end fountain triggers run completion</p>
     *
     * @param event the player teleport event triggered in the speedrun end world
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        World world = event.getFrom().getWorld();
        Block sourceBlock = event.getFrom().getBlock();

        // Ensure the event was in the speedrun end world
        Optional<Speedrunner> runner = gameManager.getSpeedrunner(player);
        if (runner.isEmpty() || !runner.get().getWorldSet().getEnd().getName().equals(world.getName())) return;

        // Ensure the event was fired from the end portal
        if (!sourceBlock.getType().equals(Material.END_PORTAL)) return;

        // Cancel the teleport event
        event.setCancelled(true);

        // Determine which run this player participates in
        Optional<Speedrun> run = gameManager.getActiveRun(player);
        if (run.isEmpty()) return; // Not in a speedrun

        Speedrun speedrun = run.get();

        // Only process if the run is actually running
        if (speedrun.getState() != Speedrun.State.RUNNING) return;

        gameManager.completeRun(speedrun, player);
    }

    /**
     * Handles {@link EntitySpawnEvent} of ender eye spawns, tracking their context for assisted triangulation.
     *
     * <p>Ensures that when an ender signal is spawned in the speedrun overworld, its context is tracked. </p>
     * <p>Triggers assisted triangulation if enabled. </p>
     *
     * @param event the ender signal spawn event triggered by an ender eye throw in the speedrun overworld
     */
    @EventHandler
    public void onEyeThrow(EntitySpawnEvent event) {
        // Ensure the event is caused by an ender signal spawning
        if (!(event.getEntity() instanceof EnderSignal)) return;

        // Only if assisted triangulation is enabled
        if (!configHandler.isAssistedTriangulation()) return;

        // Ender signal info and flight data
        EnderSignal eye = (EnderSignal) event.getEntity();
        Location spawnLocation = eye.getLocation();
        Location targetLocation = eye.getTargetLocation();

        // Infer the responsible player by finding the nearest player (within 1 block) to the EnderSignal spawn
        Player player = spawnLocation.getNearbyPlayers(1).stream()
                .min(Comparator.comparingDouble(p -> p.getLocation().distance(spawnLocation)))
                .orElse(null);

        // Ensure that the responsible player could be inferred
        if (player == null) return;

        // Determine which run this player participates in
        Optional<Speedrun> run = gameManager.getActiveRun(player);
        if (run.isEmpty()) {
            gameManager.getPracticeManager().handleEyeThrow(player, eye);
            return;
        }

        Speedrun speedrun = run.get();

        // Only process if the run is actually running
        if (speedrun.getState() != Speedrun.State.RUNNING) return;

        // Ensure the speedrunner is present
        Optional<Speedrunner> runner = gameManager.getSpeedrunner(player);
        if (runner.isEmpty()) return;

        Speedrunner speedrunner = runner.get();

        // Ensure the event was in their speedrun overworld
        World world = eye.getWorld();
        if (!speedrunner.getWorldSet().getOverworld().getName().equals(world.getName())) return;

        // Build eye throw
        EyeThrow eyeThrow = new EyeThrow(
                eye.getUniqueId(),
                player,
                spawnLocation,
                targetLocation,
                System.currentTimeMillis(),
                null,   // This is later set based on a different event if needed
                null,   // This is later set based on a different event if needed
                eye.getDropItem()
        );

        // Add it to the player's tracked eyes
        speedrunner.addEyeThrow(eyeThrow);

        // Send help message, if applicable
        gameManager.sendTriangulationHelpMessage(speedrunner);

        // Try triangulation (will only succeed if strategy + data allows it)
        gameManager.tryTriangulation(speedrunner);
    }

    /**
     * Handles {@link EntityRemoveFromWorldEvent} for assisted (PROBABILISTIC) triangulation.
     *
     * <p>Ensures that when an eye of ender breaks or drops in the speedrun overworld, triangulation is triggered. </p>
     *
     * @param event the eye of ender break event triggered by an ender eye throw in the speedrun overworld
     */
    @EventHandler
    public void playerBasedTriangulation(EntityRemoveFromWorldEvent event) {
        // Only on ender eyes
        if (!(event.getEntity() instanceof EnderSignal)) return;

        // Only if assisted triangulation is enabled and not a deterministic strategy
        String strategy = configHandler.getAssistedTriangulationStrategy().toUpperCase(Locale.ROOT);
        if (!configHandler.isAssistedTriangulation() || "DETERMINISTIC".equals(strategy)) return;

        // Get info on the eye that broke / dropped
        EnderSignal eye = (EnderSignal) event.getEntity();

        // Get the speedrunner responsible for throwing the eye
        Optional<Speedrunner> speedrunnerOpt = gameManager.getEyeThrower(eye);
        if (speedrunnerOpt.isEmpty()) {
            gameManager.getPracticeManager().handleEyeRemoved(eye);
            return;
        }

        Speedrunner speedrunner = speedrunnerOpt.get();

        // Find the speedrunner's EyeThrow corresponding to this EnderSignal
        Optional<EyeThrow> eyeThrowOpt = speedrunner.getEyeThrows().stream()
                .filter(et -> et.getUuid().equals(eye.getUniqueId()))
                .findFirst();
        if (eyeThrowOpt.isEmpty()) return;

        EyeThrow eyeThrow = eyeThrowOpt.get();

        // Get the player's position, add it to the EyeThrow
        eyeThrow.setPlayerPosition(speedrunner.getPlayer().getLocation());

        // Get the player's view direction, add it to the EyeThrow
        eyeThrow.setPlayerViewDirection(
                speedrunner.getPlayer().getEyeLocation()
                    .getDirection()
                    .setY(0)
                    .normalize()
        );

        // Try triangulation (will only succeed if strategy + data allows it)
        gameManager.tryTriangulation(speedrunner);
    }

    /**
     * Keeps mobs in chunks that load later in step with their run's pause state.
     *
     * @param event the chunk load event
     */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        gameManager.handleChunkLoad(event.getChunk());
    }

    /**
     * Blocks new mobs from appearing in a frozen run's worlds, and freezes any that still do.
     *
     * @param event the creature spawn event
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (!gameManager.isFrozenRunWorld(event.getLocation().getWorld())) return;
        if (BLOCKED_WHILE_PAUSED.contains(event.getSpawnReason())) {
            event.setCancelled(true);
            return;
        }
        WorldFreezer.setFrozen(event.getEntity(), true);
    }

    /**
     * Freezes any mob that enters a frozen run's world, such as one in a chunk that just finished loading.
     *
     * @param event the entity add event
     */
    @EventHandler
    public void onEntityAddToWorld(EntityAddToWorldEvent event) {
        if (event.getEntity() instanceof Mob && gameManager.isFrozenRunWorld(event.getEntity().getWorld())) {
            WorldFreezer.setFrozen(event.getEntity(), true);
        }
    }

    /**
     * Stops a creeper that was already swelling from exploding while its run is frozen.
     *
     * @param event the explosion prime event
     */
    @EventHandler(ignoreCancelled = true)
    public void onExplosionPrime(ExplosionPrimeEvent event) {
        if (event.getEntity() instanceof Creeper && gameManager.isFrozenRunWorld(event.getEntity().getWorld())) {
            event.setCancelled(true);
        }
    }
}
