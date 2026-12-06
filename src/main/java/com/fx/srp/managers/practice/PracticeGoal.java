package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** What a practice timer waits for. */
@AllArgsConstructor
public enum PracticeGoal {
    PORTAL("light a nether portal"),
    BASTION("get into the bastion"),
    BLAZE_ROD("pick up a blaze rod"),
    END("enter the End"),
    DRAGON("kill the dragon");

    @Getter private final String description;
}
