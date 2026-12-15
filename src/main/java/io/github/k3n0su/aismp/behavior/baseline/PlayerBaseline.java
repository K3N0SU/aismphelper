package io.github.k3n0su.aismp.behavior.baseline;

import io.github.k3n0su.aismp.behavior.MetricId;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

public final class PlayerBaseline {

    private final UUID playerId;
    private final Map<MetricId, MetricBaseline> metrics = new EnumMap<>(MetricId.class);

    private String lastKnownName;
    private long firstSeenEpochMs;
    private long lastSeenEpochMs;
    private long totalPlaytimeMs;
    private int sessionCount;
    private boolean withheld;
    private boolean dirty;

    public PlayerBaseline(UUID playerId, String name, long nowEpochMs) {
        this.playerId = playerId;
        this.lastKnownName = name;
        this.firstSeenEpochMs = nowEpochMs;
        this.lastSeenEpochMs = nowEpochMs;
        this.withheld = true;
    }

    public PlayerBaseline(UUID playerId, String name, long firstSeenEpochMs, long lastSeenEpochMs,
                          long totalPlaytimeMs, int sessionCount, boolean withheld) {
        this.playerId = playerId;
        this.lastKnownName = name;
        this.firstSeenEpochMs = firstSeenEpochMs;
        this.lastSeenEpochMs = lastSeenEpochMs;
        this.totalPlaytimeMs = totalPlaytimeMs;
        this.sessionCount = sessionCount;
        this.withheld = withheld;
    }

    public UUID playerId() {
        return playerId;
    }

    public String lastKnownName() {
        return lastKnownName == null ? playerId.toString().substring(0, 8) : lastKnownName;
    }

    public void updateName(String name) {
        if (name != null && !name.equals(lastKnownName)) {
            this.lastKnownName = name;
            this.dirty = true;
        }
    }

    public MetricBaseline metric(MetricId metric) {
        return metrics.computeIfAbsent(metric, MetricBaseline::new);
    }

    public boolean hasMetric(MetricId metric) {
        return metrics.containsKey(metric);
    }

    public Map<MetricId, MetricBaseline> metrics() {
        return metrics;
    }

    public void putMetric(MetricId metric, MetricBaseline baseline) {
        metrics.put(metric, baseline);
    }

    public void observe(MetricId metric, double value) {
        metric(metric).observe(value);
        dirty = true;
    }

    public void recordSession(long durationMs, long nowEpochMs) {
        if (durationMs > 0) {
            totalPlaytimeMs += durationMs;
            sessionCount++;
        }
        lastSeenEpochMs = nowEpochMs;
        dirty = true;
    }

    public long totalPlaytimeMs() {
        return totalPlaytimeMs;
    }

    public int sessionCount() {
        return sessionCount;
    }

    public long firstSeenEpochMs() {
        return firstSeenEpochMs;
    }

    public long lastSeenEpochMs() {
        return lastSeenEpochMs;
    }

    public boolean isWithheld() {
        return withheld;
    }

    public boolean releaseIfMature(int minimumMinutes) {
        if (!withheld) {
            return false;
        }
        if (totalPlaytimeMs >= minimumMinutes * 60_000L && sessionCount >= 2) {
            withheld = false;
            dirty = true;
            return true;
        }
        return false;
    }

    public void release() {
        if (withheld) {
            withheld = false;
            dirty = true;
        }
    }

    public void discardMetrics() {
        metrics.clear();
        withheld = true;
        dirty = true;
    }

    public boolean isDirty() {
        return dirty;
    }

    public void clearDirty() {
        dirty = false;
    }

    public Map<MetricId, Double> recentMeans(int minimumSamples) {
        Map<MetricId, Double> means = new EnumMap<>(MetricId.class);
        metrics.forEach((metric, baseline) -> {
            if (baseline.isUsable(minimumSamples) && baseline.recent().isWarmedUp()) {
                double value = baseline.recent().value();
                if (Double.isFinite(value)) {
                    means.put(metric, value);
                }
            }
        });
        return means;
    }

    public int contributingMetricCount(int minimumSamples) {
        int count = 0;
        for (MetricBaseline baseline : metrics.values()) {
            if (baseline.isContributing(minimumSamples)) {
                count++;
            }
        }
        return count;
    }

    public long totalSamples() {
        long total = 0;
        for (MetricBaseline baseline : metrics.values()) {
            total += baseline.sampleCount();
        }
        return total;
    }

    public String describeMaturity(int minimumSamples) {
        long minutes = totalPlaytimeMs / 60_000L;
        StringBuilder out = new StringBuilder();
        out.append(withheld ? "PROVISIONAL" : "established")
                .append(" - ").append(minutes).append(" minutes across ")
                .append(sessionCount).append(" session(s), ")
                .append(contributingMetricCount(minimumSamples)).append(" of ")
                .append(metrics.size()).append(" metrics have enough data");
        if (withheld) {
            out.append(". Deviations from a provisional baseline are weak evidence: it may already reflect "
                    + "whatever this player was doing when first observed");
        }
        return out.toString();
    }
}
