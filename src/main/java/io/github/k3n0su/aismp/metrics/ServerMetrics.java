package io.github.k3n0su.aismp.metrics;

import io.github.k3n0su.aismp.util.Bytes;

import java.util.Locale;

public record ServerMetrics(
        double tps1m,
        double tps5m,
        double tps15m,
        float tickRate,
        boolean frozen,
        boolean sprinting,
        double msptMean,
        double msptP95,
        double msptMax,
        long heapUsedBytes,
        long heapMaxBytes,
        long heapCommittedBytes,
        long offHeapUsedBytes,
        double systemCpuLoad,
        double processCpuLoad,
        int availableProcessors,
        long systemMemoryTotalBytes,
        long systemMemoryFreeBytes,
        int onlinePlayers,
        int maxPlayers,
        int loadedChunks,
        int loadedEntities,
        long uptimeMillis,
        int sampleCount
) {

    public enum Health {
        GOOD,
        DEGRADED,
        POOR,
        NOT_APPLICABLE
    }

    public Health tpsHealth() {
        if (frozen || sprinting) {
            return Health.NOT_APPLICABLE;
        }
        double target = tickRate <= 0 ? 20.0 : tickRate;
        double ratio = tps1m / target;
        if (ratio >= 0.95) {
            return Health.GOOD;
        }
        if (ratio >= 0.80) {
            return Health.DEGRADED;
        }
        return Health.POOR;
    }

    public boolean isOverTickBudget() {
        double budgetMs = tickRate <= 0 ? 50.0 : 1000.0 / tickRate;
        return msptMean > budgetMs;
    }

    public double heapFraction() {
        if (heapMaxBytes <= 0) {
            return Double.NaN;
        }
        return heapUsedBytes / (double) heapMaxBytes;
    }

    public boolean isHeapPressured() {
        double fraction = heapFraction();
        return !Double.isNaN(fraction) && fraction > 0.90;
    }

    public String toContextLine() {
        StringBuilder sb = new StringBuilder(320);
        sb.append(String.format(Locale.ROOT,
                "TPS: %.2f (5m %.2f, 15m %.2f) | MSPT: mean %.1fms, p95 %.1fms, max %.1fms",
                tps1m, tps5m, tps15m, msptMean, msptP95, msptMax));

        if (tickRate != 20.0f) {
            sb.append(String.format(Locale.ROOT,
                    " | NOTE: target tick rate is %.1f, not 20 — TPS near %.1f is NORMAL here",
                    tickRate, tickRate));
        }
        if (frozen) {
            sb.append(" | NOTE: tick loop is FROZEN by /tick freeze — TPS is not meaningful");
        }
        if (sprinting) {
            sb.append(" | NOTE: server is SPRINTING via /tick sprint");
        }

        sb.append(" | Heap: ").append(Bytes.format(heapUsedBytes))
                .append(" / ").append(Bytes.format(heapMaxBytes))
                .append(" (").append(Bytes.percentOf(heapUsedBytes, heapMaxBytes)).append(')');
        sb.append(" | Off-heap: ").append(Bytes.format(offHeapUsedBytes));
        sb.append(" | CPU: process ").append(Bytes.percent(processCpuLoad))
                .append(", system ").append(Bytes.percent(systemCpuLoad))
                .append(" over ").append(availableProcessors).append(" core(s)");

        if (systemMemoryTotalBytes > 0) {
            sb.append(" | RAM: ")
                    .append(Bytes.format(systemMemoryTotalBytes - systemMemoryFreeBytes))
                    .append(" / ").append(Bytes.format(systemMemoryTotalBytes)).append(" used");
        }

        sb.append(" | Players: ").append(onlinePlayers).append('/').append(maxPlayers);
        sb.append(" | Chunks: ").append(loadedChunks);
        sb.append(" | Entities: ").append(loadedEntities);
        sb.append(" | Health: ").append(tpsHealth());

        if (isHeapPressured()) {
            sb.append(" | WARNING: heap above 90%, GC pauses are a likely lag cause");
        }
        if (isOverTickBudget() && tpsHealth() != Health.NOT_APPLICABLE) {
            sb.append(" | WARNING: mean tick time exceeds the per-tick budget");
        }
        return sb.toString();
    }

    public static ServerMetrics unavailable() {
        return new ServerMetrics(
                20.0, 20.0, 20.0, 20.0f, false, false,
                0.0, 0.0, 0.0,
                -1L, -1L, -1L, -1L,
                Double.NaN, Double.NaN, Runtime.getRuntime().availableProcessors(), -1L, -1L,
                0, 0, 0, 0, 0L, 0);
    }
}
