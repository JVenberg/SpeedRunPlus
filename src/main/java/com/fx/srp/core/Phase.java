package com.fx.srp.core;

import java.util.Locale;

/** Where a run is in its life, from world creation to cleanup. */
public enum Phase {
    CREATING, COUNTDOWN, RUNNING, PAUSED, RESUMING, STOPPED, FINISHED;

    /** Started and not yet ended, whether or not the clock is running. */
    public boolean inProgress() {
        return this == RUNNING || isPaused() || this == STOPPED;
    }

    /** The clock is still and the runners are frozen until the run resumes. */
    public boolean isPaused() {
        return this == PAUSED || this == RESUMING;
    }

    /** The lowercase name the menu shows. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
