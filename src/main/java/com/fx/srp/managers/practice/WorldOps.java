package com.fx.srp.managers.practice;

import com.fx.srp.managers.GameManager;
import com.onarandombox.MultiverseCore.api.MVWorldManager;
import com.onarandombox.MultiverseCore.api.MultiverseWorld;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Stream;

/** Runs practice world work one step at a time, ticks apart, so the server never stalls for long. */
public class WorldOps implements Listener {

    /** One unit of main-thread work that calls {@code done} when finished, possibly ticks later. */
    public interface Step {
        void run(Runnable done) throws Exception;
    }

    /** A queued series of steps that run in order, each a few ticks after the last finished. */
    public final class Job {
        private final String label;
        private final List<String> names = new ArrayList<>();
        private final List<Step> steps = new ArrayList<>();
        private Runnable onStart = () -> { };
        private Consumer<Exception> onFailure = e -> { };
        private int next;
        private boolean cancelled;

        private Job(String label) {
            this.label = label;
        }

        /** Adds a step that finishes when {@code work} returns. */
        public Job step(String name, Runnable work) {
            return async(name, done -> {
                work.run();
                done.run();
            });
        }

        /** Adds a step that finishes when it calls its {@code done} callback. */
        public Job async(String name, Step step) {
            names.add(name);
            steps.add(step);
            return this;
        }

        public Job onStart(Runnable onStart) {
            this.onStart = onStart;
            return this;
        }

        public Job onFailure(Consumer<Exception> onFailure) {
            this.onFailure = onFailure;
            return this;
        }

        public Job submit() {
            queue.add(this);
            pump();
            return this;
        }

        /** Skips the steps that haven't run yet. */
        public void cancel() {
            cancelled = true;
            queue.remove(this);
        }

        /** How many jobs run before this one starts. */
        public int ahead() {
            if (current == this) return 0;
            int index = 0;
            for (Job job : queue) {
                if (job == this) return index + (current != null ? 1 : 0);
                index++;
            }
            return 0;
        }

        public boolean isRunning() {
            return current == this;
        }
    }

    private final Plugin plugin;
    private final MVWorldManager mvWorldManager;
    private final PracticeSettings settings;
    private final Deque<Job> queue = new ArrayDeque<>();
    private Job current;
    private boolean stepRunning;
    private BukkitTask pending;

