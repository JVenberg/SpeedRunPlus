package com.fx.srp.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** A player's eye throws for assisted triangulation, and the stronghold they last pointed to. */
public final class EyeThrows {

    private final List<EyeThrow> throwList = new ArrayList<>();
    private Optional<TriangulationResult> stronghold = Optional.empty();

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
        return stronghold;
    }

    public void setStronghold(TriangulationResult result) {
        stronghold = Optional.of(result);
    }

    /** Forgets the throws and the stronghold they pointed to. */
    public void clear() {
        throwList.clear();
        stronghold = Optional.empty();
    }
}
