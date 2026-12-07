package com.fx.srp.commands;

import java.util.Map;
import java.util.Optional;

/** The values read for a command's arguments; optional ones may be missing. */
public final class Values {

    private final Map<Arg<?>, Object> read;

    Values(Map<Arg<?>, Object> read) {
        this.read = Map.copyOf(read);
    }

    /** The value of a required argument, which the parser guarantees. */
    public <T> T get(Arg<T> arg) {
        return find(arg).orElseThrow();
    }

    public <T> Optional<T> find(Arg<T> arg) {
        return Optional.ofNullable(read.get(arg)).map(arg::cast);
    }
}
