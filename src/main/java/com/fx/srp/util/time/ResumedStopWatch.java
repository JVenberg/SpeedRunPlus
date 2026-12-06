package com.fx.srp.util.time;

import org.apache.commons.lang.time.StopWatch;

/**
 * A stopwatch for a run restored from disk, counting on from the time the run had already reached.
 */
public class ResumedStopWatch extends StopWatch {

    private final long offset;

    /**
     * Creates a started, suspended stopwatch showing {@code elapsed}.
     *
     * @param elapsed milliseconds the run had reached when it was saved
     */
    public ResumedStopWatch(long elapsed) {
        super();
        this.offset = elapsed;
        start();
        suspend();
    }

    @Override
    public long getTime() {
        return super.getTime() + offset;
    }
}
