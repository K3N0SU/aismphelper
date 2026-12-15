package io.github.k3n0su.aismp.behavior.score;

import io.github.k3n0su.aismp.behavior.MetricId;

import java.util.EnumMap;
import java.util.Map;

public final class FeedbackWeights {

    private static final double MINIMUM_WEIGHT = 0.4;

    private static final double MAXIMUM_WEIGHT = 1.6;

    private static final double ADJUSTMENT = 0.05;

    private final Map<MetricId, Double> weights = new EnumMap<>(MetricId.class);
    private final Map<MetricId, int[]> counts = new EnumMap<>(MetricId.class);

    public FeedbackWeights() {
    }

    public double weightFor(MetricId metric) {
        return weights.getOrDefault(metric, 1.0);
    }

    public void recordConfirmed(Iterable<MetricId> contributingMetrics) {
        for (MetricId metric : contributingMetrics) {
            adjust(metric, ADJUSTMENT);
            tally(metric, 0);
        }
    }

    public void recordDismissed(Iterable<MetricId> contributingMetrics) {
        for (MetricId metric : contributingMetrics) {
            adjust(metric, -ADJUSTMENT);
            tally(metric, 1);
        }
    }

    private void adjust(MetricId metric, double delta) {
        double current = weightFor(metric);
        double adjusted = Math.max(MINIMUM_WEIGHT, Math.min(MAXIMUM_WEIGHT, current + delta));
        weights.put(metric, adjusted);
    }

    private void tally(MetricId metric, int index) {
        int[] tally = counts.computeIfAbsent(metric, key -> new int[2]);
        tally[index]++;
    }

    public int confirmedCount(MetricId metric) {
        int[] tally = counts.get(metric);
        return tally == null ? 0 : tally[0];
    }

    public int dismissedCount(MetricId metric) {
        int[] tally = counts.get(metric);
        return tally == null ? 0 : tally[1];
    }

    public void restore(MetricId metric, double weight, int confirmed, int dismissed) {
        weights.put(metric, Math.max(MINIMUM_WEIGHT, Math.min(MAXIMUM_WEIGHT, weight)));
        counts.put(metric, new int[]{confirmed, dismissed});
    }

    public Map<MetricId, Double> adjusted() {
        Map<MetricId, Double> out = new EnumMap<>(MetricId.class);
        weights.forEach((metric, weight) -> {
            if (Math.abs(weight - 1.0) > 1e-9) {
                out.put(metric, weight);
            }
        });
        return out;
    }

    public boolean hasFeedback() {
        return !counts.isEmpty();
    }

    public String describe(MetricId metric) {
        double weight = weightFor(metric);
        int confirmed = confirmedCount(metric);
        int dismissed = dismissedCount(metric);

        if (confirmed == 0 && dismissed == 0) {
            return metric.name().toLowerCase(java.util.Locale.ROOT) + ": neutral, no feedback yet";
        }
        String trend = weight > 1.0 ? "trusted more" : weight < 1.0 ? "trusted less" : "neutral";
        return String.format(java.util.Locale.ROOT,
                "%s: weight %.2f (%s) from %d confirmed, %d dismissed",
                metric.name().toLowerCase(java.util.Locale.ROOT), weight, trend, confirmed, dismissed);
    }

    public static double minimumWeight() {
        return MINIMUM_WEIGHT;
    }

    public static double maximumWeight() {
        return MAXIMUM_WEIGHT;
    }
}
