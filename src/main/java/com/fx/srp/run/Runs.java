package com.fx.srp.run;

import com.fx.srp.model.player.Speedrunner;
import org.bukkit.World;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Each player's run: the one they play, or a stopped one waiting for them. */
public final class Runs {

    private final Map<UUID, Run> active = new ConcurrentHashMap<>();
    private final Map<UUID, Run> stopped = new ConcurrentHashMap<>();

    public Optional<Run> active(UUID player) {
        return Optional.ofNullable(active.get(player));
    }

    public Optional<Run> stopped(UUID player) {
        return Optional.ofNullable(stopped.get(player));
    }

    public boolean isActive(UUID player) {
        return active.containsKey(player);
    }

    public boolean isStopped(UUID player) {
        return stopped.containsKey(player);
    }

    public boolean hasActive() {
        return !active.isEmpty();
    }

    public Set<UUID> activePlayers() {
        return Set.copyOf(active.keySet());
    }

    public void add(Run run) {
        run.getRunners().forEach(runner -> active.put(runner.getUuid(), run));
    }

    public void addStopped(Run run) {
        run.getRunners().forEach(runner -> stopped.put(runner.getUuid(), run));
    }

    /** Frees the run's runners, leaving any newer run of theirs alone. */
    public void remove(Run run) {
        run.getRunners().forEach(runner -> active.remove(runner.getUuid(), run));
    }

    public void removePlayer(UUID player) {
        active.remove(player);
    }

    /** Moves an active run to the stopped runs. */
    public void shelve(Run run) {
        remove(run);
        addStopped(run);
    }

    public void forgetStopped(Run run) {
        run.getRunners().forEach(runner -> stopped.remove(runner.getUuid(), run));
    }

    /** Active and stopped runs, each once. */
    public Set<Run> all() {
        Set<Run> runs = Collections.newSetFromMap(new IdentityHashMap<>());
        runs.addAll(active.values());
        runs.addAll(stopped.values());
        return runs;
    }

    /** The active or stopped run playing in a world. */
    public Optional<Run> inWorld(World world) {
        return all().stream()
                .filter(run -> run.getRunners().stream().anyMatch(runner -> plays(runner, world)))
                .findFirst();
    }

    private static boolean plays(Speedrunner runner, World world) {
        return runner.getWorldSet() != null && runner.getWorldSet().contains(world.getName());
    }
}
