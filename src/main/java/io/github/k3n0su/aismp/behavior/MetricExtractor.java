package io.github.k3n0su.aismp.behavior;

import io.github.k3n0su.aismp.util.MathUtil;

import java.util.EnumMap;
import java.util.Map;

public final class MetricExtractor {

    public static final long WINDOW_MS = 30_000;

    private static final int MIN_TIMING_SAMPLES = 12;

    private static final int MIN_ROTATION_SAMPLES = 40;

    private MetricExtractor() {
    }

    public static Map<MetricId, Double> extract(PlayerSession session, long nowMs) {
        Map<MetricId, Double> out = new EnumMap<>(MetricId.class);

        extractClickMetrics(session, nowMs, out);
        extractAimMetrics(session, out);
        extractReactionMetrics(session, nowMs, out);
        extractMovementMetrics(session, nowMs, out);
        extractBuildingMetrics(session, nowMs, out);
        extractMiningMetrics(session, nowMs, out);
        extractInventoryMetrics(session, nowMs, out);
        extractProjectileMetrics(session, out);

        return out;
    }

    private static void extractClickMetrics(PlayerSession session, long nowMs,
                                            Map<MetricId, Double> out) {
        double[] intervals = session.swingIntervals(nowMs, WINDOW_MS);
        if (intervals.length < MIN_TIMING_SAMPLES) {
            return;
        }

        out.put(MetricId.CLICK_INTERVAL_CV, coefficientOfVariation(intervals));
        out.put(MetricId.CLICK_INTERVAL_ENTROPY, normalisedEntropy(intervals, 12));

        double meanInterval = mean(intervals);
        if (meanInterval > 0) {
            out.put(MetricId.CLICK_RATE, 1000.0 / meanInterval);
        }
        out.put(MetricId.CLICK_TICK_ALIGNMENT, tickAlignment(intervals));
    }

    private static void extractAimMetrics(PlayerSession session, Map<MetricId, Double> out) {
        double[] accelerations = session.yawAccelerations();
        double[] deltas = session.yawDeltas();

        if (accelerations.length >= MIN_ROTATION_SAMPLES) {
            out.put(MetricId.AIM_SMOOTHNESS, coefficientOfVariation(accelerations));
        }

        if (deltas.length >= MIN_ROTATION_SAMPLES) {
            out.put(MetricId.ROTATION_SPEED, mean(deltas));
            out.put(MetricId.AIM_LINEARITY, MathUtil.linearFitR2(deltas));

            float[] asFloats = new float[deltas.length];
            for (int i = 0; i < deltas.length; i++) {
                asFloats[i] = (float) deltas[i];
            }
            long quantum = MathUtil.rotationGcd(asFloats, asFloats.length);
            if (quantum > 0) {
                out.put(MetricId.AIM_QUANTUM, Math.log10(quantum));
            }
        }
    }

    private static void extractReactionMetrics(PlayerSession session, long nowMs,
                                               Map<MetricId, Double> out) {
        double[] reactions = session.reactionTimes(nowMs, WINDOW_MS);
        if (reactions.length < 8) {
            return;
        }
        out.put(MetricId.REACTION_TIME, mean(reactions));
        out.put(MetricId.REACTION_CV, coefficientOfVariation(reactions));
    }

    private static void extractMovementMetrics(PlayerSession session, long nowMs,
                                               Map<MetricId, Double> out) {
        double[] speeds = session.horizontalSpeeds();
        if (speeds.length >= MIN_ROTATION_SAMPLES) {
            out.put(MetricId.MOVEMENT_CONSISTENCY, coefficientOfVariation(speeds));
        }

        double[] resets = session.sprintResetIntervals(nowMs, WINDOW_MS);
        if (resets.length >= 8) {
            out.put(MetricId.SPRINT_RESET_CV, coefficientOfVariation(resets));
        }

        double jumpRate = session.jumpsPerMinute(nowMs);
        if (jumpRate > 0) {
            out.put(MetricId.JUMP_RATE, jumpRate);
        }
    }

