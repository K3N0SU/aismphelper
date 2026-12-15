package io.github.k3n0su.aismp.behavior.baseline;

import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.stats.Welford;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SessionComparator {

    public static final int MINIMUM_HISTORY = 3;

    private static final double NOTABLE_SIGMA = 2.0;

    private static final int PERSISTENCE_WINDOW = 3;

    private SessionComparator() {
    }

    public record MetricShift(
            MetricId metric,
            double sessionValue,
            double historicalMean,
            double historicalStdDev,
            double sigma,
            boolean persisted
    ) {

        public boolean isNotable() {
            return Math.abs(sigma) >= NOTABLE_SIGMA;
        }

        public String describe() {
            String direction = sessionValue < historicalMean ? "lower" : "higher";
            String shape = persisted
                    ? "and it has stayed that way across their recent sessions"
                    : "but only in this session, so it may be a one-off";

            return String.format(Locale.ROOT,
                    "%s is %s than their earlier sessions (%.3f now against %.3f usually, %.1f sigma) - %s",
                    metric.plainDescription(), direction, sessionValue, historicalMean,
                    Math.abs(sigma), shape);
        }
    }

    public record Comparison(
            int historicalSessions,
            List<MetricShift> shifts,
            String note
    ) {

        public Comparison {
            shifts = List.copyOf(shifts);
        }

        public boolean hasEnoughHistory() {
            return historicalSessions >= MINIMUM_HISTORY;
        }

        public List<MetricShift> notableShifts() {
            List<MetricShift> notable = new ArrayList<>();
            for (MetricShift shift : shifts) {
                if (shift.isNotable()) {
                    notable.add(shift);
                }
            }
            notable.sort((a, b) -> Double.compare(Math.abs(b.sigma()), Math.abs(a.sigma())));
            return notable;
        }

        public boolean hasPersistentChange() {
            return notableShifts().stream().anyMatch(MetricShift::persisted);
        }
    }

    public static Comparison compareLatest(List<SessionRecord> history) {
        List<SessionRecord> useful = new ArrayList<>();
        for (SessionRecord record : history) {
            if (record != null && record.isUseful()) {
                useful.add(record);
            }
        }

        if (useful.size() < 2) {
            return new Comparison(Math.max(0, useful.size() - 1), List.of(),
                    "There is only " + useful.size() + " usable session on record, so there is nothing "
                            + "to compare against yet. Sessions shorter than "
                            + (SessionRecord.MINIMUM_USEFUL_MS / 60_000) + " minutes are not counted.");
        }

        SessionRecord latest = useful.get(useful.size() - 1);
        List<SessionRecord> earlier = useful.subList(0, useful.size() - 1);

        List<MetricShift> shifts = new ArrayList<>();
        for (MetricId metric : MetricId.values()) {
            shiftFor(metric, latest, earlier).ifPresent(shifts::add);
        }

        String note = earlier.size() >= MINIMUM_HISTORY
                ? "Compared against " + earlier.size() + " earlier session(s)."
                : "Only " + earlier.size() + " earlier session(s) to compare against, which is too few "
                        + "to be confident. Treat anything below as a hint, not a finding.";

        return new Comparison(earlier.size(), shifts, note);
    }

    private static java.util.Optional<MetricShift> shiftFor(MetricId metric, SessionRecord latest,
                                                            List<SessionRecord> earlier) {
        Double current = latest.metricMeans().get(metric);
        if (current == null) {
            return java.util.Optional.empty();
        }

        List<Double> values = new ArrayList<>();
        for (SessionRecord record : earlier) {
            Double value = record.metricMeans().get(metric);
            if (value != null) {
                values.add(value);
            }
        }
        if (values.size() < 2) {
            return java.util.Optional.empty();
        }

        Welford summary = new Welford();
        values.forEach(summary::add);
        double mean = summary.mean();
        double stdDev = summary.stdDev();

        double divisor = Math.max(stdDev, Math.abs(mean) * 0.02 + 1e-9);
        double sigma = (current - mean) / divisor;

        return java.util.Optional.of(new MetricShift(metric, current, mean, stdDev, sigma,
                persisted(metric, current, mean, divisor, earlier)));
    }

    private static boolean persisted(MetricId metric, double current, double historicalMean,
                                     double divisor, List<SessionRecord> earlier) {
        int window = Math.min(PERSISTENCE_WINDOW, earlier.size());
        if (window < 2) {
            return false;
        }
        double direction = Math.signum(current - historicalMean);
        int agreeing = 0;
        int considered = 0;

        for (int i = earlier.size() - 1; i >= earlier.size() - window; i--) {
            Double value = earlier.get(i).metricMeans().get(metric);
            if (value == null) {
                continue;
            }
            considered++;
            double sigma = (value - historicalMean) / divisor;
            if (Math.signum(sigma) == direction && Math.abs(sigma) >= NOTABLE_SIGMA / 2) {
                agreeing++;
            }
        }
        return considered >= 2 && agreeing >= Math.max(2, considered - 1);
    }

    public static String toPromptDigest(Comparison comparison, int maxChars) {
        StringBuilder out = new StringBuilder(256);
        out.append("Session-to-session comparison:\n").append(comparison.note()).append('\n');

        List<MetricShift> notable = comparison.notableShifts();
        if (notable.isEmpty()) {
            out.append("Nothing changed noticeably between this session and their earlier ones.\n");
        } else {
            for (MetricShift shift : notable) {
                out.append("- ").append(shift.describe()).append('\n');
            }
            out.append(comparison.hasPersistentChange()
                    ? "At least one change has persisted across sessions, which is more meaningful than a "
                    + "single unusual evening.\n"
                    : "Every change is confined to this session, which most often means equipment, lag, or "
                    + "simply a different sort of evening.\n");
        }
        out.append("This compares a player against their own past sessions. It is not evidence of cheating, "
                + "and never justifies a punishment on its own.");

        String rendered = out.toString();
        return rendered.length() <= maxChars ? rendered : rendered.substring(0, maxChars) + "...";
    }
}
