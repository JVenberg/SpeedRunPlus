package com.fx.srp.util;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Schedules work on the plugin; requests made after it is disabled are dropped. */
public final class Tasks {

    private Tasks() {
    }

    /** Runs the task on the main thread at the next tick. */
    public static void run(Runnable task) {
        later(task, 0L);
    }

    /** Runs the task inline on the main thread, otherwise at the next tick. */
    public static void onMainThread(Runnable task) {
        if (Bukkit.isPrimaryThread()) task.run();
        else run(task);
    }

    public static BukkitTask later(Runnable task, long ticks) {
        Plugin plugin = plugin();
        return plugin.isEnabled() ? Bukkit.getScheduler().runTaskLater(plugin, task, ticks) : new Dropped(plugin);
    }

    /** Runs the task every {@code period} ticks, the first time after {@code delay} ticks. */
    public static BukkitTask every(Runnable task, long delay, long period) {
        Plugin plugin = plugin();
        if (!plugin.isEnabled()) return new Dropped(plugin);
        return Bukkit.getScheduler().runTaskTimer(plugin, task, delay, period);
    }

    /** Counts down once a second while {@code alive} holds, then runs {@code done}. */
    public static BukkitTask countdown(int seconds, BooleanSupplier alive, IntConsumer each, Runnable done) {
        Plugin plugin = plugin();
        if (!plugin.isEnabled()) return new Dropped(plugin);
        return new Countdown(seconds, alive, each, done).runTaskTimer(plugin, 0L, 20L);
    }

    public static void async(Runnable task) {
        Plugin plugin = plugin();
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
    }

    private static Plugin plugin() {
        return JavaPlugin.getProvidingPlugin(Tasks.class);
    }

    private static final class Countdown extends BukkitRunnable {

        private final BooleanSupplier alive;
        private final IntConsumer each;
        private final Runnable done;
        private int left;

        Countdown(int seconds, BooleanSupplier alive, IntConsumer each, Runnable done) {
            this.left = seconds;
            this.alive = alive;
            this.each = each;
            this.done = done;
        }

        @Override
        public void run() {
            if (!alive.getAsBoolean()) {
                cancel();
            } else if (left > 0) {
                each.accept(left);
                left--;
            } else {
                cancel();
                done.run();
            }
        }
    }

    /** Stands in for a task that was never scheduled. */
    private static final class Dropped implements BukkitTask {

        private final Plugin owner;

        Dropped(Plugin owner) {
            this.owner = owner;
        }

        @Override
        public int getTaskId() {
            return -1;
        }

        @Override
        public Plugin getOwner() {
            return owner;
        }

        @Override
        public boolean isSync() {
            return true;
        }

        @Override
        public boolean isCancelled() {
            return true;
        }

        @Override
        public void cancel() {
            // Nothing was scheduled
        }
    }
}
