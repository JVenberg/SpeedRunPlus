package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.Material;

/** What a practice timer waits for, and its optional split. */
@AllArgsConstructor
@Getter
public enum PracticeGoal {
    PORTAL("light a nether portal", null, null, 0),
    TREASURE("open the buried treasure chest", null, null, 0),
    FIND("dig out the hidden block", null, null, 0),
    BASTION("get 12 ender pearls", "into the bastion", Material.ENDER_PEARL, 12),
    BLAZE_ROD("get 6 blaze rods", "first blaze rod", Material.BLAZE_ROD, 6),
    END("enter the End", null, null, 0),
    HUNT("find the stronghold, then enter the End", "found the stronghold", null, 0),
    ROOM("reach the portal room", null, null, 0),
    DRAGON("kill the dragon", null, null, 0);

    private final String description;
    /** What the split marks, or {@code null} for goals without one. */
    private final String split;
    /** The item to hold for goals that count one, else {@code null}. */
    private final Material item;
    private final int amount;

    /** The goal with its split, as menus show it. */
    public String summary() {
        return split == null ? description : description + " (split: " + split + ")";
    }
}
