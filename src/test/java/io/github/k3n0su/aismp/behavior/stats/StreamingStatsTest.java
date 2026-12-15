package io.github.k3n0su.aismp.behavior.stats;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamingStatsTest {

    @Nested
    @DisplayName("Welford")
    class WelfordTests {

        @Test
        @DisplayName("matches a textbook calculation on a known series")
        void matchesKnownValues() {
            Welford welford = new Welford();
            for (double value : new double[]{2, 4, 4, 4, 5, 5, 7, 9}) {
                welford.add(value);
            }
            assertEquals(8, welford.count());
            assertEquals(5.0, welford.mean(), 1e-9);
            assertEquals(4.571428571, welford.variance(), 1e-6);
            assertEquals(2.13808993, welford.stdDev(), 1e-6);
            assertEquals(2.0, welford.min());
            assertEquals(9.0, welford.max());
        }

        @Test
        @DisplayName("stays accurate on large offset values where the naive formula fails")
        void numericallyStable() {
            Welford welford = new Welford();
            double offset = 1e9;
            for (double value : new double[]{4, 7, 13, 16}) {
                welford.add(offset + value);
            }
            assertEquals(30.0, welford.variance(), 1e-6);
            assertTrue(welford.variance() > 0, "variance must never come out negative");
        }

        @Test
        @DisplayName("coefficient of variation separates a metronome from a human")
        void coefficientOfVariationDiscriminates() {
            Welford machine = new Welford();
            for (int i = 0; i < 200; i++) {
                machine.add(100.0 + (i % 2 == 0 ? 0.4 : -0.4));
            }

            Welford human = new Welford();
            Random random = new Random(42);
            for (int i = 0; i < 200; i++) {
                human.add(100.0 + random.nextGaussian() * 22.0);
            }

            assertTrue(machine.coefficientOfVariation() < 0.02,
                    "near-perfect regularity should give a CV near zero, got "
                            + machine.coefficientOfVariation());
            assertTrue(human.coefficientOfVariation() > 0.1,
                    "human variation should be clearly higher, got " + human.coefficientOfVariation());
        }

        @Test
        @DisplayName("ignores non-finite samples instead of poisoning the baseline")
        void ignoresNonFinite() {
            Welford welford = new Welford();
            welford.add(10.0);
            welford.add(Double.NaN);
            welford.add(Double.POSITIVE_INFINITY);
            welford.add(20.0);

            assertEquals(2, welford.count());
            assertEquals(15.0, welford.mean(), 1e-9);
            assertTrue(Double.isFinite(welford.stdDev()));
        }

        @Test
        @DisplayName("degenerate cases return zero rather than NaN or infinity")
        void degenerateCasesAreSafe() {
            Welford empty = new Welford();
            assertEquals(0.0, empty.mean());
            assertEquals(0.0, empty.variance());
            assertEquals(0.0, empty.coefficientOfVariation());
            assertEquals(0.0, empty.zScore(5.0));

            Welford single = new Welford();
            single.add(7.0);
            assertEquals(0.0, single.variance(), "variance is undefined for one sample");
            assertEquals(0.0, single.zScore(100.0), "no spread means no meaningful deviation");

            Welford negativeMean = new Welford();
            negativeMean.add(-5.0);
            negativeMean.add(-7.0);
            assertEquals(0.0, negativeMean.coefficientOfVariation(),
                    "CV is meaningless for a non-positive mean");
        }

        @Test
        @DisplayName("zero spread yields a zero z-score, not infinity")
        void zeroSpreadDoesNotFlagEveryone() {
            Welford identical = new Welford();
            for (int i = 0; i < 50; i++) {
                identical.add(100.0);
            }
            assertEquals(0.0, identical.zScore(500.0));
        }

        @Test
        @DisplayName("z-scores are correct for a known distribution")
        void zScoresAreCorrect() {
            Welford welford = new Welford();
            for (double value : new double[]{2, 4, 4, 4, 5, 5, 7, 9}) {
                welford.add(value);
            }
            assertEquals(0.0, welford.zScore(5.0), 1e-9);
            assertEquals(1.0, welford.zScore(5.0 + welford.stdDev()), 1e-9);
            assertEquals(-2.0, welford.zScore(5.0 - 2 * welford.stdDev()), 1e-9);
        }

        @Test
        @DisplayName("merging matches folding every sample in directly")
        void mergeMatchesSequential() {
            double[] first = {1, 2, 3, 4, 5};
            double[] second = {10, 20, 30};

            Welford combined = new Welford();
            Arrays.stream(first).forEach(combined::add);
            Arrays.stream(second).forEach(combined::add);

            Welford a = new Welford();
            Arrays.stream(first).forEach(a::add);
            Welford b = new Welford();
            Arrays.stream(second).forEach(b::add);
            a.merge(b);

            assertEquals(combined.count(), a.count());
            assertEquals(combined.mean(), a.mean(), 1e-9);
            assertEquals(combined.variance(), a.variance(), 1e-9);
        }

        @Test
        @DisplayName("merging an empty accumulator changes nothing")
        void mergeEmptyIsNoOp() {
            Welford welford = new Welford();
            welford.add(5.0);
            welford.add(15.0);
            double meanBefore = welford.mean();

            welford.merge(new Welford());
            welford.merge(null);

            assertEquals(2, welford.count());
            assertEquals(meanBefore, welford.mean());
        }

        @Test
        @DisplayName("persisted state restores exactly")
        void restoresExactly() {
            Welford original = new Welford();
            Random random = new Random(7);
            for (int i = 0; i < 500; i++) {
                original.add(random.nextGaussian() * 12 + 60);
            }

            Welford restored = new Welford(original.count(), original.mean(),
                    original.sumSquaredDeltas(), original.min(), original.max());

            assertEquals(original.count(), restored.count());
            assertEquals(original.mean(), restored.mean(), 1e-12);
            assertEquals(original.variance(), restored.variance(), 1e-12);

            original.add(42.0);
            restored.add(42.0);
            assertEquals(original.mean(), restored.mean(), 1e-12);
            assertEquals(original.variance(), restored.variance(), 1e-12);
        }
    }

    @Nested
    @DisplayName("P2Quantile")
    class P2Tests {

        private static double exact(double[] values, double quantile) {
            double[] sorted = values.clone();
            Arrays.sort(sorted);
            int index = (int) Math.ceil(quantile * sorted.length) - 1;
            return sorted[Math.max(0, Math.min(sorted.length - 1, index))];
        }

        @Test
        @DisplayName("estimates the median of a uniform sample closely")
        void estimatesMedian() {
            Random random = new Random(11);
            double[] values = new double[5000];
            P2Quantile median = new P2Quantile(0.5);
            for (int i = 0; i < values.length; i++) {
                values[i] = random.nextDouble() * 100;
                median.add(values[i]);
            }
            assertEquals(exact(values, 0.5), median.estimate(), 2.0);
        }

        @Test
        @DisplayName("estimates an upper percentile closely")
        void estimatesUpperPercentile() {
            Random random = new Random(13);
            double[] values = new double[5000];
            P2Quantile p95 = new P2Quantile(0.95);
            for (int i = 0; i < values.length; i++) {
                values[i] = random.nextGaussian() * 20 + 100;
                p95.add(values[i]);
            }
            assertEquals(exact(values, 0.95), p95.estimate(), 3.0);
        }

        @Test
        @DisplayName("handles a constant series without diverging")
        void handlesConstantSeries() {
            P2Quantile quantile = new P2Quantile(0.5);
            for (int i = 0; i < 500; i++) {
                quantile.add(42.0);
            }
            assertEquals(42.0, quantile.estimate(), 1e-9);
        }

        @Test
        @DisplayName("handles a monotonically increasing series")
        void handlesMonotonicSeries() {
            P2Quantile quantile = new P2Quantile(0.5);
            for (int i = 1; i <= 1000; i++) {
                quantile.add(i);
            }
            assertEquals(500.0, quantile.estimate(), 60.0);
        }

        @Test
        @DisplayName("gives a usable answer before the markers initialise")
        void worksBelowFiveSamples() {
            P2Quantile quantile = new P2Quantile(0.5);
            assertEquals(0.0, quantile.estimate(), "nothing observed yet");

            quantile.add(10.0);
            quantile.add(30.0);
            quantile.add(20.0);
            assertTrue(quantile.estimate() >= 10.0 && quantile.estimate() <= 30.0);
            assertFalse(quantile.isReliable(), "three samples is not a reliable quantile");
        }

        @Test
        @DisplayName("ignores non-finite observations")
        void ignoresNonFinite() {
            P2Quantile quantile = new P2Quantile(0.5);
            for (int i = 0; i < 100; i++) {
                quantile.add(50.0);
            }
            quantile.add(Double.NaN);
            quantile.add(Double.NEGATIVE_INFINITY);

            assertEquals(100, quantile.count(), "non-finite values must not be counted");
            assertTrue(Double.isFinite(quantile.estimate()));
        }

        @Test
        @DisplayName("restores to an identical state and continues identically")
        void restoreEquivalence() {
            Random random = new Random(17);
            P2Quantile original = new P2Quantile(0.5);
            for (int i = 0; i < 1000; i++) {
                original.add(random.nextGaussian() * 15 + 80);
            }

            P2Quantile restored = P2Quantile.restore(original.snapshot());

            assertEquals(original.count(), restored.count());
            assertEquals(original.estimate(), restored.estimate(), 1e-12,
                    "a restored estimator must report the same value");

            Random continuation = new Random(23);
            for (int i = 0; i < 500; i++) {
                double value = continuation.nextGaussian() * 15 + 80;
                original.add(value);
                restored.add(value);
            }
            assertEquals(original.estimate(), restored.estimate(), 1e-12,
                    "restored estimator diverged, so the snapshot is lossy");
            assertEquals(original.count(), restored.count());
        }

        @Test
        @DisplayName("restore-equivalence holds before the markers have initialised")
        void restoreEquivalenceWhilePartial() {
            P2Quantile original = new P2Quantile(0.5);
            original.add(3.0);
            original.add(1.0);
            original.add(2.0);

            P2Quantile restored = P2Quantile.restore(original.snapshot());
            assertEquals(original.count(), restored.count());

            original.add(4.0);
            original.add(5.0);
            restored.add(4.0);
            restored.add(5.0);
            assertEquals(original.estimate(), restored.estimate(), 1e-12);
        }

        @Test
        @DisplayName("rejects a quantile outside the open unit interval")
        void rejectsBadTarget() {
            assertThrows(IllegalArgumentException.class, () -> new P2Quantile(0.0));
            assertThrows(IllegalArgumentException.class, () -> new P2Quantile(1.0));
            assertThrows(IllegalArgumentException.class, () -> new P2Quantile(-0.5));
            assertThrows(IllegalArgumentException.class, () -> new P2Quantile(1.5));
        }
    }

    @Nested
    @DisplayName("Ewma")
    class EwmaTests {

        @Test
        @DisplayName("initialises to the first observation rather than blending from zero")
        void firstObservationInitialises() {
            Ewma ewma = new Ewma(10);
            ewma.add(100.0);
            assertEquals(100.0, ewma.value(), 1e-9);
        }

        @Test
        @DisplayName("halves an old observation's influence over one half-life")
        void respectsHalfLife() {
            Ewma ewma = new Ewma(10);
            ewma.add(100.0);
            for (int i = 0; i < 10; i++) {
                ewma.add(0.0);
            }
            assertEquals(50.0, ewma.value(), 5.0);
        }

        @Test
        @DisplayName("converges on a steady input")
        void convergesOnSteadyInput() {
            Ewma ewma = new Ewma(20);
            ewma.add(0.0);
            for (int i = 0; i < 500; i++) {
                ewma.add(75.0);
            }
            assertEquals(75.0, ewma.value(), 0.1);
        }

        @Test
        @DisplayName("follows recent behaviour faster than a long-run mean does")
        void followsRecentBehaviour() {
            Ewma recent = new Ewma(20);
            Welford lifetime = new Welford();

            for (int i = 0; i < 500; i++) {
                recent.add(100.0);
                lifetime.add(100.0);
            }
            for (int i = 0; i < 60; i++) {
                recent.add(20.0);
                lifetime.add(20.0);
            }

            assertTrue(recent.value() < 35.0,
                    "the EWMA should have largely followed the change, got " + recent.value());
            assertTrue(lifetime.mean() > 90.0,
                    "the lifetime mean should barely have moved, got " + lifetime.mean());
            assertTrue(lifetime.mean() - recent.value() > 50.0,
                    "the divergence between recent and lifetime behaviour is what gets detected");
        }

        @Test
        @DisplayName("reports whether it has warmed up")
        void reportsWarmUp() {
            Ewma ewma = new Ewma(10);
            assertFalse(ewma.isWarmedUp());
            for (int i = 0; i < 9; i++) {
                ewma.add(5.0);
            }
            assertFalse(ewma.isWarmedUp(), "below one half-life it still reflects its initialisation");
            ewma.add(5.0);
            assertTrue(ewma.isWarmedUp());
        }

        @Test
        @DisplayName("ignores non-finite observations")
        void ignoresNonFinite() {
            Ewma ewma = new Ewma(10);
            ewma.add(50.0);
            ewma.add(Double.NaN);
            assertEquals(50.0, ewma.value(), 1e-9);
            assertEquals(1, ewma.count());
        }

        @Test
        @DisplayName("restores and continues identically")
        void restoresExactly() {
            Ewma original = new Ewma(15);
            Random random = new Random(29);
            for (int i = 0; i < 200; i++) {
                original.add(random.nextDouble() * 50);
            }

            Ewma restored = new Ewma(15, original.value(), original.count());
            assertEquals(original.value(), restored.value(), 1e-12);

            original.add(99.0);
            restored.add(99.0);
            assertEquals(original.value(), restored.value(), 1e-12);
        }

        @Test
        @DisplayName("rejects a non-positive half-life")
        void rejectsBadHalfLife() {
            assertThrows(IllegalArgumentException.class, () -> new Ewma(0));
            assertThrows(IllegalArgumentException.class, () -> new Ewma(-5));
        }
    }
}
