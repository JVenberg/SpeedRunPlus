package com.fx.srp.run;

import com.fx.srp.core.Mode;
import com.fx.srp.core.RunClock;
import com.fx.srp.model.player.Speedrunner;
import org.bukkit.ChatColor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandingsTest {

    private final Speedrunner ann = new Speedrunner(UUID.randomUUID(), "Ann");
    private final Speedrunner bob = new Speedrunner(UUID.randomUUID(), "Bob");
    private final Speedrunner cat = new Speedrunner(UUID.randomUUID(), "Cat");
    private final Standings standings = new Standings(List.of(ann, bob, cat));

    @Test
    void ordinalsFollowEnglish() {
        assertEquals(List.of("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "101st", "111th"),
                List.of(1, 2, 3, 4, 11, 12, 13, 21, 22, 101, 111).stream().map(Standings::ordinal)
                        .collect(Collectors.toList()));
    }

    @Test
    void finishersTakePlacesInOrderAndStopRacing() {
        assertEquals(1, standings.place(bob.getUuid(), 61_000L));
        assertEquals(2, standings.place(ann.getUuid(), 62_000L));
        assertFalse(standings.isRacing(bob.getUuid()));
        assertEquals(List.of(cat.getUuid()), standings.racing());
        assertEquals(Optional.empty(), standings.lastStanding());
    }

    @Test
    void theLastRacerStandsOnlyWhileNobodyHasFinished() {
        assertTrue(standings.out(ann.getUuid()));
        assertFalse(standings.out(ann.getUuid()));
        assertEquals(Optional.empty(), standings.lastStanding());
        assertTrue(standings.out(bob.getUuid()));
        assertEquals(Optional.of(cat.getUuid()), standings.lastStanding());
    }

    @Test
    void aFinisherCannotBeOut() {
        standings.place(ann.getUuid(), 1_000L);
        assertFalse(standings.out(ann.getUuid()));
        assertFalse(standings.isRacing(UUID.randomUUID()));
    }

    @Test
    void finalStandingsListPlacesThenDnfs() {
        standings.out(ann.getUuid());
        standings.place(cat.getUuid(), 754_320L);
        List<String> lines = standings.lines().stream().map(ChatColor::stripColor).collect(Collectors.toList());
        assertEquals(List.of("Final standings", "1st Cat 12:34.32", "DNF Bob", "DNF Ann"), lines);
        List<Standings.Entry> entries = standings.entries();
        assertTrue(entries.get(0).isPlaced());
        assertFalse(entries.get(1).isPlaced() || entries.get(1).isOut());
        assertTrue(entries.get(2).isOut());
    }

    @Test
    void onlyBattlesOfThreeOrMoreRaceForPlaces() {
        assertTrue(new Run(Mode.BATTLE, List.of(ann, bob, cat), new RunClock(0)).racesForPlaces());
        assertFalse(new Run(Mode.BATTLE, List.of(ann, bob), new RunClock(0)).racesForPlaces());
        assertFalse(new Run(Mode.COOP, List.of(ann, bob, cat), new RunClock(0)).racesForPlaces());
    }
}
