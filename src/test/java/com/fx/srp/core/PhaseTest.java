package com.fx.srp.core;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhaseTest {

    @Test
    void progressAndPauseGroups() {
        Set<Phase> inProgress = EnumSet.noneOf(Phase.class);
        Set<Phase> paused = EnumSet.noneOf(Phase.class);
        for (Phase phase : Phase.values()) {
            if (phase.inProgress()) inProgress.add(phase);
            if (phase.isPaused()) paused.add(phase);
        }
        assertEquals(EnumSet.of(Phase.RUNNING, Phase.PAUSED, Phase.RESUMING, Phase.STOPPED), inProgress);
        assertEquals(EnumSet.of(Phase.PAUSED, Phase.RESUMING), paused);
        assertEquals("resuming", Phase.RESUMING.id());
    }

    @Test
    void onlyBattleEndsWhenSomeoneLeaves() {
        assertEquals(EnumSet.of(Mode.SOLO, Mode.COOP), EnumSet.copyOf(Set.of(Mode.values()).stream()
                .filter(Mode::keepsPlace).collect(java.util.stream.Collectors.toSet())));
        assertEquals("battle", Mode.BATTLE.id());
    }
}
