package com.fx.srp.model.splits;

import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * A milestone of a run. All but {@link #FINISH} are reached through a vanilla advancement.
 */
@Getter
public enum Split {
    NETHER("Nether", "story/enter_the_nether"),
    BASTION("Bastion", "nether/find_bastion"),
    FORTRESS("Fortress", "nether/find_fortress"),
    BLAZE_ROD("Blaze Rod", "nether/obtain_blaze_rod"),
    STRONGHOLD("Stronghold", "story/follow_ender_eye"),
    END("End", "story/enter_the_end"),
    FINISH("Finish", null);

    private final String label;
    private final String advancement;

    Split(String label, String advancement) {
        this.label = label;
        this.advancement = advancement;
    }

    public static Optional<Split> fromAdvancement(String key) {
        return Arrays.stream(values()).filter(split -> key.equals(split.advancement)).findFirst();
    }

    public static Optional<Split> fromName(String name) {
        return Arrays.stream(values()).filter(split -> split.name().equals(name)).findFirst();
    }
}
