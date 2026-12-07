package com.fx.srp.core;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RunClockTest {

    private final AtomicLong now = new AtomicLong(-5_000);

    @Test
    void countsOnlyWhileStarted() {
        RunClock clock = new RunClock(0, now::get);
        now.addAndGet(100);
        assertEquals(0, clock.elapsedMs());
        clock.start();
        now.addAndGet(250);
        assertEquals(250, clock.elapsedMs());
        clock.pause();
        now.addAndGet(1_000);
        assertEquals(250, clock.elapsedMs());
        clock.start();
        now.addAndGet(50);
        assertEquals(300, clock.elapsedMs());
    }

    @Test
    void startsFromSavedTimeAndRepeatedCallsAreHarmless() {
        RunClock clock = new RunClock(61_234, now::get);
        clock.pause();
        assertEquals(61_234, clock.elapsedMs());
        clock.start();
        now.addAndGet(10);
        clock.start();
        now.addAndGet(10);
        clock.pause();
        clock.pause();
        assertEquals(61_254, clock.elapsedMs());
    }
}
