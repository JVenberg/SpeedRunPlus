package com.fx.srp.run;

import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.core.RunClock;
import com.fx.srp.managers.util.WorldFreezer;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.seed.SeedCategory;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** One speedrun: its runners, clock, phase, shared waypoints and scheduled work. */
public final class Run {

    /** Work a run schedules; scheduling a job again replaces the previous task. */
    public enum Job { TICK, TIMEOUT, RESUME }

    private final Mode mode;
    private final RunClock clock;
    private final Speedrunner leader;
    private final List<Speedrunner> runners;
    private final Map<String, Location> waypoints = new LinkedHashMap<>();
    private final Map<Job, BukkitTask> jobs = new EnumMap<>(Job.class);
    private final Standings standings;
    private Phase phase = Phase.CREATING;

    /** The first runner leads a coop party or is the battle challenger. */
    public Run(Mode mode, List<Speedrunner> runners, RunClock clock) {
        this.mode = mode;
        this.clock = clock;
        this.leader = runners.get(0);
        this.runners = new CopyOnWriteArrayList<>(runners);
        this.standings = new Standings(runners);
    }

    public Mode getMode() {
        return mode;
    }

    public RunClock getClock() {
        return clock;
    }

    public Phase getPhase() {
        return phase;
    }

    public void setPhase(Phase phase) {
        this.phase = phase;
    }

    public boolean isInProgress() {
        return phase.inProgress();
    }

    /** Whether a runner who disconnects keeps their place, and the run survives restarts. */
    public boolean holdsPlace() {
        return mode.keepsPlace() && isInProgress();
    }

    /** Who finished a battle where, who is out, and who still races. */
    public Standings getStandings() {
        return standings;
    }

    /** Battles of three or more race for places; duels end at the first finish. */
    public boolean racesForPlaces() {
        return mode == Mode.BATTLE && standings.size() > 2;
    }

    /** Named waypoints shared by everyone in the run, in the order they were set. */
    public Map<String, Location> getWaypoints() {
        return waypoints;
    }

    public Speedrunner getLeader() {
        return leader;
    }

    public List<Speedrunner> getRunners() {
        return List.copyOf(runners);
    }

    public List<Speedrunner> getOnlineRunners() {
        return runners.stream().filter(Speedrunner::isOnline).collect(Collectors.toList());
    }

    public List<Player> getOnlinePlayers() {
        return getOnlineRunners().stream().map(Speedrunner::getPlayer).collect(Collectors.toList());
    }

    public Optional<Speedrunner> getRunner(UUID uuid) {
        return runners.stream().filter(runner -> runner.getUuid().equals(uuid)).findFirst();
    }

    /** Drops a runner, keeping the last one so the run's worlds can still be deleted. */
    public boolean removeRunner(Speedrunner runner) {
        return runners.size() > 1 && runners.remove(runner);
    }

    /** The worlds of the first runner, shared by everyone outside battles. */
    public Optional<WorldManager.WorldSet> getWorlds() {
        return Optional.ofNullable(runners.get(0).getWorldSet());
    }

    public Optional<Long> getSeed() {
        return getWorlds().map(worlds -> worlds.getOverworld().getSeed());
    }

    public Optional<SeedCategory.SeedType> getSeedType() {
        return getWorlds().map(WorldManager.WorldSet::getSeedType);
    }

    public void schedule(Job job, BukkitTask task) {
        cancel(job);
        jobs.put(job, task);
    }

    public void cancel(Job job) {
        Optional.ofNullable(jobs.remove(job)).ifPresent(BukkitTask::cancel);
    }

    public void cancelAll() {
        List.copyOf(jobs.keySet()).forEach(this::cancel);
    }

    /** Freezes or thaws the mobs and time of every world the runners play in. */
    public void setWorldsFrozen(boolean frozen) {
        worldOwners().forEach(owner -> WorldFreezer.setFrozen(owner.getWorldSet(), frozen));
    }

    /** One runner for each distinct world set, so each set is handled once. */
    public List<Speedrunner> worldOwners() {
        Map<WorldManager.WorldSet, Speedrunner> owners = new LinkedHashMap<>();
        runners.stream().filter(runner -> runner.getWorldSet() != null)
                .forEach(runner -> owners.putIfAbsent(runner.getWorldSet(), runner));
        return List.copyOf(owners.values());
    }

    /** Keeps respawns in the runner's worlds, falling back to their bed, then the spawn. */
    public static Location respawnPoint(Speedrunner runner, Location requested) {
        WorldManager.WorldSet worlds = runner.getWorldSet();
        if (inWorlds(worlds, requested)) return requested;
        Location bed = runner.getPlayer().getBedSpawnLocation();
        return bed != null && inWorlds(worlds, bed) ? bed : worlds.getSpawn();
    }

    private static boolean inWorlds(WorldManager.WorldSet worlds, Location location) {
        World world = location.getWorld();
        return world != null && worlds.contains(world.getName());
    }
}
