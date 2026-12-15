package io.github.k3n0su.aismp.behavior.stats;

public final class Ewma {

    private final double halfLifeSamples;
    private final double alpha;

    private double value;
    private long count;

    public Ewma(double halfLifeSamples) {
        if (!(halfLifeSamples > 0)) {
            throw new IllegalArgumentException("half-life must be positive, got " + halfLifeSamples);
        }
        this.halfLifeSamples = halfLifeSamples;
        this.alpha = 1.0 - Math.pow(0.5, 1.0 / halfLifeSamples);
    }

    public Ewma(double halfLifeSamples, double value, long count) {
        this(halfLifeSamples);
        this.value = value;
        this.count = Math.max(0, count);
    }

    public void add(double observation) {
        if (!Double.isFinite(observation)) {
            return;
        }
        if (count == 0) {
            value = observation;
        } else {
            value += alpha * (observation - value);
        }
        count++;
    }

    public double value() {
        return count == 0 ? 0.0 : value;
    }

    public long count() {
        return count;
    }

    public double halfLifeSamples() {
        return halfLifeSamples;
    }

    public boolean isWarmedUp() {
        return count >= Math.ceil(halfLifeSamples);
    }

    public void reset() {
        value = 0.0;
        count = 0;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "ewma=%.4f (n=%d, hl=%.0f)",
                value(), count, halfLifeSamples);
    }
}
