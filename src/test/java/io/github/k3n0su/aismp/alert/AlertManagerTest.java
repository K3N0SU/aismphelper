package io.github.k3n0su.aismp.alert;

import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.behavior.score.FeedbackWeights;
import io.github.k3n0su.aismp.behavior.score.MetricDeviation;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.config.ConfigLoader;
import io.github.k3n0su.aismp.util.Clock;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AlertManagerTest {

    private static AiConfig configWith(AiConfig.Alerts alerts) {
        AiConfig base = ConfigLoader.defaults();
        return new AiConfig(base.backend(), base.reasoning(), base.directives(), base.security(),
                base.context(), base.memory(), base.behavior(), alerts, base.metrics(),
                base.logging(), base.integrations());
    }

    private static AiConfig.Alerts alertConfig(double minConfidence, Duration cooldown, int maxOpen) {
        return new AiConfig.Alerts(true, minConfidence, cooldown, maxOpen, false, Duration.ofDays(7));
    }

    private static AnomalyProfile profile(String name, double confidence, MetricId... metrics) {
        List<MetricDeviation> deviations = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        for (MetricId metric : metrics) {
            deviations.add(new MetricDeviation(metric, 0.02, 0.30, 0.05, -3.2, 3.2, 400, ""));
            reasons.add("Their " + metric.plainDescription() + " changed sharply.");
        }
        return new AnomalyProfile(name, confidence, Map.of(), reasons,
                List.of("This is a comparison against their own history, not proof of anything."),
                deviations, "established", false, 0L);
    }

    private record Harness(AlertManager alerts, FeedbackWeights feedback, Clock.Fixed clock,
                           AtomicReference<AiConfig> config) {

        void advance(Duration by) {
            clock.advance(by.toMillis());
        }
    }

    private static Harness harness(AiConfig.Alerts alertConfig) {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.isEnabled()).thenReturn(false);

        AtomicReference<AiConfig> config = new AtomicReference<>(configWith(alertConfig));
        Clock.Fixed clock = Clock.fixed(1_700_000_000_000L);
        FeedbackWeights feedback = new FeedbackWeights();
        return new Harness(new AlertManager(plugin, config::get, feedback, clock, id -> List.of()),
                feedback, clock, config);
    }

    @Nested
    @DisplayName("raising")
    class Raising {

        @Test
        @DisplayName("a profile above the threshold raises an alert")
        void raisesAboveThreshold() {
            Harness h = harness(alertConfig(0.6, Duration.ofMinutes(30), 20));

            Optional<Alert> raised = h.alerts().consider(UUID.randomUUID(),
                    profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV));

            assertTrue(raised.isPresent(), "0.85 is above a 0.6 threshold and should raise");
            assertEquals(1, h.alerts().openCount());
            assertEquals("Suspect", raised.get().playerName());
            assertEquals(Alert.Status.OPEN, raised.get().status());
        }

        @Test
        @DisplayName("a profile below the threshold raises nothing")
        void suppressesBelowThreshold() {
            Harness h = harness(alertConfig(0.8, Duration.ofMinutes(30), 20));

            assertTrue(h.alerts().consider(UUID.randomUUID(),
                    profile("Ordinary", 0.55, MetricId.CLICK_INTERVAL_CV)).isEmpty());
            assertEquals(0, h.alerts().openCount());
        }

        @Test
        @DisplayName("a profile with no findings raises nothing even at high confidence")
        void suppressesWithoutReasons() {
            Harness h = harness(alertConfig(0.6, Duration.ofMinutes(30), 20));
            AnomalyProfile noReasons = new AnomalyProfile("Blank", 0.95, Map.of(), List.of(),
                    List.of(), List.of(), "established", false, 0L);

            assertTrue(h.alerts().consider(UUID.randomUUID(), noReasons).isEmpty());
        }

        @Test
        @DisplayName("alerts disabled in configuration raises nothing")
        void suppressesWhenDisabled() {
            Harness h = harness(new AiConfig.Alerts(false, 0.6, Duration.ofMinutes(30), 20, false,
                    Duration.ofDays(7)));

            assertTrue(h.alerts().consider(UUID.randomUUID(),
                    profile("Suspect", 0.95, MetricId.CLICK_INTERVAL_CV)).isEmpty());
        }
    }

    @Nested
    @DisplayName("suppression")
    class Suppression {

        @Test
        @DisplayName("the same player inside the cooldown raises once, not repeatedly")
        void cooldownSuppressesRepeats() {
            Harness h = harness(alertConfig(0.6, Duration.ofMinutes(30), 20));
            UUID player = UUID.randomUUID();

            assertTrue(h.alerts().consider(player,
                    profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV)).isPresent());

            for (int i = 0; i < 10; i++) {
                h.advance(Duration.ofMinutes(2));
                assertTrue(h.alerts().consider(player,
                        profile("Suspect", 0.90, MetricId.CLICK_INTERVAL_CV)).isEmpty());
            }

            assertEquals(1, h.alerts().openCount());
            assertEquals(10, h.alerts().totalSuppressed());
        }

        @Test
        @DisplayName("the cooldown expires and the player can be alerted again")
        void cooldownExpires() {
            Harness h = harness(alertConfig(0.6, Duration.ofMinutes(30), 20));
            UUID player = UUID.randomUUID();

            h.alerts().consider(player, profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV));
            h.advance(Duration.ofMinutes(31));

            assertTrue(h.alerts().consider(player,
                    profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV)).isPresent());
            assertEquals(2, h.alerts().openCount());
        }

        @Test
        @DisplayName("the cooldown is per player, not global")
        void cooldownIsPerPlayer() {
            Harness h = harness(alertConfig(0.6, Duration.ofMinutes(30), 20));

            assertTrue(h.alerts().consider(UUID.randomUUID(),
                    profile("First", 0.85, MetricId.CLICK_INTERVAL_CV)).isPresent());
            assertTrue(h.alerts().consider(UUID.randomUUID(),
                    profile("Second", 0.85, MetricId.CLICK_INTERVAL_CV)).isPresent());
            assertEquals(2, h.alerts().openCount());
        }
    }

    @Nested
    @DisplayName("the open-alert cap")
    class Cap {

        @Test
        @DisplayName("pruning drops the weakest alert, keeping the strongest finding")
        void prunesLowestConfidence() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 3));

            h.alerts().consider(UUID.randomUUID(), profile("Strongest", 0.95, MetricId.CLICK_INTERVAL_CV));
            h.alerts().consider(UUID.randomUUID(), profile("Middle", 0.80, MetricId.CLICK_INTERVAL_CV));
            h.alerts().consider(UUID.randomUUID(), profile("Weakest", 0.65, MetricId.CLICK_INTERVAL_CV));
            assertEquals(3, h.alerts().openCount());

            h.alerts().consider(UUID.randomUUID(), profile("Newcomer", 0.70, MetricId.CLICK_INTERVAL_CV));

            assertEquals(3, h.alerts().openCount(), "the cap must hold");
            List<String> remaining = h.alerts().list(Alert.Status.OPEN).stream()
                    .map(Alert::playerName).toList();
            assertTrue(remaining.contains("Strongest"),
                    "the strongest alert must survive a burst: " + remaining);
            assertFalse(remaining.contains("Weakest"),
                    "the weakest open alert should have been pruned: " + remaining);
        }

        @Test
        @DisplayName("reviewed alerts do not consume cap space")
        void reviewedAlertsDoNotCountTowardsCap() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 2));

            Alert first = h.alerts().consider(UUID.randomUUID(),
                    profile("First", 0.90, MetricId.CLICK_INTERVAL_CV)).orElseThrow();
            h.alerts().confirm(first.id(), "Mod", "checked");

            h.alerts().consider(UUID.randomUUID(), profile("Second", 0.70, MetricId.CLICK_INTERVAL_CV));
            h.alerts().consider(UUID.randomUUID(), profile("Third", 0.70, MetricId.CLICK_INTERVAL_CV));

            assertEquals(2, h.alerts().openCount());
            assertTrue(h.alerts().find(first.id()).isPresent(),
                    "a confirmed alert should still be readable");
        }
    }

    @Nested
    @DisplayName("the feedback loop")
    class Feedback {

        @Test
        @DisplayName("confirming an alert increases the responsible metrics' influence")
        void confirmRaisesWeight() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            Alert alert = h.alerts().consider(UUID.randomUUID(),
                    profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();

            double before = h.feedback().weightFor(MetricId.CLICK_INTERVAL_CV);
            Optional<Alert> reviewed = h.alerts().confirm(alert.id(), "Mod", "spectated, clearly automated");

            assertTrue(reviewed.isPresent());
            assertEquals(Alert.Status.CONFIRMED, reviewed.get().status());
            assertTrue(h.feedback().weightFor(MetricId.CLICK_INTERVAL_CV) > before,
                    "a confirmed finding should make its metric count for more next time");
            assertEquals(1, h.feedback().confirmedCount(MetricId.CLICK_INTERVAL_CV));
        }

        @Test
        @DisplayName("dismissing as a false positive reduces the responsible metrics' influence")
        void falsePositiveLowersWeight() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            Alert alert = h.alerts().consider(UUID.randomUUID(),
                    profile("Innocent", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();

            double before = h.feedback().weightFor(MetricId.CLICK_INTERVAL_CV);
            h.alerts().dismiss(alert.id(), "Mod", Alert.DismissReason.FALSE_POSITIVE, "");

            assertTrue(h.feedback().weightFor(MetricId.CLICK_INTERVAL_CV) < before,
                    "a metric that produced a false positive should count for less");
            assertEquals(1, h.feedback().dismissedCount(MetricId.CLICK_INTERVAL_CV));
        }

        @Test
        @DisplayName("dismissing for lag leaves the metrics untouched")
        void lagDismissalDoesNotPenaliseMetrics() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            Alert alert = h.alerts().consider(UUID.randomUUID(),
                    profile("Laggy", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();

            double before = h.feedback().weightFor(MetricId.CLICK_INTERVAL_CV);
            h.alerts().dismiss(alert.id(), "Mod", Alert.DismissReason.LAG_OR_NETWORK, "300ms ping");

            assertEquals(before, h.feedback().weightFor(MetricId.CLICK_INTERVAL_CV),
                    "a lag dismissal must not penalise the metric");
            assertEquals(0, h.feedback().dismissedCount(MetricId.CLICK_INTERVAL_CV));
            assertEquals(Alert.Status.DISMISSED,
                    h.alerts().find(alert.id()).orElseThrow().status());
        }

        @Test
        @DisplayName("an inconclusive dismissal leaves the metrics untouched")
        void inconclusiveDismissalIsNeutral() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            Alert alert = h.alerts().consider(UUID.randomUUID(),
                    profile("Unclear", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();

            h.alerts().dismiss(alert.id(), "Mod", Alert.DismissReason.INCONCLUSIVE, "");

            assertTrue(h.feedback().adjusted().isEmpty(),
                    "an inconclusive review is not evidence about the metric either way");
        }

        @Test
        @DisplayName("only notable metrics are attributed the verdict")
        void onlyNotableMetricsAreAttributed() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            AnomalyProfile mixed = new AnomalyProfile("Suspect", 0.85, Map.of(),
                    List.of("Their click timing changed sharply."), List.of(),
                    List.of(new MetricDeviation(MetricId.CLICK_INTERVAL_CV, 0.02, 0.30, 0.05,
                                    -3.2, 3.2, 400, ""),
                            new MetricDeviation(MetricId.AIM_SMOOTHNESS, 0.50, 0.51, 0.05,
                                    -0.2, 0.2, 400, "")),
                    "established", false, 0L);

            Alert alert = h.alerts().consider(UUID.randomUUID(), mixed).orElseThrow();
            h.alerts().dismiss(alert.id(), "Mod", Alert.DismissReason.FALSE_POSITIVE, "");

            assertEquals(1, h.feedback().dismissedCount(MetricId.CLICK_INTERVAL_CV));
            assertEquals(0, h.feedback().dismissedCount(MetricId.AIM_SMOOTHNESS),
                    "a metric sitting in its normal range did not cause the alert");
        }

        @Test
        @DisplayName("reviewing an unknown id reports failure rather than silently succeeding")
        void unknownIdIsReported() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));

            assertTrue(h.alerts().confirm("NOPE", "Mod", "").isEmpty());
            assertTrue(h.alerts().dismiss("NOPE", "Mod",
                    Alert.DismissReason.FALSE_POSITIVE, "").isEmpty());
            assertTrue(h.alerts().reopen("NOPE").isEmpty());
            assertFalse(h.feedback().hasFeedback(),
                    "a failed review must not record feedback against anything");
        }
    }

    @Nested
    @DisplayName("reading and reopening")
    class Reading {

        @Test
        @DisplayName("ids are found case-insensitively, since a moderator types them by hand")
        void idLookupIsCaseInsensitive() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            Alert alert = h.alerts().consider(UUID.randomUUID(),
                    profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();

            assertTrue(h.alerts().find(alert.id().toLowerCase(java.util.Locale.ROOT)).isPresent());
            assertTrue(h.alerts().find(alert.id()).isPresent());
            assertTrue(h.alerts().find(null).isEmpty());
        }

        @Test
        @DisplayName("listing is newest first")
        void listingIsNewestFirst() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));

            h.alerts().consider(UUID.randomUUID(), profile("Older", 0.85, MetricId.CLICK_INTERVAL_CV));
            h.advance(Duration.ofMinutes(5));
            h.alerts().consider(UUID.randomUUID(), profile("Newer", 0.85, MetricId.CLICK_INTERVAL_CV));

            assertEquals("Newer", h.alerts().list(Alert.Status.OPEN).get(0).playerName());
        }

        @Test
        @DisplayName("a reopened alert keeps its findings and its original confidence")
        void reopenPreservesTheSnapshot() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            Alert alert = h.alerts().consider(UUID.randomUUID(),
                    profile("Suspect", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();
            h.alerts().dismiss(alert.id(), "Mod", Alert.DismissReason.INCONCLUSIVE, "");

            Alert reopened = h.alerts().reopen(alert.id()).orElseThrow();

            assertEquals(Alert.Status.OPEN, reopened.status());
            assertEquals(alert.confidence(), reopened.confidence());
            assertEquals(alert.reasons(), reopened.reasons());
            assertEquals(alert.raisedAtEpochMs(), reopened.raisedAtEpochMs());
        }

        @Test
        @DisplayName("the shared FeedbackWeights instance is the one scoring reads")
        void feedbackInstanceIsShared() {
            Harness h = harness(alertConfig(0.6, Duration.ZERO, 20));
            assertSame(h.feedback(), h.alerts().feedback());
        }
    }

    @Nested
    @DisplayName("retention")
    class Retention {

        @Test
        @DisplayName("reviewed alerts age out, unreviewed ones never do")
        void retentionSparesOpenAlerts() {
            Harness h = harness(new AiConfig.Alerts(true, 0.6, Duration.ZERO, 20, false,
                    Duration.ofDays(7)));

            Alert reviewed = h.alerts().consider(UUID.randomUUID(),
                    profile("Reviewed", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();
            Alert untouched = h.alerts().consider(UUID.randomUUID(),
                    profile("Untouched", 0.85, MetricId.CLICK_INTERVAL_CV)).orElseThrow();
            h.alerts().dismiss(reviewed.id(), "Mod", Alert.DismissReason.INCONCLUSIVE, "");

            h.advance(Duration.ofDays(8));
            h.alerts().consider(UUID.randomUUID(), profile("Trigger", 0.85, MetricId.CLICK_INTERVAL_CV));

            assertTrue(h.alerts().find(reviewed.id()).isEmpty(),
                    "a reviewed alert past the retention period should be discarded");
            assertTrue(h.alerts().find(untouched.id()).isPresent(),
                    "an alert nobody has looked at must never be aged out silently");
        }
    }
}
