package io.github.k3n0su.aismp.util;

public interface Clock {

    long epochMillis();

    long monotonicMillis();

    static Clock system() {
        return SystemClock.INSTANCE;
    }

    static Fixed fixed(long startEpochMillis) {
        return new Fixed(startEpochMillis);
    }

    static Fixed fixed() {
        return new Fixed(0L);
    }

    final class SystemClock implements Clock {
        private static final SystemClock INSTANCE = new SystemClock();

        private SystemClock() {
        }

        @Override
        public long epochMillis() {
            return System.currentTimeMillis();
        }

        @Override
        public long monotonicMillis() {
            return System.nanoTime() / 1_000_000L;
        }
    }

    final class Fixed implements Clock {
        private long epoch;
        private long monotonic;

        private Fixed(long startEpochMillis) {
            this.epoch = startEpochMillis;
            this.monotonic = 0L;
        }

        @Override
        public long epochMillis() {
            return epoch;
        }

        @Override
        public long monotonicMillis() {
            return monotonic;
        }

        public Fixed advance(long millis) {
            if (millis < 0) {
                throw new IllegalArgumentException("cannot advance a monotonic clock backwards: " + millis);
            }
            epoch += millis;
            monotonic += millis;
            return this;
        }

        public Fixed skewWallClock(long millis) {
            epoch += millis;
            return this;
        }
    }
}
