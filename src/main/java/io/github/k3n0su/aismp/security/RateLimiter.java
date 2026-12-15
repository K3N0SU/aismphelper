package io.github.k3n0su.aismp.security;

import io.github.k3n0su.aismp.util.Clock;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class RateLimiter {

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int capacity;
    private final double refillPerMillisecond;

    private final AtomicLong allowed = new AtomicLong();
    private final AtomicLong throttled = new AtomicLong();

    public RateLimiter(int requestsPerMinute, int burst, Clock clock) {
        if (requestsPerMinute < 1) {
            throw new IllegalArgumentException("requestsPerMinute must be >= 1");
        }
        if (burst < 1) {
            throw new IllegalArgumentException("burst must be >= 1");
        }
        this.capacity = burst;
        this.refillPerMillisecond = requestsPerMinute / 60_000.0;
        this.clock = clock;
    }

    public boolean tryAcquire(String requesterId) {
        Bucket bucket = buckets.computeIfAbsent(requesterId,
                key -> new Bucket(capacity, clock.monotonicMillis()));

        synchronized (bucket) {
            long now = clock.monotonicMillis();
            bucket.refill(now, refillPerMillisecond, capacity);
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0;
                allowed.incrementAndGet();
                return true;
            }
            throttled.incrementAndGet();
            return false;
        }
    }

    public long millisUntilNextToken(String requesterId) {
        Bucket bucket = buckets.get(requesterId);
        if (bucket == null) {
            return 0L;
        }
        synchronized (bucket) {
            bucket.refill(clock.monotonicMillis(), refillPerMillisecond, capacity);
            if (bucket.tokens >= 1.0) {
                return 0L;
            }
            double needed = 1.0 - bucket.tokens;
            return (long) Math.ceil(needed / refillPerMillisecond);
        }
    }

    public double availableTokens(String requesterId) {
        Bucket bucket = buckets.get(requesterId);
        if (bucket == null) {
            return capacity;
        }
        synchronized (bucket) {
            bucket.refill(clock.monotonicMillis(), refillPerMillisecond, capacity);
            return bucket.tokens;
        }
    }

    public void forget(String requesterId) {
        buckets.remove(requesterId);
    }

    public long allowedCount() {
        return allowed.get();
    }

    public long throttledCount() {
        return throttled.get();
    }

    public int trackedRequesters() {
        return buckets.size();
    }

    public void reset() {
        buckets.clear();
    }

    public int burstCapacity() {
        return capacity;
    }

    private static final class Bucket {
        private double tokens;
        private long lastRefillMillis;

        Bucket(int initialTokens, long nowMillis) {
            this.tokens = initialTokens;
            this.lastRefillMillis = nowMillis;
        }

        void refill(long nowMillis, double ratePerMillisecond, int capacity) {
            long elapsed = nowMillis - lastRefillMillis;
            if (elapsed <= 0) {
                return;
            }
            tokens = Math.min(capacity, tokens + elapsed * ratePerMillisecond);
            lastRefillMillis = nowMillis;
        }
    }
}
