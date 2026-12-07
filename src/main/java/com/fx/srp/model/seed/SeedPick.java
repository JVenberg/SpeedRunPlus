package com.fx.srp.model.seed;

import com.fx.srp.model.seed.SeedCategory.SeedType;

import java.util.Optional;

/** The seed type a run asks for, if any, and whether it wants OP. */
public final class SeedPick {

    private final Optional<SeedType> type;
    private final boolean op;

    private SeedPick(boolean op) {
        this.type = Optional.empty();
        this.op = op;
    }

    private SeedPick(SeedType type, boolean op) {
        this.type = Optional.of(type);
        this.op = op;
    }

    public static SeedPick weighted(boolean op) {
        return new SeedPick(op);
    }

    public static SeedPick of(SeedType type, boolean op) {
        return new SeedPick(type, op);
    }

    public Optional<SeedType> type() {
        return type;
    }

    public boolean op() {
        return op;
    }
}
