package com.fx.srp.util.time;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.apache.commons.lang.time.StopWatch;
import org.junit.jupiter.api.Test;

class TimeFormatterTest {

    private static final long ONE_HOUR_TWO_MIN = 3_723_450L;

    @Test
    void plainFormatShowsHundredthsUnpadded() {
        assertEquals("00:00.0", new TimeFormatter(0).format());
        assertEquals("01:01.23", new TimeFormatter(61_234).format());
        assertEquals("00:00.5", new TimeFormatter(50).format());
        assertEquals("00:00.0", new TimeFormatter(9).format());
    }

    @Test
    void minutesWrapAtAnHourUnlessHoursAreShown() {
        assertEquals("02:03.45", new TimeFormatter(ONE_HOUR_TWO_MIN).format());
        assertEquals("01:02:03.45", new TimeFormatter(ONE_HOUR_TWO_MIN).withHours().format());
        assertEquals("59:59.99", new TimeFormatter(3_599_999).withHours().format());
    }

    @Test
    void suffixes() {
        assertEquals("01min 01sec 23ms", new TimeFormatter(61_234).withSuffixes().format());
        assertEquals("01h 02min 03sec 45ms", new TimeFormatter(ONE_HOUR_TWO_MIN).withHours().withSuffixes().format());
    }

    @Test
    void superscriptHundredthsArePadded() {
        assertEquals("01:01²³", new TimeFormatter(61_234).withSuperscriptMs().format());
        assertEquals("00:00⁰⁵", new TimeFormatter(50).withSuperscriptMs().format());
        assertEquals("01:02:03⁴⁵", new TimeFormatter(ONE_HOUR_TWO_MIN).withHours().withSuperscriptMs().format());
    }

    @Test
    void stopWatchUsesItsElapsedTime() {
        StopWatch watch = new StopWatch() {
            @Override
            public long getTime() {
                return ONE_HOUR_TWO_MIN;
            }
        };
        assertEquals("01:02:03.45", new TimeFormatter(watch).withHours().format());
    }
}
