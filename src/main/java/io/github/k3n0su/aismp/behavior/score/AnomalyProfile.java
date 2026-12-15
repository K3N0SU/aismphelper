package io.github.k3n0su.aismp.behavior.score;

import io.github.k3n0su.aismp.behavior.MetricId;

import java.util.List;
import java.util.Locale;
import java.util.Map;

public record AnomalyProfile(
        String playerName,
        double confidence,
        Map<MetricId.Domain, Double> domainScores,
        List<String> reasons,
        List<String> caveats,
        List<MetricDeviation> deviations,
        String baselineNote,
        boolean provisional,
        long sampledAtEpochMs
) {

    public AnomalyProfile {
        domainScores = Map.copyOf(domainScores);
        reasons = List.copyOf(reasons);
        caveats = List.copyOf(caveats);
        deviations = List.copyOf(deviations);
    }

    public static AnomalyProfile insufficientData(String playerName, String baselineNote,
                                                  long nowEpochMs) {
        return new AnomalyProfile(playerName, 0.0, Map.of(),
                List.of(),
                List.of("There is not enough history for this player to compare anything against."),
                List.of(), baselineNote, true, nowEpochMs);
    }

    public boolean isNoteworthy(double minimumConfidence) {
        return confidence >= minimumConfidence && !reasons.isEmpty();
    }

    public String confidencePercent() {
        return String.format(Locale.ROOT, "%.0f%%", confidence * 100);
    }

    public String leadingDomain() {
        return domainScores.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .filter(entry -> entry.getValue() > 0)
                .map(entry -> entry.getKey().label())
                .orElse("");
    }

    public String recommendation() {
        if (confidence < 0.5) {
            return "No action. Not enough signal to be worth your time.";
        }
        if (provisional) {
            return "Observe only. This player's baseline is still provisional, so this may simply be what "
                    + "they are normally like. Do not act on this alone.";
        }
        if (confidence < 0.8) {
            return "Worth watching. Spectate them during combat before drawing any conclusion.";
        }
        return "Worth a close look. Spectate them, and compare against a recording if you have one. "
                + "This is a statistical observation, not proof of anything.";
    }

    public String toPromptDigest(int maxChars) {
        StringBuilder out = new StringBuilder(512);
        out.append("Behavioural analysis of ").append(playerName).append(":\n");
        out.append("Confidence that their behaviour is unusual FOR THEM: ")
                .append(confidencePercent()).append('\n');
        out.append("Baseline: ").append(baselineNote).append('\n');

        if (!reasons.isEmpty()) {
            out.append("Findings:\n");
            for (String reason : reasons) {
                out.append("- ").append(reason).append('\n');
            }
        }
        if (!caveats.isEmpty()) {
            out.append("Caveats you MUST mention if you report this:\n");
            for (String caveat : caveats) {
                out.append("- ").append(caveat).append('\n');
            }
        }
        out.append("Recommended: ").append(recommendation()).append('\n');
        out.append("IMPORTANT: this is a statistical observation about a change in behaviour, not proof of "
                + "cheating. Never recommend punishment on this basis alone.");

        String rendered = out.toString();
        return rendered.length() <= maxChars ? rendered : rendered.substring(0, maxChars) + "...";
    }
}
