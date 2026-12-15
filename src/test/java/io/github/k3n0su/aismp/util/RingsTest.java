package io.github.k3n0su.aismp.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RingsTest {

    @Nested
    @DisplayName("DoubleRing")
    class DoubleRingTests {

        @Test
        @DisplayName("rejects a non-positive capacity")
        void rejectsBadCapacity() {
            assertThrows(IllegalArgumentException.class, () -> new DoubleRing(0));
            assertThrows(IllegalArgumentException.class, () -> new DoubleRing(-1));
        }

        @Test
        @DisplayName("reports size and fullness before wrapping")
        void tracksSizeBeforeWrap() {
            DoubleRing ring = new DoubleRing(3);
            assertEquals(0, ring.size());
            assertFalse(ring.isFull());
            ring.add(1.0);
            ring.add(2.0);
            assertEquals(2, ring.size());
            assertFalse(ring.isFull());
            ring.add(3.0);
            assertTrue(ring.isFull());
            assertEquals(3, ring.size());
        }

        @Test
        @DisplayName("evicts oldest first once at capacity and keeps size pinned")
        void evictsOldest() {
            DoubleRing ring = new DoubleRing(3);
            for (int i = 1; i <= 5; i++) {
                ring.add(i);
            }
            assertEquals(3, ring.size());
            assertArrayEquals(new double[]{3.0, 4.0, 5.0}, ring.toArrayOldestFirst());
        }

        @Test
        @DisplayName("recent(0) is the newest value, and indexing walks backwards")
        void recentWalksBackwards() {
            DoubleRing ring = new DoubleRing(4);
            ring.add(10.0);
            ring.add(20.0);
            ring.add(30.0);
            assertEquals(30.0, ring.recent(0));
            assertEquals(20.0, ring.recent(1));
            assertEquals(10.0, ring.recent(2));
        }

        @Test
        @DisplayName("recent() bounds-checks rather than returning stale slots")
        void recentBoundsChecks() {
            DoubleRing ring = new DoubleRing(4);
            ring.add(1.0);
            assertThrows(IndexOutOfBoundsException.class, () -> ring.recent(1));
            assertThrows(IndexOutOfBoundsException.class, () -> ring.recent(-1));
        }

        @Test
        @DisplayName("clear resets to empty")
        void clearResets() {
            DoubleRing ring = new DoubleRing(2);
            ring.add(1.0);
            ring.add(2.0);
            ring.clear();
            assertEquals(0, ring.size());
            assertFalse(ring.isFull());
            assertArrayEquals(new double[0], ring.toArrayOldestFirst());
        }
    }

    @Nested
    @DisplayName("TimedRing")
    class TimedRingTests {

        @Test
        @DisplayName("counts only samples inside the window")
        void countsWithinWindow() {
            TimedRing ring = new TimedRing(10);
            ring.add(1.0, 1_000L);
            ring.add(2.0, 2_000L);
            ring.add(3.0, 3_000L);
            assertEquals(2, ring.countWithin(3_500L, 1_500L));
            assertEquals(3, ring.countWithin(3_500L, 5_000L));
            assertEquals(0, ring.countWithin(3_500L, 100L));
        }

        @Test
        @DisplayName("returns in-window samples oldest first")
        void windowIsOldestFirst() {
            TimedRing ring = new TimedRing(10);
            ring.add(1.0, 1_000L);
            ring.add(2.0, 2_000L);
            ring.add(3.0, 3_000L);
            assertArrayEquals(new double[]{2.0, 3.0}, ring.within(3_500L, 1_500L));
        }

        @Test
        @DisplayName("goes quiet as samples age out — the property the analysis depends on")
        void agesOut() {
            TimedRing ring = new TimedRing(10);
            for (int i = 0; i < 5; i++) {
                ring.add(1.0, i * 100L);
            }
            assertEquals(5, ring.countWithin(400L, 1_000L));
            assertEquals(0, ring.countWithin(60_000L, 1_000L));
            assertArrayEquals(new double[0], ring.within(60_000L, 1_000L));
        }

        @Test
        @DisplayName("window is bounded by capacity as well as by time")
        void windowBoundedByCapacity() {
            TimedRing ring = new TimedRing(3);
            for (int i = 0; i < 6; i++) {
                ring.add(i, i * 10L);
            }
            assertArrayEquals(new double[]{3.0, 4.0, 5.0}, ring.within(50L, 10_000L));
        }

        @Test
        @DisplayName("newestTime reports staleness without allocating")
        void newestTime() {
            TimedRing ring = new TimedRing(4);
            assertEquals(Long.MIN_VALUE, ring.newestTime());
            ring.add(1.0, 500L);
            ring.add(2.0, 900L);
            assertEquals(900L, ring.newestTime());
        }

        @Test
        @DisplayName("clear resets to empty")
        void clearResets() {
            TimedRing ring = new TimedRing(4);
            ring.add(1.0, 100L);
            ring.clear();
            assertEquals(0, ring.size());
            assertEquals(Long.MIN_VALUE, ring.newestTime());
        }
    }

    @Nested
    @DisplayName("RingBuffer")
    class RingBufferTests {

        @Test
        @DisplayName("evicts oldest and preserves oldest-first order")
        void evictsOldest() {
            RingBuffer<String> ring = new RingBuffer<>(3);
            ring.add("a");
            ring.add("b");
            ring.add("c");
            ring.add("d");
            assertEquals(List.of("b", "c", "d"), ring.toListOldestFirst());
            assertEquals("d", ring.newest());
        }

        @Test
        @DisplayName("newest is null when empty rather than throwing")
        void newestWhenEmpty() {
            assertNull(new RingBuffer<String>(2).newest());
        }

        @Test
        @DisplayName("returned snapshot is immutable")
        void snapshotImmutable() {
            RingBuffer<String> ring = new RingBuffer<>(2);
            ring.add("a");
            List<String> snapshot = ring.toListOldestFirst();
            assertThrows(UnsupportedOperationException.class, () -> snapshot.add("b"));
        }

        @Test
        @DisplayName("clear releases references so retained objects can be collected")
        void clearReleasesReferences() {
            RingBuffer<String> ring = new RingBuffer<>(2);
            ring.add("a");
            ring.add("b");
            ring.clear();
            assertEquals(0, ring.size());
            assertNull(ring.newest());
        }
    }
}
