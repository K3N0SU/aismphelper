package io.github.k3n0su.aismp.behavior.baseline;

import io.github.k3n0su.aismp.behavior.MetricId;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

public record SessionRecord(
        long startEpochMs,
        long endEpochMs,
        long durationMs,
        Map<MetricId, Double> metricMeans,
        double peakConfidence,
        boolean wasFlagged,
        double laggyFraction
) {

    public static final long MINIMUM_USEFUL_MS = 5 * 60_000L;

    public SessionRecord {
        Map<MetricId, Double> copy = new EnumMap<>(MetricId.class);
        if (metricMeans != null) {
            metricMeans.forEach((metric, value) -> {
                if (metric != null && value != null && Double.isFinite(value)) {
                    copy.put(metric, value);
                }
            });
        }
        metricMeans = Map.copyOf(copy);
    }

    public boolean isUseful() {
        return durationMs >= MINIMUM_USEFUL_MS && !metricMeans.isEmpty();
    }

    public java.util.Optional<Double> mean(MetricId metric) {
        return java.util.Optional.ofNullable(metricMeans.get(metric));
    }

    public long durationMinutes() {
        return durationMs / 60_000L;
    }

    public String describe() {
        return String.format(Locale.ROOT, "%s, %d min, peak %.0f%%%s%s",
                java.time.Instant.ofEpochMilli(startEpochMs)
                        .atZone(java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                durationMinutes(), peakConfidence * 100,
                wasFlagged ? ", ALERTED" : "",
                laggyFraction > 0.25
                        ? String.format(Locale.ROOT, ", %.0f%% laggy", laggyFraction * 100)
                        : "");
    }
}
