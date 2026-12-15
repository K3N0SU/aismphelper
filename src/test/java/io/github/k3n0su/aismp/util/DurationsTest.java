package io.github.k3n0su.aismp.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DurationsTest {

    @ParameterizedTest(name = "\"{0}\" -> {1}s")
    @CsvSource({
            "10m,600", "90s,90", "1h,3600", "2d,172800", "1w,604800",
            "1h30m,5400", "2d4h,187200", "1h30m15s,5415",
            "10 minutes,600", "1 hour,3600", "45 seconds,45", "2 days,172800",
            "1 hour 30 minutes,5400", "1 hour and 30 minutes,5400",
            "ten minutes,600", "five minutes,300", "thirty seconds,30",
            "two hours,7200", "a minute,60", "an hour,3600",
            "fifteen minutes,900", "ninety seconds,90",
            "half an hour,1800", "half a minute,30", "an hour and a half,5400",
            "a few minutes,180", "a couple of minutes,120",
            "in ten minutes,600", "in 5m,300", "after 1h,3600", "for 30 seconds,30",
            "PT10M,600", "PT1H30M,5400",
            "20 ticks,1", "100 ticks,5",
            "TEN MINUTES,600", "10M,600"
    })
    @DisplayName("parses the forms a human or a model actually produces")
    void parsesExpectedForms(String input, long expectedSeconds) {
        Optional<Duration> parsed = Durations.parse(input);
        assertTrue(parsed.isPresent(), () -> "expected to parse: " + input);
        assertEquals(expectedSeconds, parsed.get().getSeconds(),
                () -> "wrong duration for: " + input);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "   ", "hello", "soon", "later", "0s", "0 minutes",
            "sometime", "banana", "-5m", "PT0S"
    })
    @DisplayName("rejects text that is not a positive duration")
    void rejectsNonDurations(String input) {
        assertFalse(Durations.parse(input).isPresent(), () -> "should not parse: " + input);
    }

    @Test
    @DisplayName("rejects null rather than throwing")
    void rejectsNull() {
        assertFalse(Durations.parse(null).isPresent());
    }

    @Test
    @DisplayName("ignores trailing words that are not units")
    void ignoresNonUnitWords() {
        assertFalse(Durations.parse("10 players").isPresent());
    }

    @Test
    @DisplayName("parseOr falls back without throwing")
    void parseOrFallsBack() {
        assertEquals(Duration.ofSeconds(5), Durations.parseOr("gibberish", Duration.ofSeconds(5)));
        assertEquals(Duration.ofMinutes(10), Durations.parseOr("ten minutes", Duration.ofSeconds(5)));
    }

    @ParameterizedTest(name = "{0}s -> \"{1}\"")
    @CsvSource({
            "0,0s", "45,45s", "90,1m 30s", "3600,1h", "5400,1h 30m",
            "172800,2d", "187200,2d 4h", "86461,1d 1m"
    })
    @DisplayName("formats to at most two significant units")
    void formatsCompactly(long seconds, String expected) {
        assertEquals(expected, Durations.format(Duration.ofSeconds(seconds)));
    }

    @Test
    @DisplayName("formats sub-second durations as milliseconds instead of lying with 0s")
    void formatsSubSecond() {
        assertEquals("250ms", Durations.format(Duration.ofMillis(250)));
    }

    @Test
    @DisplayName("format handles null and negative defensively")
    void formatHandlesEdgeCases() {
        assertEquals("0s", Durations.format(null));
        assertEquals("0s", Durations.format(Duration.ofSeconds(-5)));
    }

    @Test
    @DisplayName("tick conversion rounds up so a scheduled delay is never shortened")
    void tickConversionRoundsUp() {
        assertEquals(1L, Durations.toTicks(Duration.ofMillis(1)));
        assertEquals(1L, Durations.toTicks(Duration.ofMillis(50)));
        assertEquals(2L, Durations.toTicks(Duration.ofMillis(51)));
        assertEquals(20L, Durations.toTicks(Duration.ofSeconds(1)));
        assertEquals(0L, Durations.toTicks(Duration.ofSeconds(-1)));
        assertEquals(0L, Durations.toTicks(null));
    }
}