    public WorldOps(Plugin plugin, MVWorldManager mvWorldManager, PracticeSettings settings) {
        this.plugin = plugin;
        this.mvWorldManager = mvWorldManager;
        this.settings = settings;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public Job job(String label) {
        return new Job(label);
    }

    public boolean isIdle() {
        return current == null && queue.isEmpty();
    }

    private void pump() {
        if (stepRunning || pending != null) return;
        boolean[] finished = {false};
        Job job = current;
        String name = "start";
        try {
            if (job == null || job.cancelled || job.next >= job.steps.size()) {
                current = job = queue.poll();
                if (job == null) return;
                job.onStart.run();
            }
            Job running = job;
            int index = job.next++;
            String step = job.names.get(index);
            name = step;
            long started = System.nanoTime();
            stepRunning = true;
            Runnable done = () -> {
                if (finished[0]) return;
                finished[0] = true;
                plugin.getLogger().info("Practice " + running.label + ": " + step + " took "
                        + (System.nanoTime() - started) / 1_000_000 + " ms");
                stepRunning = false;
                schedulePump();
            };
            job.steps.get(index).run(done);
        } catch (Exception e) {
            finished[0] = true;
            stepRunning = false;
            job.cancelled = true;
            plugin.getLogger().log(Level.SEVERE, "Practice " + job.label + " failed at " + name, e);
            job.onFailure.accept(e);
        } finally {
            if (!stepRunning && !isIdle()) schedulePump();
        }
    }

    private void schedulePump() {
        if (!plugin.isEnabled() || pending != null) return;
        pending = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pending = null;
            pump();
        }, settings.getBuildStepGapTicks());
    }

    /** Drops every queued job; worlds stay as they are. */
    public void shutdown() {
        queue.clear();
        current = null;
        if (pending != null) pending.cancel();
        pending = null;
    }

    /* ==========================================================
     *                      World helpers
     * ========================================================== */

    // Spawn chunks of a practice world are never kept loaded, so skip generating them at creation
    @EventHandler
    public void onWorldInit(WorldInitEvent event) {
        if (PracticeGrounds.idOf(event.getWorld().getName()).isPresent()) {
            event.getWorld().setKeepSpawnInMemory(settings.isKeepSpawnLoaded());
        }
    }

    /** Creates or loads a world, then applies the shared Multiverse settings in the same tick. */
    public World addOrImport(String name, World.Environment environment, long seed, boolean adjustSpawn) {
        World loaded = Bukkit.getWorld(name);
        if (loaded != null && mvWorldManager.getMVWorld(name) != null) return loaded;
        if (!mvWorldManager.addWorld(name, environment, String.valueOf(seed), WorldType.NORMAL, true, null, adjustSpawn)) {
            throw new IllegalStateException("Multiverse could not add " + name);
        }
        MultiverseWorld mvWorld = mvWorldManager.getMVWorld(name);
        World world = Bukkit.getWorld(name);
        if (mvWorld == null || world == null) throw new IllegalStateException(name + " did not load");
        mvWorld.setKeepSpawnInMemory(settings.isKeepSpawnLoaded());
        mvWorld.setAutoLoad(false);
        world.setViewDistance(settings.getViewDistance());
        if (settings.getNoTickViewDistance() > 0) world.setNoTickViewDistance(settings.getNoTickViewDistance());
        return world;
    }

    /** Unloads a world, saving it if asked, and forgets it in Multiverse. */
    public void unload(String name, boolean save) {
        World world = Bukkit.getWorld(name);
        if (world != null) {
            for (Player player : world.getPlayers()) {
                if (player.isDead()) player.spigot().respawn();
                player.teleport(GameManager.lobbySpawn());
            }
            if (mvWorldManager.getMVWorld(name) != null) mvWorldManager.unloadWorld(name, false);
            if (!Bukkit.unloadWorld(world, save)) throw new IllegalStateException("Could not unload " + name);
        }
        forget(name);
    }

    /** Removes a world from the Multiverse config if it is listed there and not loaded. */
    public void forget(String name) {
        if (Bukkit.getWorld(name) != null) return;
        boolean listed = mvWorldManager.getMVWorld(name) != null || mvWorldManager.getUnloadedWorlds().contains(name);
        if (listed) mvWorldManager.removeWorldFromConfig(name);
    }

    /** Deletes unloaded practice world folders off the main thread; completes with whether all are gone. */
    public CompletableFuture<Boolean> deleteFolders(List<String> names) {
        File container = Bukkit.getWorldContainer();
        List<File> folders = new ArrayList<>();
        for (String name : names) {
            if (Bukkit.getWorld(name) != null) return CompletableFuture.completedFuture(false);
            folders.add(new File(container, name));
        }
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = true;
            for (File folder : folders) ok &= deleteFolder(container, folder);
            result.complete(ok);
        });
        return result;
    }

    // Only ever deletes a direct child of the world container whose name is a practice world's
    private boolean deleteFolder(File container, File folder) {
        try {
            File canonical = folder.getCanonicalFile();
            boolean practice = PracticeGrounds.idOf(canonical.getName()).isPresent()
                    || PracticeGrounds.LEGACY_NAMES.contains(canonical.getName());
            if (!practice || !container.getCanonicalFile().equals(canonical.getParentFile())) {
                plugin.getLogger().severe("Refusing to delete " + canonical + ": not a practice world folder");
                return false;
            }
            if (!canonical.exists()) return true;
            try (Stream<Path> paths = Files.walk(canonical.toPath())) {
                paths.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
            }
            if (canonical.exists()) {
                plugin.getLogger().warning("Could not delete all of " + canonical);
                return false;
            }
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not delete " + folder, e);
            return false;
        }
    }
}
