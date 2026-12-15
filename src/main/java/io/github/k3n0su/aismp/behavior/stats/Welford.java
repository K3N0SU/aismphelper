package io.github.k3n0su.aismp.behavior.stats;

public final class Welford {

    private long count;
    private double mean;
    private double sumSquaredDeltas;
    private double min = Double.POSITIVE_INFINITY;
    private double max = Double.NEGATIVE_INFINITY;

    public Welford() {
    }

    public Welford(long count, double mean, double sumSquaredDeltas, double min, double max) {
        this.count = Math.max(0, count);
        this.mean = mean;
        this.sumSquaredDeltas = Math.max(0.0, sumSquaredDeltas);
        this.min = min;
        this.max = max;
    }

    public void add(double value) {
        if (!Double.isFinite(value)) {
            return;
        }
        count++;
        double delta = value - mean;
        mean += delta / count;
        sumSquaredDeltas += delta * (value - mean);

        if (value < min) {
            min = value;
        }
        if (value > max) {
            max = value;
        }
    }

    public long count() {
        return count;
    }

    public double mean() {
        return count == 0 ? 0.0 : mean;
    }

    public double variance() {
        return count < 2 ? 0.0 : sumSquaredDeltas / (count - 1);
    }

    public double stdDev() {
        double variance = variance();
        return variance <= 0.0 ? 0.0 : Math.sqrt(variance);
    }

    public double coefficientOfVariation() {
        if (count < 2 || mean <= 0.0) {
            return 0.0;
        }
        return stdDev() / mean;
    }

    public double min() {
        return count == 0 ? 0.0 : min;
    }

    public double max() {
        return count == 0 ? 0.0 : max;
    }

    public double sumSquaredDeltas() {
        return sumSquaredDeltas;
    }

    public double zScore(double value) {
        double deviation = stdDev();
        if (count < 2 || deviation <= 0.0 || !Double.isFinite(value)) {
            return 0.0;
        }
        return (value - mean) / deviation;
    }

    public boolean hasEnough(int minimumSamples) {
        return count >= minimumSamples;
    }

    public void reset() {
        count = 0;
        mean = 0.0;
        sumSquaredDeltas = 0.0;
        min = Double.POSITIVE_INFINITY;
        max = Double.NEGATIVE_INFINITY;
    }

    public void merge(Welford other) {
        if (other == null || other.count == 0) {
            return;
        }
        if (count == 0) {
            count = other.count;
            mean = other.mean;
            sumSquaredDeltas = other.sumSquaredDeltas;
            min = other.min;
            max = other.max;
            return;
        }
        long combinedCount = count + other.count;
        double delta = other.mean - mean;
        double combinedMean = mean + delta * other.count / combinedCount;

        sumSquaredDeltas = sumSquaredDeltas + other.sumSquaredDeltas
                + delta * delta * count * other.count / (double) combinedCount;
        count = combinedCount;
        mean = combinedMean;
        min = Math.min(min, other.min);
        max = Math.max(max, other.max);
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT,
                "n=%d mean=%.4f sd=%.4f cv=%.3f", count, mean(), stdDev(), coefficientOfVariation());
    }
}
