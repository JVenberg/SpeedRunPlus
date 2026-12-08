package com.fx.srp.listeners;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.fx.srp.Game;
import com.fx.srp.core.Phase;
import com.fx.srp.managers.util.WorldFreezer;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.run.Run;
import com.fx.srp.util.Tasks;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldInitEvent;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/** Wins runs at the end's exit portal, freezes paused run worlds' mobs, skips spawn chunks. */
public final class WorldEventListener implements Listener {

    private static final Set<SpawnReason> BLOCKED_WHILE_PAUSED = EnumSet.of(SpawnReason.NATURAL, SpawnReason.SPAWNER,
            SpawnReason.PATROL, SpawnReason.RAID, SpawnReason.REINFORCEMENTS, SpawnReason.VILLAGE_DEFENSE,
            SpawnReason.TRAP, SpawnReason.JOCKEY, SpawnReason.MOUNT, SpawnReason.NETHER_PORTAL, SpawnReason.LIGHTNING);

    private final Game game;

    public WorldEventListener(Game game) {
        this.game = game;
    }

    /** A runner entering their end's exit portal wins the run, or takes a battle place. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        Player player = event.getPlayer();
        Optional<Speedrunner> runner = game.runs().runner(player);
        String from = event.getFrom().getWorld().getName();
        if (runner.isEmpty() || !runner.get().getWorldSet().getEnd().getName().equals(from)) return;
        if (event.getFrom().getBlock().getType() != Material.END_PORTAL) return;
        event.setCancelled(true);
        game.runs().active(player).filter(run -> run.getPhase() == Phase.RUNNING)
                .filter(run -> run.getStandings().isRacing(player.getUniqueId())).ifPresent(run -> win(run, player));
    }

    /** Run worlds keep no spawn chunks loaded, so their creation generates none. */
    @EventHandler
    public void onWorldInit(WorldInitEvent event) {
        if (game.worlds().isRunWorldName(event.getWorld().getName())) event.getWorld().setKeepSpawnInMemory(false);
    }

    /** Mobs in chunks that load later follow their run's pause. */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        if (!isRunWorld(chunk.getWorld())) return;
        Tasks.run(() -> {
            if (!chunk.isLoaded()) return;
            boolean frozen = isFrozenRunWorld(chunk.getWorld());
            Arrays.stream(chunk.getEntities()).forEach(entity -> WorldFreezer.setFrozen(entity, frozen));
        });
    }

    /** Frozen run worlds spawn no new mobs, and freeze any that still appear. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (!isFrozenRunWorld(event.getLocation().getWorld())) return;
        if (BLOCKED_WHILE_PAUSED.contains(event.getSpawnReason())) event.setCancelled(true);
        else WorldFreezer.setFrozen(event.getEntity(), true);
    }

    /** Freezes mobs entering a frozen run's world, such as a fresh chunk's mobs. */
    @EventHandler
    public void onEntityAddToWorld(EntityAddToWorldEvent event) {
        if (event.getEntity() instanceof Mob && isFrozenRunWorld(event.getEntity().getWorld())) {
            WorldFreezer.setFrozen(event.getEntity(), true);
        }
    }

    /** A creeper that was already swelling does not explode while its run is frozen. */
    @EventHandler(ignoreCancelled = true)
    public void onExplosionPrime(ExplosionPrimeEvent event) {
        if (event.getEntity() instanceof Creeper && isFrozenRunWorld(event.getEntity().getWorld())) {
            event.setCancelled(true);
        }
    }

    private void win(Run run, Player winner) {
        game.splits().finish(run, winner);
        game.flow().win(run, winner);
        game.leaderboard().finishRun(winner, run.getClock().elapsedMs());
    }

    private boolean isFrozenRunWorld(World world) {
        return isRunWorld(world) && game.runs().inWorld(world)
                .map(run -> run.getPhase().isPaused() || run.getPhase() == Phase.COUNTDOWN).orElse(false);
    }

    private boolean isRunWorld(World world) {
        return world != null && game.worlds().getWorldOwnerUUID(world).isPresent();
    }
}
