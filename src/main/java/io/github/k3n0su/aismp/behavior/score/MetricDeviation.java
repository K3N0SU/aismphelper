package io.github.k3n0su.aismp.behavior.score;

import io.github.k3n0su.aismp.behavior.MetricId;

import java.util.Locale;

public record MetricDeviation(
        MetricId metric,
        double recentValue,
        double baselineMean,
        double baselineStdDev,
        double signedZScore,
        double suspicion,
        long sampleCount,
        String gateReason
) {

    public MetricDeviation {
        gateReason = gateReason == null ? "" : gateReason;
    }

    public boolean isContributing() {
        return gateReason.isEmpty();
    }

    public boolean isNotable() {
        return isContributing() && suspicion >= 1.5;
    }

    public String toReason() {
        if (!isContributing()) {
            return metric.label() + ": " + gateReason;
        }
        String magnitude = describeMagnitude();
        String direction = signedZScore < 0 ? "lower" : "higher";

        return String.format(Locale.ROOT,
                "Their %s is %s %s than usual for them (%s, now %.3f against their usual %.3f)",
                metric.plainDescription(), magnitude, direction,
                describeDeviation(), recentValue, baselineMean);
    }

    private String describeMagnitude() {
        double absolute = Math.abs(signedZScore);
        if (absolute >= 4.0) {
            return "dramatically";
        }
        if (absolute >= 3.0) {
            return "far";
        }
        if (absolute >= 2.0) {
            return "clearly";
        }
        return "somewhat";
    }

    private String describeDeviation() {
        return String.format(Locale.ROOT, "%.1f standard deviations, %d samples",
                Math.abs(signedZScore), sampleCount);
    }

    public String toTableRow() {
        if (!isContributing()) {
            return String.format(Locale.ROOT, "%-26s  %s", metric.name().toLowerCase(Locale.ROOT),
                    gateReason);
        }
        return String.format(Locale.ROOT,
                "%-26s  now %8.3f  usual %8.3f +/- %.3f  z %+5.1f  n=%d",
                metric.name().toLowerCase(Locale.ROOT), recentValue, baselineMean,
                baselineStdDev, signedZScore, sampleCount);
    }

    public static MetricDeviation gated(MetricId metric, long sampleCount, String reason) {
        return new MetricDeviation(metric, 0, 0, 0, 0, 0, sampleCount, reason);
    }
}
