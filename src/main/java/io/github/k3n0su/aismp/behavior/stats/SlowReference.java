package io.github.k3n0su.aismp.behavior.stats;

public final class SlowReference {

    public static final double DEFAULT_HALF_LIFE = 1000;

    private final double halfLifeSamples;
    private final double alpha;

    private double mean;
    private double variance;
    private long count;

    public SlowReference() {
        this(DEFAULT_HALF_LIFE);
    }

    public SlowReference(double halfLifeSamples) {
        if (!(halfLifeSamples > 0)) {
            throw new IllegalArgumentException("half-life must be positive, got " + halfLifeSamples);
        }
        this.halfLifeSamples = halfLifeSamples;
        this.alpha = 1.0 - Math.pow(0.5, 1.0 / halfLifeSamples);
    }

    public SlowReference(double halfLifeSamples, double mean, double variance, long count) {
        this(halfLifeSamples);
        this.mean = mean;
        this.variance = Math.max(0.0, variance);
        this.count = Math.max(0, count);
    }

    public void add(double value) {
        if (!Double.isFinite(value)) {
            return;
        }
        if (count == 0) {
            mean = value;
            variance = 0.0;
            count = 1;
            return;
        }
        double deviation = value - mean;
        mean += alpha * deviation;
        variance += alpha * (deviation * deviation - variance);
        count++;
    }

    public double mean() {
        return count == 0 ? 0.0 : mean;
    }

    public double variance() {
        return count < 2 ? 0.0 : variance;
    }

    public double stdDev() {
        double v = variance();
        return v <= 0.0 ? 0.0 : Math.sqrt(v);
    }

    public long count() {
        return count;
    }

    public double halfLifeSamples() {
        return halfLifeSamples;
    }

    public double zScore(double value) {
        double deviation = stdDev();
        if (count < 2 || deviation <= 0.0 || !Double.isFinite(value)) {
            return 0.0;
        }
        return (value - mean) / deviation;
    }

    public boolean isUsable(int minimumSamples) {
        return count >= minimumSamples && stdDev() > 0.0;
    }

    public void reset() {
        mean = 0.0;
        variance = 0.0;
        count = 0;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "slow mean=%.4f sd=%.4f (n=%d)",
                mean(), stdDev(), count);
    }
}
