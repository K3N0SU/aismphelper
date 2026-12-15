package io.github.k3n0su.aismp.alert;

import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.evidence.AnomalyTimeline;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

public record Alert(
        String id,
        UUID playerId,
        String playerName,
        double confidence,
        List<String> reasons,
        List<String> caveats,
        List<MetricId> contributingMetrics,
        String recommendation,
        boolean provisional,
        List<AnomalyTimeline.Point> timeline,
        long raisedAtEpochMs,
        Status status,
        String reviewedBy,
        String reviewNote,
        long reviewedAtEpochMs
) {

    public enum Status {
        OPEN,
        CONFIRMED,
        DISMISSED
    }

    public enum DismissReason {
        FALSE_POSITIVE("the metrics were wrong"),
        LAG_OR_NETWORK("lag or connection problems distorted the reading"),
        LEGITIMATE_SKILL("the player is genuinely this good"),
        INCONCLUSIVE("could not tell either way");

        private final String description;

        DismissReason(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }

        public boolean penalisesMetrics() {
            return this == FALSE_POSITIVE || this == LEGITIMATE_SKILL;
        }

        public static DismissReason parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return INCONCLUSIVE;
            }
            String normalised = raw.strip().toUpperCase(Locale.ROOT).replace('-', '_');
            for (DismissReason reason : values()) {
                if (reason.name().equals(normalised)) {
                    return reason;
                }
            }
            return switch (raw.strip().toLowerCase(Locale.ROOT)) {
                case "lag", "network", "ping", "connection" -> LAG_OR_NETWORK;
                case "false", "wrong", "fp" -> FALSE_POSITIVE;
                case "skill", "skilled", "legit", "good" -> LEGITIMATE_SKILL;
                default -> INCONCLUSIVE;
            };
        }
    }

    public Alert {
        reasons = List.copyOf(reasons);
        caveats = List.copyOf(caveats);
        contributingMetrics = List.copyOf(contributingMetrics);
        timeline = timeline == null ? List.of() : List.copyOf(timeline);
    }

    public static Alert from(String id, UUID playerId, AnomalyProfile profile,
                             List<AnomalyTimeline.Point> timeline, long nowEpochMs) {
        List<MetricId> contributing = profile.deviations().stream()
                .filter(deviation -> deviation.isNotable())
                .map(deviation -> deviation.metric())
                .toList();

        return new Alert(id, playerId, profile.playerName(), profile.confidence(),
                profile.reasons(), profile.caveats(), contributing, profile.recommendation(),
                profile.provisional(), timeline, nowEpochMs, Status.OPEN, null, null, 0L);
    }

    public boolean hasTimeline() {
        return !timeline.isEmpty();
    }

    public boolean isOpen() {
        return status == Status.OPEN;
    }

    public Alert confirmed(String reviewer, String note, long nowEpochMs) {
        return new Alert(id, playerId, playerName, confidence, reasons, caveats, contributingMetrics,
                recommendation, provisional, timeline, raisedAtEpochMs, Status.CONFIRMED, reviewer, note,
                nowEpochMs);
    }

    public Alert dismissed(String reviewer, DismissReason reason, String note, long nowEpochMs) {
        String combined = reason.description() + (note == null || note.isBlank() ? "" : " - " + note);
        return new Alert(id, playerId, playerName, confidence, reasons, caveats, contributingMetrics,
                recommendation, provisional, timeline, raisedAtEpochMs, Status.DISMISSED, reviewer, combined,
                nowEpochMs);
    }

    public Alert reopened() {
        return new Alert(id, playerId, playerName, confidence, reasons, caveats, contributingMetrics,
                recommendation, provisional, timeline, raisedAtEpochMs, Status.OPEN, null, null, 0L);
    }

    public String confidencePercent() {
        return String.format(Locale.ROOT, "%.0f%%", confidence * 100);
    }

    public String summary() {
        return String.format(Locale.ROOT, "[%s] %s %s - %d finding(s)%s%s",
                id, playerName, confidencePercent(), reasons.size(),
                provisional ? ", provisional baseline" : "",
                status == Status.OPEN ? "" : ", " + status.name().toLowerCase(Locale.ROOT));
    }
}
