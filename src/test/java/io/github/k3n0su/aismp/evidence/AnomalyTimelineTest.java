package io.github.k3n0su.aismp.evidence;

import io.github.k3n0su.aismp.behavior.MetricId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnomalyTimelineTest {

    private static final long START = 1_700_000_000_000L;

    private static AnomalyTimeline.Point point(int index, double confidence, boolean lagging) {
        return new AnomalyTimeline.Point(START + index * 30_000L, confidence,
                confidence >= 0.5 ? List.of(MetricId.CLICK_INTERVAL_CV) : List.of(),
                lagging, false);
    }

    private static List<AnomalyTimeline.Point> ramp(int count, double from, double to,
                                                    boolean lagging) {
        List<AnomalyTimeline.Point> points = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            double t = count == 1 ? 1 : (double) i / (count - 1);
            points.add(point(i, from + (to - from) * t, lagging));
        }
        return points;
    }

    private static List<AnomalyTimeline.Point> flat(int count, double confidence, boolean lagging) {
        List<AnomalyTimeline.Point> points = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            points.add(point(i, confidence, lagging));
        }
        return points;
    }

    @Nested
    @DisplayName("recording")
    class Recording {

        @Test
        @DisplayName("points are kept oldest first and the oldest drop at capacity")
        void ringBehaviour() {
            AnomalyTimeline timeline = new AnomalyTimeline();
            for (int i = 0; i < AnomalyTimeline.CAPACITY + 50; i++) {
                timeline.record(point(i, i / 1000.0, false));
            }

            assertEquals(AnomalyTimeline.CAPACITY, timeline.size(),
                    "the ring must be bounded, or a long session grows without limit");
            List<AnomalyTimeline.Point> points = timeline.points();
            assertTrue(points.get(0).atEpochMs() < points.get(points.size() - 1).atEpochMs(),
                    "points must be ordered oldest first, which is how a human reads a timeline");
        }

        @Test
        @DisplayName("a snapshot does not change when more points are recorded")
        void snapshotIsDetached() {
            AnomalyTimeline timeline = new AnomalyTimeline();
            timeline.record(point(0, 0.9, false));
            List<AnomalyTimeline.Point> snapshot = timeline.snapshot();

            timeline.record(point(1, 0.1, false));

            assertEquals(1, snapshot.size(), "the snapshot must not have grown");
            assertEquals(2, timeline.size());
        }

        @Test
        @DisplayName("a null point is ignored rather than throwing")
        void nullIsIgnored() {
            AnomalyTimeline timeline = new AnomalyTimeline();
            timeline.record(null);
            assertTrue(timeline.isEmpty());
        }
    }

    @Nested
    @DisplayName("interpretation")
    class Interpretation {

        @Test
        @DisplayName("a rise within one session is called out as the shape most worth spectating")
        void riseWithinSession() {
            String reading = AnomalyTimeline.interpret(ramp(12, 0.10, 0.85, false));

            assertTrue(reading.contains("rose during the session"), reading);
            assertTrue(reading.contains("spectating"), reading);
        }

        @Test
        @DisplayName("already-high-and-stayed-high is qualified rather than reported as a finding")
        void highThroughout() {
            String reading = AnomalyTimeline.interpret(flat(12, 0.85, false));

            assertTrue(reading.contains("already high"), reading);
            assertTrue(reading.toLowerCase().contains("how they play"), reading);
        }

        @Test
        @DisplayName("a spike that fell back is described as transient")
        void transientSpike() {
            List<AnomalyTimeline.Point> points = new ArrayList<>();
            points.addAll(flat(4, 0.15, false));
            points.add(point(4, 0.85, false));
            points.addAll(flat(4, 0.15, false));

            String reading = AnomalyTimeline.interpret(points);
            assertTrue(reading.contains("peaked and then fell back"), reading);
        }

        @Test
        @DisplayName("a consistently low timeline says there is nothing to act on")
        void nothingToSee() {
            String reading = AnomalyTimeline.interpret(flat(12, 0.10, false));
            assertTrue(reading.contains("stayed low"), reading);
            assertTrue(reading.contains("Nothing here is worth acting on"), reading);
        }

        @Test
        @DisplayName("lag explains the readings before their shape is described")
        void lagExplanationWinsOverShape() {
            List<AnomalyTimeline.Point> points = new ArrayList<>();
            points.addAll(flat(4, 0.15, false));
            for (int i = 4; i < 12; i++) {
                points.add(point(i, 0.80, true));
            }

            String reading = AnomalyTimeline.interpret(points);

            assertTrue(reading.contains("while the server was lagging"), reading);
            assertTrue(reading.contains("very weak evidence"), reading);
            assertFalse(reading.contains("worth spectating"),
                    "the lag explanation must replace the shape, not sit beside it: " + reading);
        }

        @Test
        @DisplayName("occasional lag does not suppress a genuine finding")
        void occasionalLagDoesNotSuppress() {
            List<AnomalyTimeline.Point> points = new ArrayList<>();
            points.addAll(flat(4, 0.15, false));
            points.add(point(4, 0.80, true));
            for (int i = 5; i < 14; i++) {
                points.add(point(i, 0.85, false));
            }

            String reading = AnomalyTimeline.interpret(points);
            assertFalse(reading.contains("very weak evidence"),
                    "one laggy pass out of ten must not suppress the finding: " + reading);
        }

        @Test
        @DisplayName("too few points says so rather than guessing at a shape")
        void tooFewPoints() {
            assertTrue(AnomalyTimeline.interpret(List.of()).contains("Too few"));
            assertTrue(AnomalyTimeline.interpret(flat(2, 0.9, false)).contains("Too few"));
            assertTrue(AnomalyTimeline.interpret(null).contains("Too few"));
        }
    }

    @Nested
    @DisplayName("rendering")
    class Rendering {

        @Test
        @DisplayName("an empty timeline renders an explanation rather than nothing")
        void emptyRendersExplanation() {
            List<String> rendered = AnomalyTimeline.render(List.of(), 10);
            assertEquals(1, rendered.size());
            assertTrue(rendered.get(0).contains("No timeline"));
        }

        @Test
        @DisplayName("rendering caps rows, keeps the most recent, and says it truncated")
        void truncationIsStated() {
            List<String> rendered = AnomalyTimeline.render(ramp(60, 0.1, 0.9, false), 10);

            assertTrue(rendered.get(0).contains("last 10 of 60"),
                    "truncation must be visible: " + rendered.get(0));
            assertEquals(12, rendered.size());
        }

        @Test
        @DisplayName("a lagging row is marked, and the interpretation is always last")
        void lagIsMarkedPerRow() {
            List<String> rendered = AnomalyTimeline.render(flat(6, 0.8, true), 24);

            assertTrue(rendered.stream().anyMatch(line -> line.contains("[server lagging]")),
                    "each affected row must carry the marker, not just the summary");
            assertTrue(rendered.get(rendered.size() - 1).contains("lagging"),
                    "the interpretation belongs last, after the evidence it describes");
        }

        @Test
        @DisplayName("a row shows a bar so the shape reads without parsing numbers")
        void rowHasBar() {
            String row = point(0, 0.5, false).describe();
            assertTrue(row.contains("[#####.....]"), row);
            assertTrue(row.contains("50%"), row);
            assertTrue(row.contains("click_interval_cv"),
                    "the deviating metric belongs on the row: " + row);
        }
    }
}
