package com.fx.srp.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class TextTest {

    @Test
    void colourCodesBecomeSectionSigns() {
        assertEquals(List.of("§a===== SpeedRunPlus Help ====="), Text.lines("help.header"));
        assertTrue(Text.lines("help.all").get(0).startsWith("§e/srp start [seed type]§f - "));
    }

    @Test
    void everyHelpSectionAndGuidePageIsThere() {
        for (String section : List.of("all", "solo", "coop", "battle", "disconnect", "seeds", "views", "footer")) {
            assertTrue(!Text.lines("help." + section).isEmpty(), section);
        }
        assertEquals(16, Text.lines("admin-help").size());
        assertEquals(11, Text.lines("guide").size());
        assertTrue(Text.lines("guide").get(0).startsWith("§lSpeedrun Lobby§r\n\nSolo: §2/srp start§0"));
    }

    @Test
    void aMissingKeyHasNoLines() {
        assertEquals(List.of(), Text.lines("help.practice"));
    }
}
