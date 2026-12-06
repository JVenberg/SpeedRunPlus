package com.fx.srp.model.splits;

import lombok.Getter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The splits of one run, with the group's PB and best segments to compare against.
 *
 * <p>Splits may be reached in any order; a segment is the time since the previously reached split.</p>
 */
public class SplitTracker {

    @Getter private final String groupKey;
    @Getter private final Map<Split, Long> pb;
    @Getter private final Map<Split, Long> bestSegments;

    private final Map<Split, Long> times = new EnumMap<>(Split.class);
    private final Map<Split, Long> segments = new EnumMap<>(Split.class);
    private final Map<Split, Boolean> golds = new EnumMap<>(Split.class);
    private final List<Split> order = new ArrayList<>();

    public SplitTracker(String groupKey, Map<Split, Long> pb, Map<Split, Long> bestSegments) {
        this.groupKey = groupKey;
        this.pb = pb;
        this.bestSegments = bestSegments;
    }

    public boolean isReached(Split split) {
        return times.containsKey(split);
    }

    /**
     * Records a split and updates the best segment when it was beaten.
     *
     * @return whether the segment beat a previous best segment
     */
    public boolean record(Split split, long time) {
        long previous = order.isEmpty() ? 0L : times.get(order.get(order.size() - 1));
        long segment = time - previous;
        Long best = bestSegments.get(split);
        boolean gold = best != null && segment < best;
        if (best == null || segment < best) bestSegments.put(split, segment);

        times.put(split, time);
        segments.put(split, segment);
        golds.put(split, gold);
        order.add(split);
        return gold;
    }

    /** Puts back a split recorded before the run was saved, leaving best segments as they are. */
    public void restore(Split split, long time, long segment, boolean gold) {
        times.put(split, time);
        segments.put(split, segment);
        golds.put(split, gold);
        order.add(split);
    }

    public Long getTime(Split split) {
        return times.get(split);
    }

    public Long getSegment(Split split) {
        return segments.get(split);
    }

    public boolean isGold(Split split) {
        return golds.getOrDefault(split, false);
    }

    public Long getDelta(Split split) {
        Long time = times.get(split);
        Long pbTime = pb.get(split);
        return time == null || pbTime == null ? null : time - pbTime;
    }

    public List<Split> getOrder() {
        return Collections.unmodifiableList(order);
    }

    public Map<Split, Long> getTimes() {
        return new EnumMap<>(times);
    }
}
