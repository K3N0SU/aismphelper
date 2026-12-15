package io.github.k3n0su.aismp.behavior.baseline;

import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.stats.Ewma;
import io.github.k3n0su.aismp.behavior.stats.P2Quantile;
import io.github.k3n0su.aismp.behavior.stats.SlowReference;
import io.github.k3n0su.aismp.behavior.stats.Welford;

public final class MetricBaseline {

    public static final double RECENT_HALF_LIFE = 40;

    private final MetricId metric;
    private final Welford lifetime;
    private final Ewma recent;
    private final SlowReference reference;
    private final P2Quantile median;

    public MetricBaseline(MetricId metric) {
        this.metric = metric;
        this.lifetime = new Welford();
        this.recent = new Ewma(RECENT_HALF_LIFE);
        this.reference = new SlowReference();
        this.median = new P2Quantile(0.5);
    }

    public MetricBaseline(MetricId metric, Welford lifetime, Ewma recent, SlowReference reference,
                          P2Quantile median) {
        this.metric = metric;
        this.lifetime = lifetime;
        this.recent = recent;
        this.reference = reference;
        this.median = median;
    }

    public MetricId metric() {
        return metric;
    }

    public void observe(double value) {
        lifetime.add(value);
        reference.add(value);
        recent.add(value);
        median.add(value);
    }

    public Welford lifetime() {
        return lifetime;
    }

    public Ewma recent() {
        return recent;
    }

    public SlowReference reference() {
        return reference;
    }

    public P2Quantile median() {
        return median;
    }

    public long sampleCount() {
        return lifetime.count();
    }

    public boolean isUsable(int minimumSamples) {
        return reference.isUsable(minimumSamples);
    }

    public double deviation(int minimumSamples) {
        return metric.suspicionFrom(signedZScore(minimumSamples));
    }

    public double signedZScore(int minimumSamples) {
        if (!isUsable(minimumSamples) || !recent.isWarmedUp()) {
            return 0.0;
        }
        return reference.zScore(recent.value());
    }

    public String explainGate(int minimumSamples) {
        if (reference.count() < minimumSamples) {
            return "not enough history yet (" + reference.count() + " of " + minimumSamples
                    + " samples needed)";
        }
        if (reference.stdDev() <= 0.0) {
            return "every observation has been identical, so there is no spread to compare against";
        }
        if (!recent.isWarmedUp()) {
            return "not enough recent activity in this session yet";
        }
        return "";
    }

    public boolean isContributing(int minimumSamples) {
        return explainGate(minimumSamples).isEmpty();
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT,
                "%s: %s, recent %.4f, median %.4f, n=%d",
                metric.name(), reference, recent.value(), median.estimate(), lifetime.count());
    }
}
