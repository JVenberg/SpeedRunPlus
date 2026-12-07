package com.fx.srp.core;

import java.util.Locale;

/** The kinds of speedrun; their names are typed in commands and stored in saved runs. */
public enum Mode {
    SOLO, COOP, BATTLE;

    /** Solo and coop runs survive stops, disconnects and restarts; a battle ends when anyone leaves. */
    public boolean keepsPlace() {
        return this != BATTLE;
    }

    /** Solo and coop runs record splits and show them on the sidebar. */
    public boolean tracksSplits() {
        return this != BATTLE;
    }

    /** The lowercase name used in commands and the menu. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
