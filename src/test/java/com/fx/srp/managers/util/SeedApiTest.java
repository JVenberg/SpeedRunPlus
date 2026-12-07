package com.fx.srp.managers.util;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SeedApiTest {

    @Test
    void readsTheSeedField() {
        assertEquals(Optional.of(-4530634556500121041L),
                SeedApi.parse("{\"seed\":\"-4530634556500121041\",\"seed_type\":\"zsg\"}"));
    }

    @Test
    void rejectsBodiesWithoutAUsableSeed() {
        assertEquals(Optional.empty(), SeedApi.parse(""));
        assertEquals(Optional.empty(), SeedApi.parse("{\"error\":\"rate limited\"}"));
        assertEquals(Optional.empty(), SeedApi.parse("{\"seed\":\"abc\"}"));
        assertEquals(Optional.empty(), SeedApi.parse("{\"seed\":\"12"));
    }
}
