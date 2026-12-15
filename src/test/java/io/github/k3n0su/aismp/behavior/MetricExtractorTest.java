package io.github.k3n0su.aismp.behavior;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricExtractorTest {

    @Test
    @DisplayName("mean and coefficient of variation match hand calculation")
    void basicStatistics() {
        double[] values = {10, 20, 30, 40, 50};
        assertEquals(30.0, MetricExtractor.mean(values), 1e-9);
        assertEquals(15.8113883 / 30.0, MetricExtractor.coefficientOfVariation(values), 1e-6);
    }

    @Test
    @DisplayName("coefficient of variation separates a metronome from a human")
    void coefficientOfVariationDiscriminates() {
        double[] metronome = new double[200];
        java.util.Arrays.fill(metronome, 100.0);

        double[] human = new double[200];
        Random random = new Random(3);
        for (int i = 0; i < human.length; i++) {
            human[i] = 100 + random.nextGaussian() * 25;
        }

        assertEquals(0.0, MetricExtractor.coefficientOfVariation(metronome),
                "identical intervals have no relative spread at all");
        assertTrue(MetricExtractor.coefficientOfVariation(human) > 0.15,
                "human timing should show clear relative spread");
    }

    @Test
    @DisplayName("degenerate series return zero rather than NaN")
    void degenerateSeriesAreSafe() {
        assertEquals(0.0, MetricExtractor.mean(new double[0]));
        assertEquals(0.0, MetricExtractor.coefficientOfVariation(new double[0]));
        assertEquals(0.0, MetricExtractor.coefficientOfVariation(new double[]{5}));
        assertEquals(0.0, MetricExtractor.coefficientOfVariation(new double[]{-5, -10}));
    }

    @Test
    @DisplayName("entropy catches a two-value macro that variance does not")
    void entropyCatchesAlternatingMacro() {
        double[] alternating = new double[200];
        for (int i = 0; i < alternating.length; i++) {
            alternating[i] = i % 2 == 0 ? 80.0 : 120.0;
        }

        double[] varied = new double[200];
        Random random = new Random(5);
        for (int i = 0; i < varied.length; i++) {
            varied[i] = 80 + random.nextDouble() * 40;
        }

        double macroEntropy = MetricExtractor.normalisedEntropy(alternating, 12);
        double humanEntropy = MetricExtractor.normalisedEntropy(varied, 12);

        assertTrue(macroEntropy < 0.4,
                "two distinct values should give low entropy, got " + macroEntropy);
        assertTrue(humanEntropy > 0.85,
                "a spread of values should give high entropy, got " + humanEntropy);
        assertTrue(MetricExtractor.coefficientOfVariation(alternating) > 0.15,
                "which is exactly why entropy is measured separately");
    }

    @Test
    @DisplayName("identical values give zero entropy, the maximally suspicious reading")
    void identicalValuesGiveZeroEntropy() {
        double[] identical = new double[100];
        java.util.Arrays.fill(identical, 50.0);
        assertEquals(0.0, MetricExtractor.normalisedEntropy(identical, 12));
    }

    @Test
    @DisplayName("entropy returns the innocent value when there is too little data")
    void entropyDefaultsInnocent() {
        assertEquals(1.0, MetricExtractor.normalisedEntropy(new double[]{1, 2, 3}, 12));
        assertEquals(1.0, MetricExtractor.normalisedEntropy(new double[0], 12));
    }

    @Test
    @DisplayName("tick alignment detects intervals clustered on 50ms boundaries")
    void tickAlignmentDetectsClustering() {
        double[] tickAligned = {50, 100, 150, 200, 100, 50, 150, 100, 200, 50};
        double[] humanLike = {73, 118, 91, 164, 132, 87, 109, 156, 78, 143};

        assertEquals(1.0, MetricExtractor.tickAlignment(tickAligned), 1e-9);
        assertTrue(MetricExtractor.tickAlignment(humanLike) < 0.3,
                "human intervals should rarely land on tick boundaries");
    }

    @Test
    @DisplayName("tick alignment tolerates a few milliseconds of jitter")
    void tickAlignmentToleratesJitter() {
        double[] nearlyAligned = {52, 98, 151, 203, 47};
        assertEquals(1.0, MetricExtractor.tickAlignment(nearlyAligned), 1e-9);

        double[] clearlyOff = {75, 125, 175, 225, 25};
        assertEquals(0.0, MetricExtractor.tickAlignment(clearlyOff), 1e-9);
    }

    @Test
    @DisplayName("circular spread handles the wrap at north")
    void circularSpreadHandlesWrap() {
        double[] acrossNorth = {359, 0, 1, 358, 2};
        double[] genuinelyScattered = {0, 90, 180, 270, 45};

        double tightSpread = MetricExtractor.circularSpread(acrossNorth);
        double wideSpread = MetricExtractor.circularSpread(genuinelyScattered);

        assertTrue(tightSpread < 5.0,
                "headings within a few degrees of north should be tight, got " + tightSpread);
        assertTrue(wideSpread > tightSpread * 5,
                "genuinely scattered headings should be far wider, got " + wideSpread);
    }

    @Test
    @DisplayName("a perfectly straight run has zero angular spread")
    void straightRunHasNoSpread() {
        double[] identical = new double[20];
        java.util.Arrays.fill(identical, 45.0);
        assertEquals(0.0, MetricExtractor.circularSpread(identical), 1e-6);
    }

    @Test
    @DisplayName("circular spread handles degenerate input")
    void circularSpreadDegenerate() {
        assertEquals(0.0, MetricExtractor.circularSpread(new double[0]));
        assertEquals(0.0, MetricExtractor.circularSpread(new double[]{90}));
        assertTrue(Double.isFinite(MetricExtractor.circularSpread(new double[]{0, 180})));
    }
}