    private static void extractBuildingMetrics(PlayerSession session, long nowMs,
                                               Map<MetricId, Double> out) {
        double[] placements = session.blockPlaceIntervals(nowMs, WINDOW_MS);
        if (placements.length >= MIN_TIMING_SAMPLES) {
            out.put(MetricId.BLOCK_PLACE_CV, coefficientOfVariation(placements));
        }

        double[] headings = session.bridgeHeadings();
        if (headings.length >= 10) {
            double spread = circularSpread(headings);
            out.put(MetricId.BRIDGE_STRAIGHTNESS, 1.0 / (1.0 + spread));
        }
    }

    private static void extractMiningMetrics(PlayerSession session, long nowMs,
                                             Map<MetricId, Double> out) {
        double[] breaks = session.blockBreakIntervals(nowMs, WINDOW_MS);
        if (breaks.length >= MIN_TIMING_SAMPLES) {
            out.put(MetricId.MINING_RHYTHM_CV, coefficientOfVariation(breaks));
        }
        double oreFraction = session.oreFraction();
        if (oreFraction >= 0) {
            out.put(MetricId.ORE_DIRECTNESS, oreFraction);
        }
    }

    private static void extractInventoryMetrics(PlayerSession session, long nowMs,
                                                Map<MetricId, Double> out) {
        double[] clicks = session.inventoryClickIntervals(nowMs, WINDOW_MS);
        if (clicks.length >= 10) {
            out.put(MetricId.INVENTORY_CLICK_CV, coefficientOfVariation(clicks));
        }
    }

    private static void extractProjectileMetrics(PlayerSession session, Map<MetricId, Double> out) {
        double accuracy = session.projectileAccuracy();
        if (accuracy >= 0) {
            out.put(MetricId.PROJECTILE_ACCURACY, accuracy);
        }
    }

    static double mean(double[] values) {
        if (values.length == 0) {
            return 0.0;
        }
        double total = 0;
        for (double value : values) {
            total += value;
        }
        return total / values.length;
    }

    static double coefficientOfVariation(double[] values) {
        if (values.length < 2) {
            return 0.0;
        }
        double average = mean(values);
        if (average <= 0) {
            return 0.0;
        }
        double sumSquares = 0;
        for (double value : values) {
            double delta = value - average;
            sumSquares += delta * delta;
        }
        double stdDev = Math.sqrt(sumSquares / (values.length - 1));
        return stdDev / average;
    }

    static double normalisedEntropy(double[] values, int bins) {
        if (values.length < bins || bins < 2) {
            return 1.0;
        }
        double minimum = Double.POSITIVE_INFINITY;
        double maximum = Double.NEGATIVE_INFINITY;
        for (double value : values) {
            minimum = Math.min(minimum, value);
            maximum = Math.max(maximum, value);
        }
        if (maximum - minimum <= 0) {
            return 0.0;
        }

        int[] counts = new int[bins];
        double width = (maximum - minimum) / bins;
        for (double value : values) {
            int bin = (int) ((value - minimum) / width);
            counts[Math.min(bins - 1, Math.max(0, bin))]++;
        }

        double entropy = 0;
        for (int count : counts) {
            if (count > 0) {
                double probability = count / (double) values.length;
                entropy -= probability * Math.log(probability);
            }
        }
        return entropy / Math.log(bins);
    }

    static double tickAlignment(double[] intervals) {
        if (intervals.length == 0) {
            return 0.0;
        }
        int aligned = 0;
        for (double interval : intervals) {
            double remainder = interval % 50.0;
            if (remainder <= 4.0 || remainder >= 46.0) {
                aligned++;
            }
        }
        return aligned / (double) intervals.length;
    }

    static double circularSpread(double[] headings) {
        if (headings.length < 2) {
            return 0.0;
        }
        double sumSin = 0;
        double sumCos = 0;
        for (double heading : headings) {
            double radians = Math.toRadians(heading);
            sumSin += Math.sin(radians);
            sumCos += Math.cos(radians);
        }
        double resultantLength = Math.sqrt(sumSin * sumSin + sumCos * sumCos) / headings.length;
        if (resultantLength >= 1.0) {
            return 0.0;
        }
        return Math.toDegrees(Math.sqrt(-2.0 * Math.log(Math.max(1e-12, resultantLength))));
    }
}
