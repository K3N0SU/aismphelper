package io.github.k3n0su.aismp.behavior.baseline;

import io.github.k3n0su.aismp.behavior.MetricId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionComparatorTest {

    private static final long HOUR = 60 * 60_000L;

    private static SessionRecord session(long startEpochMs, MetricId metric, double value) {
        Map<MetricId, Double> means = new EnumMap<>(MetricId.class);
        means.put(metric, value);
        return new SessionRecord(startEpochMs, startEpochMs + HOUR, HOUR, means, 0.0, false, 0.0);
    }

    private static List<SessionRecord> history(MetricId metric, int steady, double baseValue,
                                              double jitter, double... tail) {
        Random random = new Random(42);
        List<SessionRecord> records = new ArrayList<>();
        long start = 1_700_000_000_000L;

        for (int i = 0; i < steady; i++) {
            records.add(session(start + i * 24 * HOUR, metric,
                    baseValue + random.nextGaussian() * jitter));
        }
        for (int i = 0; i < tail.length; i++) {
            records.add(session(start + (steady + i) * 24 * HOUR, metric, tail[i]));
        }
        return records;
    }

    @Nested
    @DisplayName("shape of a change")
    class Shape {

        @Test
        @DisplayName("a steady player shows no notable shift")
        void steadyPlayerShowsNothing() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 10, 0.30, 0.03));

            assertTrue(comparison.hasEnoughHistory());
            assertTrue(comparison.notableShifts().isEmpty(),
                    "an ordinary player must not be reported as having changed: "
                            + comparison.notableShifts());
        }

        @Test
        @DisplayName("a step change across several sessions is reported as persisted")
        void stepChangeIsPersisted() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 10, 0.30, 0.03, 0.05, 0.05, 0.05));

            var shifts = comparison.notableShifts();
            assertFalse(shifts.isEmpty(), "a change from 0.30 to 0.05 must be noticed");
            assertEquals(MetricId.CLICK_INTERVAL_CV, shifts.get(0).metric());
            assertTrue(shifts.get(0).persisted(),
                    "three consecutive sessions at the new value is a step change, not a one-off");
            assertTrue(comparison.hasPersistentChange());
            assertTrue(shifts.get(0).sigma() < 0, "the value fell, so sigma should be negative");
        }

        @Test
        @DisplayName("a single unusual session is reported but not as persisted")
        void spikeIsNotPersisted() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 10, 0.30, 0.03, 0.05));

            var shifts = comparison.notableShifts();
            assertFalse(shifts.isEmpty(), "a large one-off deviation should still be surfaced");
            assertFalse(shifts.get(0).persisted(),
                    "one session cannot establish that behaviour changed");
            assertFalse(comparison.hasPersistentChange());
            assertTrue(shifts.get(0).describe().contains("one-off"),
                    "the description must say it may be a one-off: " + shifts.get(0).describe());
        }

        @Test
        @DisplayName("a change in the other direction is described as higher, not lower")
        void directionIsReported() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 10, 0.10, 0.01, 0.40, 0.40, 0.40));

            var shift = comparison.notableShifts().get(0);
            assertTrue(shift.sigma() > 0);
            assertTrue(shift.describe().contains("higher"),
                    "direction must be stated correctly: " + shift.describe());
        }
    }

    @Nested
    @DisplayName("guards")
    class Guards {

        @Test
        @DisplayName("too little history says so rather than producing a confident number")
        void insufficientHistoryIsStated() {
            var none = SessionComparator.compareLatest(List.of());
            assertFalse(none.hasEnoughHistory());
            assertTrue(none.notableShifts().isEmpty());
            assertTrue(none.note().toLowerCase().contains("nothing to compare"),
                    "the note must explain why there is no answer: " + none.note());

            var one = SessionComparator.compareLatest(
                    List.of(session(1_700_000_000_000L, MetricId.CLICK_INTERVAL_CV, 0.3)));
            assertFalse(one.hasEnoughHistory());
        }

        @Test
        @DisplayName("two prior sessions compares but flags itself as too thin to trust")
        void thinHistoryIsCaveated() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 2, 0.30, 0.01, 0.05));

            assertFalse(comparison.hasEnoughHistory(),
                    "two prior sessions is below the confidence threshold");
            assertTrue(comparison.note().toLowerCase().contains("too few"),
                    "the note must caveat a thin history: " + comparison.note());
        }

        @Test
        @DisplayName("sessions too short to be meaningful are excluded")
        void shortSessionsExcluded() {
            Map<MetricId, Double> means = new EnumMap<>(MetricId.class);
            means.put(MetricId.CLICK_INTERVAL_CV, 0.05);
            List<SessionRecord> records = new ArrayList<>(
                    history(MetricId.CLICK_INTERVAL_CV, 5, 0.30, 0.02));
            records.add(new SessionRecord(1_800_000_000_000L, 1_800_000_060_000L, 60_000L,
                    means, 0.0, false, 0.0));

            var comparison = SessionComparator.compareLatest(records);

            assertEquals(4, comparison.historicalSessions());
            assertTrue(comparison.notableShifts().isEmpty(),
                    "a one-minute session must not be treated as the latest session");
        }

        @Test
        @DisplayName("a metric measured in only one prior session is not compared")
        void metricNeedsTwoPriorSessions() {
            List<SessionRecord> records = new ArrayList<>();
            records.add(session(1_700_000_000_000L, MetricId.CLICK_INTERVAL_CV, 0.30));
            records.add(session(1_700_086_400_000L, MetricId.CLICK_INTERVAL_CV, 0.05));

            var comparison = SessionComparator.compareLatest(records);
            assertTrue(comparison.notableShifts().isEmpty(),
                    "one prior value is not a distribution to compare against");
        }

        @Test
        @DisplayName("identical prior sessions do not produce an infinite sigma")
        void zeroVarianceIsHandled() {
            List<SessionRecord> records = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                records.add(session(1_700_000_000_000L + i * HOUR * 24,
                        MetricId.CLICK_INTERVAL_CV, 0.30));
            }
            records.add(session(1_700_000_000_000L + 7 * HOUR * 24,
                    MetricId.CLICK_INTERVAL_CV, 0.3001));

            var comparison = SessionComparator.compareLatest(records);
            for (var shift : comparison.shifts()) {
                assertTrue(Double.isFinite(shift.sigma()),
                        "sigma must stay finite when prior sessions have no spread");
            }
        }

        @Test
        @DisplayName("a non-finite metric value is dropped rather than poisoning the comparison")
        void nonFiniteValuesDropped() {
            Map<MetricId, Double> means = new EnumMap<>(MetricId.class);
            means.put(MetricId.CLICK_INTERVAL_CV, Double.NaN);
            means.put(MetricId.AIM_SMOOTHNESS, Double.POSITIVE_INFINITY);

            SessionRecord record = new SessionRecord(1L, 2L, HOUR, means, 0, false, 0);
            assertTrue(record.metricMeans().isEmpty(),
                    "NaN and infinity arise from unmeasured metrics and must not be stored");
        }
    }

    @Nested
    @DisplayName("the prompt digest")
    class Digest {

        @Test
        @DisplayName("carries the never-punish caveat and respects its length ceiling")
        void digestIsBoundedAndCaveated() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 10, 0.30, 0.03, 0.05, 0.05, 0.05));

            String digest = SessionComparator.toPromptDigest(comparison, 4000);
            assertTrue(digest.toLowerCase().contains("not evidence of cheating"),
                    "the digest must carry the caveat wherever it goes: " + digest);
            assertTrue(digest.contains("persisted"), "a step change should be described as such");

            assertTrue(SessionComparator.toPromptDigest(comparison, 80).length() <= 83);
        }

        @Test
        @DisplayName("says plainly when nothing changed")
        void digestReportsNoChange() {
            var comparison = SessionComparator.compareLatest(
                    history(MetricId.CLICK_INTERVAL_CV, 10, 0.30, 0.03));

            assertTrue(SessionComparator.toPromptDigest(comparison, 4000)
                    .contains("Nothing changed noticeably"));
        }
    }
}
