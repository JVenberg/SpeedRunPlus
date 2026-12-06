package com.fx.srp.managers.util;

import com.fx.srp.SpeedRunPlus;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Stops a paused or counting-down run's worlds: mob AI, mob spawning, time, weather, fire and random ticks.
 *
 * <p>Mobs it stops are tagged, so they wake up on resume even after a restart or a chunk reload.</p>
 */
public final class WorldFreezer {

    private static final int DEFAULT_RANDOM_TICK_SPEED = 3;
    private static final NamespacedKey PAUSED = new NamespacedKey(SpeedRunPlus.getPlugin(SpeedRunPlus.class), "paused");

    private WorldFreezer() {
    }

    /**
     * Stops or restarts everything in a run's three worlds.
     *
     * @param worlds the run's worlds
     * @param frozen {@code true} to stop them, {@code false} to let them run again
     */
    public static void setFrozen(WorldManager.WorldSet worlds, boolean frozen) {
        Stream.of(worlds.getOverworld(), worlds.getNether(), worlds.getEnd())
                .filter(Objects::nonNull)
                .map(mvWorld -> mvWorld.getCBWorld())
                .filter(Objects::nonNull)
                .forEach(world -> setFrozen(world, frozen));
    }

    private static void setFrozen(World world, boolean frozen) {
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, !frozen);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, !frozen);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, !frozen);
        world.setGameRule(GameRule.DO_FIRE_TICK, !frozen);
        world.setGameRule(GameRule.RANDOM_TICK_SPEED, frozen ? 0 : DEFAULT_RANDOM_TICK_SPEED);
        // getLivingEntities skips mobs in chunks that are not fully loaded yet
        Arrays.stream(world.getLoadedChunks())
                .flatMap(chunk -> Arrays.stream(chunk.getEntities()))
                .forEach(entity -> setFrozen(entity, frozen));
    }

    /**
     * Stops a mob's AI and tags it, or wakes a tagged mob. Other entities are left alone.
     *
     * @param entity the entity
     * @param frozen whether the entity's run is paused
     */
    public static void setFrozen(Entity entity, boolean frozen) {
        if (!(entity instanceof Mob)) return;
        Mob mob = (Mob) entity;
        PersistentDataContainer data = mob.getPersistentDataContainer();
        if (frozen && mob.hasAI()) {
            mob.setAI(false);
            data.set(PAUSED, PersistentDataType.BYTE, (byte) 1);
        } else if (!frozen && data.has(PAUSED, PersistentDataType.BYTE)) {
            mob.setAI(true);
            data.remove(PAUSED);
        }
    }
}
