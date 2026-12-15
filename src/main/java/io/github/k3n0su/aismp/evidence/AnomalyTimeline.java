package io.github.k3n0su.aismp.evidence;

import io.github.k3n0su.aismp.behavior.MetricId;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

public final class AnomalyTimeline {

    public static final int CAPACITY = 240;

    public record Point(
            long atEpochMs,
            double confidence,
            List<MetricId> deviatingMetrics,
            boolean serverLagging,
            boolean provisionalBaseline
    ) {

        public Point {
            deviatingMetrics = List.copyOf(deviatingMetrics);
        }

        public String describe() {
            String time = java.time.Instant.ofEpochMilli(atEpochMs)
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));

            StringBuilder out = new StringBuilder();
            out.append(time).append("  ").append(bar())
                    .append(String.format(Locale.ROOT, " %3.0f%%", confidence * 100));

            if (serverLagging) {
                out.append("  [server lagging]");
            }
            if (provisionalBaseline) {
                out.append("  [provisional]");
            }
            if (!deviatingMetrics.isEmpty()) {
                out.append("  ");
                for (int i = 0; i < deviatingMetrics.size(); i++) {
                    if (i > 0) {
                        out.append(", ");
                    }
                    out.append(deviatingMetrics.get(i).name().toLowerCase(Locale.ROOT));
                }
            }
            return out.toString();
        }

        private String bar() {
            int filled = (int) Math.round(Math.max(0, Math.min(1, confidence)) * 10);
            return "[" + "#".repeat(filled) + ".".repeat(10 - filled) + "]";
        }
    }

    private final Deque<Point> points = new ArrayDeque<>(CAPACITY);

    public void record(Point point) {
        if (point == null) {
            return;
        }
        if (points.size() >= CAPACITY) {
            points.removeFirst();
        }
        points.addLast(point);
    }

    public List<Point> points() {
        return List.copyOf(points);
    }

    public int size() {
        return points.size();
    }

    public boolean isEmpty() {
        return points.isEmpty();
    }

    public List<Point> snapshot() {
        return List.copyOf(points);
    }

    public static List<String> render(List<Point> points, int maxRows) {
        if (points == null || points.isEmpty()) {
            return List.of("No timeline was recorded. Analysis had not run yet during this session.");
        }

        List<String> out = new ArrayList<>();
        List<Point> shown = points.size() <= maxRows
                ? points
                : points.subList(points.size() - maxRows, points.size());

        if (shown.size() < points.size()) {
            out.add("Showing the last " + shown.size() + " of " + points.size() + " analysis passes.");
        }
        for (Point point : shown) {
            out.add(point.describe());
        }
        out.add(interpret(points));
        return out;
    }

    public static String interpret(List<Point> points) {
        if (points == null || points.size() < 3) {
            return "Too few analysis passes to say anything about the shape of this yet.";
        }

        double first = points.get(0).confidence();
        double last = points.get(points.size() - 1).confidence();
        double peak = 0;
        long laggingWhileHigh = 0;
        long high = 0;

        for (Point point : points) {
            peak = Math.max(peak, point.confidence());
            if (point.confidence() >= 0.5) {
                high++;
                if (point.serverLagging()) {
                    laggingWhileHigh++;
                }
            }
        }

        if (high > 0 && laggingWhileHigh >= high * 0.6) {
            return "Most of the elevated readings happened while the server was lagging, which regularises "
                    + "client timings and makes anyone look automated. Treat this as very weak evidence.";
        }

        if (peak < 0.4) {
            return "Confidence stayed low throughout. Nothing here is worth acting on.";
        }
        if (last >= 0.6 && first < 0.4) {
            return "This began at a normal level and rose during the session, ending high. A change within a "
                    + "single session is not explained by new equipment or by how they usually play, so it "
                    + "is the shape most worth spectating.";
        }
        if (first >= 0.6 && last >= 0.6) {
            return "Confidence was already high when the session started and stayed there. That is as "
                    + "consistent with this simply being how they play as with anything else - check whether "
                    + "their baseline is short.";
        }
        if (peak >= 0.6 && last < 0.4) {
            return "Confidence peaked and then fell back. A transient spike is most often a burst of unusual "
                    + "activity rather than a change in behaviour.";
        }
        return "Confidence moved around without a clear trend, which is normal variation.";
    }
}
