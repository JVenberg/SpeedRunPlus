package com.fx.srp.core;

import java.util.function.LongSupplier;

/** Run time in milliseconds that pauses and resumes, starting from any saved amount. */
public final class RunClock {

    private static final long IDLE = Long.MIN_VALUE;

    private final LongSupplier millis;
    private long banked;
    private long since = IDLE;

    public RunClock(long elapsedMs) {
        this(elapsedMs, () -> System.nanoTime() / 1_000_000L);
    }

    RunClock(long elapsedMs, LongSupplier millis) {
        this.banked = elapsedMs;
        this.millis = millis;
    }

    /** Counts on from the time already elapsed; does nothing while counting. */
    public void start() {
        if (since == IDLE) since = millis.getAsLong();
    }

    /** Stops counting and keeps the time; does nothing while stopped. */
    public void pause() {
        banked = elapsedMs();
        since = IDLE;
    }

    public long elapsedMs() {
        return since == IDLE ? banked : banked + millis.getAsLong() - since;
    }
}
