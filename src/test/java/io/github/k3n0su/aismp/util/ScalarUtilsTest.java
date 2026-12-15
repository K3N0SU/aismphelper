package io.github.k3n0su.aismp.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScalarUtilsTest {

    @Nested
    @DisplayName("MathUtil")
    class MathUtilTests {

        @Test
        @DisplayName("clamp constrains to bounds")
        void clamp() {
            assertEquals(5.0, MathUtil.clamp(10.0, 0.0, 5.0));
            assertEquals(0.0, MathUtil.clamp(-1.0, 0.0, 5.0));
            assertEquals(2.5, MathUtil.clamp(2.5, 0.0, 5.0));
            assertEquals(3, MathUtil.clamp(7, 1, 3));
        }

        @Test
        @DisplayName("wrapDegrees normalises to [-180, 180)")
        void wrapDegrees() {
            assertEquals(0.0f, MathUtil.wrapDegrees(360.0f));
            assertEquals(-90.0f, MathUtil.wrapDegrees(270.0f));
            assertEquals(10.0f, MathUtil.wrapDegrees(370.0f));
            assertEquals(-179.0f, MathUtil.wrapDegrees(181.0f));
        }

        @Test
        @DisplayName("angleDelta takes the short way round the circle")
        void angleDelta() {
            assertEquals(10.0f, MathUtil.angleDelta(355.0f, 5.0f), 1e-4);
            assertEquals(90.0f, MathUtil.angleDelta(0.0f, 90.0f), 1e-4);
            assertEquals(0.0f, MathUtil.angleDelta(45.0f, 45.0f), 1e-4);
        }

        @Test
        @DisplayName("gcd is sign-insensitive")
        void gcd() {
            assertEquals(6L, MathUtil.gcd(12L, 18L));
            assertEquals(6L, MathUtil.gcd(-12L, 18L));
            assertEquals(7L, MathUtil.gcd(7L, 0L));
            assertEquals(1L, MathUtil.gcd(13L, 7L));
        }

        @Test
        @DisplayName("rotationGcd finds the sensitivity quantum in quantised input")
        void rotationGcdFindsQuantum() {
            float[] quantised = {0.15f, 0.30f, 0.45f, 0.60f, 0.15f};
            long g = MathUtil.rotationGcd(quantised, quantised.length);
            assertEquals(150_000L, g, "expected the 0.15 degree quantum, scaled by 1e6");
        }

        @Test
        @DisplayName("rotationGcd falls far below the quantum for unquantised input")
        void rotationGcdCollapsesForSynthetic() {
            float[] synthetic = new float[24];
            for (int i = 0; i < synthetic.length; i++) {
                synthetic[i] = (float) (0.4 * Math.sin(i * 1.37) + 0.5);
            }
            long gcd = MathUtil.rotationGcd(synthetic, synthetic.length);
            long quantisedGcd = MathUtil.rotationGcd(
                    new float[]{0.15f, 0.30f, 0.45f, 0.60f}, 4);
            assertTrue(gcd < quantisedGcd / 100,
                    "unquantised GCD " + gcd + " should be far below the quantised " + quantisedGcd);
        }

        @Test
        @DisplayName("rotationGcd ignores zero deltas and reports 0 with no signal")
        void rotationGcdHandlesNoSignal() {
            float[] still = {0.0f, 0.0f, 0.0f};
            assertEquals(0L, MathUtil.rotationGcd(still, still.length));
        }

        @Test
        @DisplayName("linearFitR2 is 1 for a perfect line and low for noise")
        void linearFitR2() {
            assertEquals(1.0, MathUtil.linearFitR2(new double[]{1, 2, 3, 4, 5}), 1e-9);
            assertEquals(1.0, MathUtil.linearFitR2(new double[]{10, 8, 6, 4, 2}), 1e-9);
            assertTrue(MathUtil.linearFitR2(new double[]{1, 9, 2, 8, 3, 7}) < 0.5);
        }

        @Test
        @DisplayName("linearFitR2 returns 0 rather than NaN for degenerate input")
        void linearFitR2Degenerate() {
            assertEquals(0.0, MathUtil.linearFitR2(new double[]{5, 5, 5, 5}));
            assertEquals(0.0, MathUtil.linearFitR2(new double[]{1, 2}));
            assertEquals(0.0, MathUtil.linearFitR2(new double[0]));
        }

        @Test
        @DisplayName("headingDegrees covers the full circle without negatives")
        void headingDegrees() {
            assertEquals(0.0, MathUtil.headingDegrees(1, 0), 1e-9);
            assertEquals(90.0, MathUtil.headingDegrees(0, 1), 1e-9);
            assertEquals(180.0, MathUtil.headingDegrees(-1, 0), 1e-9);
            assertEquals(270.0, MathUtil.headingDegrees(0, -1), 1e-9);
        }

        @Test
        @DisplayName("safeDiv never yields NaN or infinity")
        void safeDiv() {
            assertEquals(2.0, MathUtil.safeDiv(4.0, 2.0, -1.0));
            assertEquals(-1.0, MathUtil.safeDiv(4.0, 0.0, -1.0));
            assertEquals(-1.0, MathUtil.safeDiv(0.0, 0.0, -1.0));
            assertEquals(-1.0, MathUtil.safeDiv(4.0, Double.NaN, -1.0));
        }

        @Test
        @DisplayName("round leaves non-finite values alone")
        void roundHandlesNonFinite() {
            assertEquals(1.23, MathUtil.round(1.23456, 2));
            assertTrue(Double.isNaN(MathUtil.round(Double.NaN, 2)));
            assertEquals(Double.POSITIVE_INFINITY, MathUtil.round(Double.POSITIVE_INFINITY, 2));
        }
    }

    @Nested
    @DisplayName("Bytes")
    class BytesTests {

        @Test
        @DisplayName("formats across unit boundaries")
        void formatsUnits() {
            assertEquals("512 B", Bytes.format(512));
            assertEquals("1.0 KB", Bytes.format(1024));
            assertEquals("1.0 MB", Bytes.format(1024L * 1024));
            assertEquals("1.5 GB", Bytes.format(1536L * 1024 * 1024));
        }

        @Test
        @DisplayName("renders unknown sizes as n/a rather than a negative number")
        void negativeIsNotAvailable() {
            assertEquals("n/a", Bytes.format(-1));
            assertEquals("n/a", Bytes.formatMib(-1));
        }

        @Test
        @DisplayName("percent renders a pre-sampling CPU reading as n/a, not -100%")
        void percentGuardsNegativeAndNaN() {
            assertEquals("n/a", Bytes.percent(-1.0));
            assertEquals("n/a", Bytes.percent(Double.NaN));
            assertEquals("42.0%", Bytes.percent(0.42));
            assertEquals("100.0%", Bytes.percent(1.0));
        }

        @Test
        @DisplayName("percentOf guards a zero or unknown total")
        void percentOfGuardsTotal() {
            assertEquals("50.0%", Bytes.percentOf(50, 100));
            assertEquals("n/a", Bytes.percentOf(50, 0));
            assertEquals("n/a", Bytes.percentOf(-1, 100));
        }
    }

    @Nested
    @DisplayName("Ids")
    class IdsTests {

        @Test
        @DisplayName("shortId avoids visually ambiguous characters")
        void shortIdIsUnambiguous() {
            for (int i = 0; i < 200; i++) {
                String id = Ids.shortId();
                assertTrue(id.length() >= 4, "id too short: " + id);
                assertTrue(id.chars().noneMatch(c -> c == 'I' || c == 'O' || c == '0' || c == '1'),
                        "ambiguous character in id: " + id);
            }
        }

        @Test
        @DisplayName("shortId does not repeat within a session")
        void shortIdIsUnique() {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 5_000; i++) {
                assertTrue(seen.add(Ids.shortId()), "duplicate short id after " + i + " draws");
            }
        }

        @Test
        @DisplayName("confirmation tokens are long and non-repeating")
        void confirmationTokensAreUnpredictable() {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 2_000; i++) {
                String token = Ids.confirmationToken();
                assertEquals(12, token.length());
                assertTrue(seen.add(token), "repeated confirmation token");
            }
        }

        @Test
        @DisplayName("shard is a stable two-hex-character directory name")
        void shardIsStable() {
            UUID uuid = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
            assertEquals("06", Ids.shard(uuid));
            assertEquals(Ids.shard(uuid), Ids.shard(uuid));
        }

        @Test
        @DisplayName("shard spreads UUIDs across many directories")
        void shardSpreads() {
            Set<String> shards = new HashSet<>();
            for (int i = 0; i < 2_000; i++) {
                shards.add(Ids.shard(UUID.randomUUID()));
            }
            assertTrue(shards.size() > 100, "poor shard distribution: " + shards.size());
        }

        @Test
        @DisplayName("parseUuid returns null instead of throwing on bad input")
        void parseUuidIsLenient() {
            assertNull(Ids.parseUuid(null));
            assertNull(Ids.parseUuid(""));
            assertNull(Ids.parseUuid("Notch"));
            assertNull(Ids.parseUuid("not-a-uuid-at-all-but-long-enough-to-pass"));
            UUID valid = UUID.randomUUID();
            assertEquals(valid, Ids.parseUuid(valid.toString()));
        }
    }

    @Nested
    @DisplayName("Clock")
    class ClockTests {

        @Test
        @DisplayName("the system clock's monotonic reading does not go backwards")
        void systemMonotonic() {
            Clock clock = Clock.system();
            long a = clock.monotonicMillis();
            long b = clock.monotonicMillis();
            assertTrue(b >= a);
            assertTrue(clock.epochMillis() > 0);
        }

        @Test
        @DisplayName("the fixed clock only moves when advanced")
        void fixedClockIsDeterministic() {
            Clock.Fixed clock = Clock.fixed(1_000L);
            assertEquals(1_000L, clock.epochMillis());
            assertEquals(0L, clock.monotonicMillis());

            clock.advance(500L);
            assertEquals(1_500L, clock.epochMillis());
            assertEquals(500L, clock.monotonicMillis());

            assertEquals(1_500L, clock.epochMillis());
        }

        @Test
        @DisplayName("refuses to advance backwards, preserving the monotonic contract")
        void fixedClockRefusesBackwards() {
            Clock.Fixed clock = Clock.fixed();
            assertThrows(IllegalArgumentException.class, () -> clock.advance(-1L));
        }

        @Test
        @DisplayName("wall-clock skew leaves the monotonic reading untouched")
        void wallClockSkewDoesNotAffectMonotonic() {
            Clock.Fixed clock = Clock.fixed(10_000L);
            clock.advance(100L);
            long monotonicBefore = clock.monotonicMillis();

            clock.skewWallClock(-5_000L);

            assertEquals(monotonicBefore, clock.monotonicMillis());
            assertNotEquals(10_100L, clock.epochMillis());
        }
    }
}
