package com.fx.srp.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * One player's recorded eye throws for assisted triangulation, and the stronghold they last pointed to.
 *
 * <p>Clearing the throws forgets the stronghold too, so it never outlives the throws it came from.</p>
 */
public class EyeThrows {

    private final List<EyeThrow> throwList = new ArrayList<>();
    private TriangulationResult stronghold;

    public void add(EyeThrow eyeThrow) {
        throwList.add(eyeThrow);
    }

    public int size() {
        return throwList.size();
    }

    public List<EyeThrow> getThrows() {
        return Collections.unmodifiableList(throwList);
    }

    /** The throw of the given eye of ender, if it is one of these. */
    public Optional<EyeThrow> find(UUID eye) {
        return throwList.stream().filter(eyeThrow -> eyeThrow.getUuid().equals(eye)).findFirst();
    }

    /** The last successful triangulation; a later failed one keeps it. */
    public Optional<TriangulationResult> getStronghold() {
        return Optional.ofNullable(stronghold);
    }

    public void setStronghold(TriangulationResult stronghold) {
        this.stronghold = stronghold;
    }

    public void clear() {
        throwList.clear();
        stronghold = null;
    }
}
