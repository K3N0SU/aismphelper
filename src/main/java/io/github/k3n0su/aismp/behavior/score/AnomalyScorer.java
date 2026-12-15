package io.github.k3n0su.aismp.behavior.score;

import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.baseline.MetricBaseline;
import io.github.k3n0su.aismp.behavior.baseline.PlayerBaseline;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class AnomalyScorer {

    private static final double NOTABLE_THRESHOLD = 1.5;

    private static final double CORROBORATION_WEIGHT = 0.35;

    private static final double SINGLE_DOMAIN_CEILING = 0.55;

    private static final double PROVISIONAL_CEILING = 0.65;

    private static final double SATURATION_SCALE = 3.0;

    private static final double MAXIMUM_CONFIDENCE = 0.97;

    private AnomalyScorer() {
    }

    public static AnomalyProfile score(PlayerBaseline baseline, int minimumSamples,
                                       boolean serverIsLagging, FeedbackWeights feedback,
                                       long nowEpochMs) {
        List<MetricDeviation> deviations = new ArrayList<>();
        Map<MetricId.Domain, Double> domainScores = new EnumMap<>(MetricId.Domain.class);
        List<String> caveats = new ArrayList<>();

        boolean anyTimingSuppressed = false;

        for (MetricId metric : MetricId.values()) {
            if (!baseline.hasMetric(metric)) {
                deviations.add(MetricDeviation.gated(metric, 0, "never observed"));
                continue;
            }
            MetricBaseline metricBaseline = baseline.metric(metric);

            if (serverIsLagging && metric.isTimingDerived()) {
                anyTimingSuppressed = true;
                deviations.add(MetricDeviation.gated(metric, metricBaseline.sampleCount(),
                        "suppressed while the server is lagging, which distorts timing"));
                continue;
            }

            String gate = metricBaseline.explainGate(minimumSamples);
            if (!gate.isEmpty()) {
                deviations.add(MetricDeviation.gated(metric, metricBaseline.sampleCount(), gate));
                continue;
            }

            double signedZ = metricBaseline.signedZScore(minimumSamples);
            double suspicion = metric.suspicionFrom(signedZ) * feedback.weightFor(metric);

            deviations.add(new MetricDeviation(metric,
                    metricBaseline.recent().value(),
                    metricBaseline.lifetime().mean(),
                    metricBaseline.lifetime().stdDev(),
                    signedZ, suspicion,
                    metricBaseline.sampleCount(), ""));

            if (suspicion > 0) {
                domainScores.merge(metric.domain(), suspicion, Math::max);
            }
        }

        if (anyTimingSuppressed) {
            caveats.add("The server was lagging, so timing-based metrics were excluded. Lag makes "
                    + "everyone's timing look more regular than it is.");
        }

        double fused = fuse(domainScores);
        int deviatingDomains = (int) domainScores.values().stream()
                .filter(score -> score >= NOTABLE_THRESHOLD).count();

        double confidence = toConfidence(fused);

        if (deviatingDomains <= 1 && !domainScores.isEmpty()) {
            confidence = Math.min(confidence, SINGLE_DOMAIN_CEILING);
            caveats.add("Only one area of behaviour is unusual. Automation usually shows up in several "
                    + "at once, so a single one is more likely a change of setup or an unusual session.");
        }
        if (baseline.isWithheld() && confidence > PROVISIONAL_CEILING) {
            confidence = PROVISIONAL_CEILING;
        }
        if (baseline.isWithheld()) {
            caveats.add("This player's baseline is still provisional, so it may already reflect whatever "
                    + "they were doing when first observed.");
        }

        List<String> reasons = buildReasons(deviations);
        if (!reasons.isEmpty()) {
            caveats.add("These are statistical comparisons against this player's own history, not "
                    + "detections. A skilled player, new hardware, or a change of playstyle can all "
                    + "produce the same pattern.");
        }

        return new AnomalyProfile(
                baseline.lastKnownName(), confidence, domainScores, reasons, caveats, deviations,
                baseline.describeMaturity(minimumSamples), baseline.isWithheld(), nowEpochMs);
    }

    static double fuse(Map<MetricId.Domain, Double> domainScores) {
        if (domainScores.isEmpty()) {
            return 0.0;
        }
        List<Double> sorted = new ArrayList<>(domainScores.values());
        sorted.sort(Comparator.reverseOrder());

        double strongest = sorted.get(0);
        double rest = 0.0;
        for (int i = 1; i < sorted.size(); i++) {
            rest += sorted.get(i);
        }
        return strongest + CORROBORATION_WEIGHT * rest;
    }

    static double toConfidence(double fusedMagnitude) {
        if (fusedMagnitude <= 0) {
            return 0.0;
        }
        return Math.min(MAXIMUM_CONFIDENCE, 1.0 - Math.exp(-fusedMagnitude / SATURATION_SCALE));
    }

    private static List<String> buildReasons(List<MetricDeviation> deviations) {
        List<MetricDeviation> notable = new ArrayList<>();
        for (MetricDeviation deviation : deviations) {
            if (deviation.isNotable()) {
                notable.add(deviation);
            }
        }
        notable.sort(Comparator.comparingDouble(MetricDeviation::suspicion).reversed());

        List<String> reasons = new ArrayList<>(notable.size());
        for (MetricDeviation deviation : notable) {
            reasons.add(deviation.toReason());
        }
        return reasons;
    }

    public static String summarise(AnomalyProfile profile) {
        if (profile.reasons().isEmpty()) {
            return profile.playerName() + ": nothing unusual";
        }
        return String.format(Locale.ROOT, "%s: %s confidence, mainly %s (%d finding(s))",
                profile.playerName(), profile.confidencePercent(),
                profile.leadingDomain(), profile.reasons().size());
    }
}
