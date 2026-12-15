package io.github.k3n0su.aismp.ai.impl;

import io.github.k3n0su.aismp.util.Clock;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class CircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final int failureThreshold;
    private final long openDurationMillis;
    private final Clock clock;

    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicLong openedAtMillis = new AtomicLong();
    private final AtomicReference<Boolean> probeAvailable = new AtomicReference<>(false);

    private final AtomicLong totalRejected = new AtomicLong();
    private final AtomicLong totalTrips = new AtomicLong();

    public CircuitBreaker(int failureThreshold, long openDurationMillis, Clock clock) {
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("failureThreshold must be >= 1");
        }
        this.failureThreshold = failureThreshold;
        this.openDurationMillis = openDurationMillis;
        this.clock = clock;
    }

    public boolean allowRequest() {
        State current = state.get();

        if (current == State.CLOSED) {
            return true;
        }

        if (current == State.OPEN) {
            if (clock.monotonicMillis() - openedAtMillis.get() < openDurationMillis) {
                totalRejected.incrementAndGet();
                return false;
            }
            if (state.compareAndSet(State.OPEN, State.HALF_OPEN)) {
                probeAvailable.set(true);
            }
            current = state.get();
        }

        if (current == State.HALF_OPEN) {
            if (probeAvailable.compareAndSet(true, false)) {
                return true;
            }
            totalRejected.incrementAndGet();
            return false;
        }

        return true;
    }

    public void recordSuccess() {
        consecutiveFailures.set(0);
        State previous = state.getAndSet(State.CLOSED);
        if (previous != State.CLOSED) {
            probeAvailable.set(false);
        }
    }

    public void recordFailure() {
        if (state.get() == State.HALF_OPEN) {
            trip();
            return;
        }
        if (consecutiveFailures.incrementAndGet() >= failureThreshold) {
            trip();
        }
    }

    private void trip() {
        openedAtMillis.set(clock.monotonicMillis());
        probeAvailable.set(false);
        State previous = state.getAndSet(State.OPEN);
        if (previous != State.OPEN) {
            totalTrips.incrementAndGet();
        }
    }

    public State state() {
        return state.get();
    }

    public boolean isOpen() {
        return state.get() == State.OPEN;
    }

    public long retryInMillis() {
        if (state.get() != State.OPEN) {
            return 0L;
        }
        long remaining = openDurationMillis - (clock.monotonicMillis() - openedAtMillis.get());
        return Math.max(0L, remaining);
    }

    public int consecutiveFailures() {
        return consecutiveFailures.get();
    }

    public long totalRejected() {
        return totalRejected.get();
    }

    public long totalTrips() {
        return totalTrips.get();
    }

    public void reset() {
        consecutiveFailures.set(0);
        probeAvailable.set(false);
        state.set(State.CLOSED);
    }
}
