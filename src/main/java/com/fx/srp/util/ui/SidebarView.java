package com.fx.srp.util.ui;

import java.util.Locale;

/** What a player's run sidebar shows under the timer. */
public enum SidebarView {
    FULL("all splits, teammates and waypoints"),
    COMPACT("last and next split, teammate and waypoint directions"),
    COORDS("teammates and waypoints with coordinates"),
    TIMER("timer only"),
    OFF("hidden");

    private final String description;

    SidebarView(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    public String describe() {
        return name().toLowerCase(Locale.ROOT) + " (" + description + ")";
    }

    public SidebarView next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public boolean showsSplits() {
        return this == FULL || this == COMPACT;
    }

    public boolean showsTeammates() {
        return this == FULL || this == COMPACT || this == COORDS;
    }

    public boolean showsCoords() {
        return this == FULL || this == COORDS;
    }
}
