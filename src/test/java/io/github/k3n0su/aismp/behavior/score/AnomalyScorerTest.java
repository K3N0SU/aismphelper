package io.github.k3n0su.aismp.behavior.score;

import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.baseline.PlayerBaseline;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnomalyScorerTest {

    private static final int MIN_SAMPLES = 40;

    private static PlayerBaseline maturePlayer(String name) {
        PlayerBaseline baseline = new PlayerBaseline(UUID.randomUUID(), name, 0L);
        baseline.recordSession(30 * 60_000L, 1_000L);
        baseline.recordSession(30 * 60_000L, 2_000L);
        baseline.releaseIfMature(20);
        return baseline;
    }

    private static void train(PlayerBaseline baseline, MetricId metric, double historyMean,
                              double historySpread, double recentValue, long seed) {
        Random random = new Random(seed);
        for (int i = 0; i < 400; i++) {
            baseline.observe(metric, historyMean + random.nextGaussian() * historySpread);
        }
        for (int i = 0; i < 120; i++) {
            baseline.observe(metric, recentValue);
        }
    }

    private static void trainSteady(PlayerBaseline baseline, MetricId metric, double mean,
                                    double spread, long seed) {
        Random random = new Random(seed);
        for (int i = 0; i < 520; i++) {
            baseline.observe(metric, mean + random.nextGaussian() * spread);
        }
    }

    @Nested
    @DisplayName("what should score high")
    class PositiveCases {

        @Test
        @DisplayName("a player whose click timing collapses to metronomic across several domains")
        void multiDomainAnomalyScoresHigh() {
            PlayerBaseline player = maturePlayer("Suspect");
            train(player, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.02, 1);
            train(player, MetricId.AIM_SMOOTHNESS, 0.45, 0.09, 0.05, 2);
            train(player, MetricId.REACTION_CV, 0.35, 0.07, 0.04, 3);

            AnomalyProfile profile = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            assertTrue(profile.confidence() > 0.7,
                    "three corroborating domains should clear the alerting threshold, got "
                            + profile.confidence());
            assertFalse(profile.reasons().isEmpty());
            assertTrue(profile.reasons().size() >= 3, "each deviating metric should be reported");
        }

        @Test
        @DisplayName("findings are phrased as a comparison against the player's own history")
        void reasonsAreReadable() {
            PlayerBaseline player = maturePlayer("Suspect");
            train(player, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.02, 4);

            AnomalyProfile profile = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            String reason = profile.reasons().get(0);
            assertTrue(reason.contains("than usual for them"), reason);
            assertTrue(reason.toLowerCase().contains("click"), reason);
        }

        @Test
        @DisplayName("the suspicious direction is respected per metric")
        void directionIsRespected() {
            PlayerBaseline consistent = maturePlayer("TooRegular");
            train(consistent, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.02, 5);
            double lowIsSuspicious = AnomalyScorer.score(
                    consistent, MIN_SAMPLES, false, new FeedbackWeights(), 1L).confidence();

            PlayerBaseline erratic = maturePlayer("TooErratic");
            train(erratic, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.70, 6);
            double highIsInnocent = AnomalyScorer.score(
                    erratic, MIN_SAMPLES, false, new FeedbackWeights(), 1L).confidence();

            assertTrue(lowIsSuspicious > 0.3,
                    "unnaturally regular clicking should register, got " + lowIsSuspicious);
            assertEquals(0.0, highIsInnocent,
                    "becoming more erratic is not evidence of automation");
        }
    }

    @Nested
    @DisplayName("what must score low")
    class NegativeCases {

        @Test
        @DisplayName("an ordinary player with no behaviour change")
        void ordinaryPlayerScoresLow() {
            PlayerBaseline player = maturePlayer("Ordinary");
            trainSteady(player, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 11);
            trainSteady(player, MetricId.AIM_SMOOTHNESS, 0.45, 0.09, 12);
            trainSteady(player, MetricId.REACTION_CV, 0.35, 0.07, 13);
            trainSteady(player, MetricId.MOVEMENT_CONSISTENCY, 0.25, 0.05, 14);

            AnomalyProfile profile = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            assertTrue(profile.confidence() < 0.5,
                    "an unchanged player must not be flagged, got " + profile.confidence()
                            + " with reasons " + profile.reasons());
        }

        @Test
        @DisplayName("a brand-new player is never flagged")
        void newPlayerNeverFlagged() {
            PlayerBaseline newcomer = new PlayerBaseline(UUID.randomUUID(), "Newcomer", 0L);
            for (int i = 0; i < 15; i++) {
                newcomer.observe(MetricId.CLICK_INTERVAL_CV, 0.01);
                newcomer.observe(MetricId.AIM_SMOOTHNESS, 0.01);
            }

            AnomalyProfile profile = AnomalyScorer.score(
                    newcomer, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            assertEquals(0.0, profile.confidence());
            assertTrue(profile.reasons().isEmpty());
            assertTrue(profile.deviations().stream()
                            .filter(d -> d.metric() == MetricId.CLICK_INTERVAL_CV)
                            .allMatch(d -> d.gateReason().contains("not enough history")),
                    "the gate reason should say what is missing");
        }

        @Test
        @DisplayName("a consistently skilled player is not flagged for being consistently skilled")
        void consistentlySkilledNotFlagged() {
            PlayerBaseline professional = maturePlayer("Professional");
            trainSteady(professional, MetricId.CLICK_INTERVAL_CV, 0.05, 0.01, 21);
            trainSteady(professional, MetricId.REACTION_TIME, 140, 12, 22);
            trainSteady(professional, MetricId.AIM_SMOOTHNESS, 0.10, 0.02, 23);

            AnomalyProfile profile = AnomalyScorer.score(
                    professional, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            assertTrue(profile.confidence() < 0.5,
                    "consistent skill is not an anomaly, got " + profile.confidence());
        }

        @Test
        @DisplayName("a single deviating domain is capped below alerting confidence")
        void singleDomainIsCapped() {
            PlayerBaseline player = maturePlayer("OneSignal");
            train(player, MetricId.CLICK_INTERVAL_CV, 0.30, 0.05, 0.001, 31);

            AnomalyProfile profile = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            assertTrue(profile.confidence() <= 0.56,
                    "one domain must not reach high confidence, got " + profile.confidence());
            assertTrue(profile.caveats().stream().anyMatch(c -> c.contains("one area")),
                    "the cap should be explained: " + profile.caveats());
        }

        @Test
        @DisplayName("a provisional baseline is capped and says why")
        void provisionalBaselineIsCapped() {
            PlayerBaseline provisional = new PlayerBaseline(UUID.randomUUID(), "Fresh", 0L);
            train(provisional, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.01, 41);
            train(provisional, MetricId.AIM_SMOOTHNESS, 0.45, 0.09, 0.02, 42);
            train(provisional, MetricId.REACTION_CV, 0.35, 0.07, 0.02, 43);

            assertTrue(provisional.isWithheld());
            AnomalyProfile profile = AnomalyScorer.score(
                    provisional, MIN_SAMPLES, false, new FeedbackWeights(), 10_000L);

            assertTrue(profile.confidence() <= 0.66,
                    "a provisional baseline must be capped, got " + profile.confidence());
            assertTrue(profile.provisional());
            assertTrue(profile.recommendation().contains("Observe only"), profile.recommendation());
        }
    }

    @Nested
    @DisplayName("lag suppression")
    class LagTests {

        @Test
        @DisplayName("timing metrics are excluded while the server lags, and that is reported")
        void lagSuppressesTimingMetrics() {
            PlayerBaseline player = maturePlayer("DuringLag");
            train(player, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.01, 51);
            train(player, MetricId.REACTION_CV, 0.35, 0.07, 0.02, 52);

            AnomalyProfile healthy = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 1L);
            AnomalyProfile lagging = AnomalyScorer.score(
                    player, MIN_SAMPLES, true, new FeedbackWeights(), 1L);

            assertTrue(healthy.confidence() > lagging.confidence(),
                    "lag should reduce confidence, not raise it");
            assertEquals(0.0, lagging.confidence(),
                    "with only timing metrics deviating, lag should suppress everything");
            assertTrue(lagging.caveats().stream().anyMatch(c -> c.contains("lagging")),
                    "the suppression must be reported: " + lagging.caveats());
        }

        @Test
        @DisplayName("non-timing metrics still score during lag")
        void lagDoesNotSuppressEverything() {
            PlayerBaseline player = maturePlayer("AimOnly");
            train(player, MetricId.AIM_SMOOTHNESS, 0.45, 0.09, 0.02, 61);

            AnomalyProfile lagging = AnomalyScorer.score(
                    player, MIN_SAMPLES, true, new FeedbackWeights(), 1L);
            assertTrue(lagging.confidence() > 0,
                    "geometry-derived metrics should survive lag suppression");
        }
    }

    @Nested
    @DisplayName("fusion and confidence mapping")
    class FusionTests {

        @Test
        @DisplayName("depth beats breadth")
        void depthBeatsBreadth() {
            Map<MetricId.Domain, Double> oneStrong = new EnumMap<>(MetricId.Domain.class);
            oneStrong.put(MetricId.Domain.CLICK, 6.0);

            Map<MetricId.Domain, Double> manyWeak = new EnumMap<>(MetricId.Domain.class);
            manyWeak.put(MetricId.Domain.CLICK, 1.6);
            manyWeak.put(MetricId.Domain.AIM, 1.6);
            manyWeak.put(MetricId.Domain.MOVEMENT, 1.6);
            manyWeak.put(MetricId.Domain.MINING, 1.6);

            assertTrue(AnomalyScorer.fuse(oneStrong) > AnomalyScorer.fuse(manyWeak),
                    "one strong signal should outweigh several weak ones");
        }

        @Test
        @DisplayName("corroboration still increases the score")
        void corroborationHelps() {
            Map<MetricId.Domain, Double> alone = new EnumMap<>(MetricId.Domain.class);
            alone.put(MetricId.Domain.CLICK, 3.0);

            Map<MetricId.Domain, Double> corroborated = new EnumMap<>(MetricId.Domain.class);
            corroborated.put(MetricId.Domain.CLICK, 3.0);
            corroborated.put(MetricId.Domain.AIM, 3.0);

            assertTrue(AnomalyScorer.fuse(corroborated) > AnomalyScorer.fuse(alone));
        }

        @Test
        @DisplayName("confidence saturates and never reaches certainty")
        void confidenceNeverReachesOne() {
            assertTrue(AnomalyScorer.toConfidence(1000.0) < 1.0,
                    "an extreme magnitude must not report certainty");
            assertTrue(AnomalyScorer.toConfidence(Double.MAX_VALUE) < 1.0);
            assertEquals(0.0, AnomalyScorer.toConfidence(0.0));
            assertEquals(0.0, AnomalyScorer.toConfidence(-5.0));
            assertTrue(AnomalyScorer.toConfidence(8.0) > AnomalyScorer.toConfidence(4.0));
        }

        @Test
        @DisplayName("fusing nothing yields nothing")
        void emptyFusion() {
            assertEquals(0.0, AnomalyScorer.fuse(Map.of()));
        }
    }

    @Nested
    @DisplayName("the moderator-facing contract")
    class ContractTests {

        @Test
        @DisplayName("no recommendation ever suggests punishment")
        void neverRecommendsPunishment() {
            for (double confidence : new double[]{0.0, 0.3, 0.6, 0.85, 0.99}) {
                AnomalyProfile profile = new AnomalyProfile("X", confidence, Map.of(),
                        List.of("something"), List.of(), List.of(), "established", false, 0L);
                String recommendation = profile.recommendation().toLowerCase();

                assertFalse(recommendation.contains("ban"), recommendation);
                assertFalse(recommendation.contains("punish"), recommendation);
                assertFalse(recommendation.contains("kick"), recommendation);
            }
        }

        @Test
        @DisplayName("the prompt digest tells the model not to recommend punishment")
        void digestConstrainsTheModel() {
            AnomalyProfile profile = new AnomalyProfile("Steve", 0.9, Map.of(),
                    List.of("Their clicking became very regular"), List.of("Only one area"),
                    List.of(), "established", false, 0L);

            String digest = profile.toPromptDigest(4000);
            assertTrue(digest.contains("not proof of cheating"), digest);
            assertTrue(digest.contains("Never recommend punishment"), digest);
            assertTrue(digest.contains("MUST mention"), digest);
        }

        @Test
        @DisplayName("the digest respects its character budget")
        void digestIsBounded() {
            List<String> many = new java.util.ArrayList<>();
            for (int i = 0; i < 200; i++) {
                many.add("A reasonably long finding number " + i + " with detail attached.");
            }
            AnomalyProfile profile = new AnomalyProfile("Steve", 0.9, Map.of(), many, many,
                    List.of(), "established", false, 0L);

            assertTrue(profile.toPromptDigest(500).length() <= 503);
        }

        @Test
        @DisplayName("a gated metric is reported as unmeasured, not as normal")
        void gatedMetricsAreDistinguishable() {
            PlayerBaseline player = maturePlayer("Partial");
            trainSteady(player, MetricId.CLICK_INTERVAL_CV, 0.3, 0.05, 71);

            AnomalyProfile profile = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 1L);

            MetricDeviation neverSeen = profile.deviations().stream()
                    .filter(d -> d.metric() == MetricId.PROJECTILE_ACCURACY)
                    .findFirst().orElseThrow();
            assertFalse(neverSeen.isContributing());
            assertEquals("never observed", neverSeen.gateReason());
        }
    }

    @Nested
    @DisplayName("FeedbackWeights")
    class FeedbackTests {

        @Test
        @DisplayName("dismissals reduce a metric's influence")
        void dismissalsReduceInfluence() {
            FeedbackWeights feedback = new FeedbackWeights();
            for (int i = 0; i < 10; i++) {
                feedback.recordDismissed(List.of(MetricId.CLICK_RATE));
            }
            assertTrue(feedback.weightFor(MetricId.CLICK_RATE) < 1.0);
            assertEquals(10, feedback.dismissedCount(MetricId.CLICK_RATE));
        }

        @Test
        @DisplayName("confirmations increase it")
        void confirmationsIncreaseInfluence() {
            FeedbackWeights feedback = new FeedbackWeights();
            for (int i = 0; i < 10; i++) {
                feedback.recordConfirmed(List.of(MetricId.AIM_SMOOTHNESS));
            }
            assertTrue(feedback.weightFor(MetricId.AIM_SMOOTHNESS) > 1.0);
        }

        @Test
        @DisplayName("a metric can never be silenced completely")
        void neverSilenced() {
            FeedbackWeights feedback = new FeedbackWeights();
            for (int i = 0; i < 1000; i++) {
                feedback.recordDismissed(List.of(MetricId.CLICK_RATE));
            }
            assertTrue(feedback.weightFor(MetricId.CLICK_RATE) >= FeedbackWeights.minimumWeight());
            assertTrue(feedback.weightFor(MetricId.CLICK_RATE) > 0.0);
        }

        @Test
        @DisplayName("a metric can never dominate on its own")
        void neverDominates() {
            FeedbackWeights feedback = new FeedbackWeights();
            for (int i = 0; i < 1000; i++) {
                feedback.recordConfirmed(List.of(MetricId.CLICK_RATE));
            }
            assertTrue(feedback.weightFor(MetricId.CLICK_RATE) <= FeedbackWeights.maximumWeight());
        }

        @Test
        @DisplayName("one decision moves a weight only slightly")
        void adjustmentsAreSmall() {
            FeedbackWeights feedback = new FeedbackWeights();
            feedback.recordDismissed(List.of(MetricId.CLICK_RATE));
            assertTrue(Math.abs(feedback.weightFor(MetricId.CLICK_RATE) - 1.0) < 0.1);
        }

        @Test
        @DisplayName("feedback measurably changes future scoring")
        void feedbackAffectsScoring() {
            PlayerBaseline player = maturePlayer("Watched");
            train(player, MetricId.CLICK_INTERVAL_CV, 0.30, 0.06, 0.02, 81);
            train(player, MetricId.AIM_SMOOTHNESS, 0.45, 0.09, 0.05, 82);

            double neutral = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, new FeedbackWeights(), 1L).confidence();

            FeedbackWeights dismissive = new FeedbackWeights();
            for (int i = 0; i < 40; i++) {
                dismissive.recordDismissed(List.of(
                        MetricId.CLICK_INTERVAL_CV, MetricId.AIM_SMOOTHNESS));
            }
            double afterDismissals = AnomalyScorer.score(
                    player, MIN_SAMPLES, false, dismissive, 1L).confidence();

            assertTrue(afterDismissals < neutral,
                    "repeated dismissals should reduce confidence: " + afterDismissals
                            + " vs " + neutral);
        }

        @Test
        @DisplayName("restored weights are clamped to the permitted range")
        void restoreClamps() {
            FeedbackWeights feedback = new FeedbackWeights();
            feedback.restore(MetricId.CLICK_RATE, 99.0, 5, 0);
            feedback.restore(MetricId.AIM_SMOOTHNESS, -3.0, 0, 5);

            assertEquals(FeedbackWeights.maximumWeight(), feedback.weightFor(MetricId.CLICK_RATE));
            assertEquals(FeedbackWeights.minimumWeight(), feedback.weightFor(MetricId.AIM_SMOOTHNESS));
        }
    }
}
