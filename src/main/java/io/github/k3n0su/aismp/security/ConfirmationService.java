package io.github.k3n0su.aismp.security;

import io.github.k3n0su.aismp.util.Clock;
import io.github.k3n0su.aismp.util.Ids;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class ConfirmationService {

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Clock clock;
    private final long timeoutMillis;

    private final AtomicLong issued = new AtomicLong();
    private final AtomicLong confirmed = new AtomicLong();
    private final AtomicLong expired = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();

    public ConfirmationService(long timeoutMillis, Clock clock) {
        this.timeoutMillis = timeoutMillis;
        this.clock = clock;
    }

    public String issue(String requesterId, String toolName, String summary, Object payload) {
        expireStale();
        String token = Ids.confirmationToken();
        pending.put(token, new Pending(requesterId, toolName, summary, payload,
                clock.monotonicMillis()));
        issued.incrementAndGet();
        return token;
    }

    public Result redeem(String token, String requesterId) {
        if (token == null || token.isBlank()) {
            rejected.incrementAndGet();
            return Result.notFound();
        }
        String normalised = token.trim().toUpperCase(java.util.Locale.ROOT);

        Pending found = pending.get(normalised);
        if (found == null) {
            expireStale();
            rejected.incrementAndGet();
            return Result.notFound();
        }
        if (clock.monotonicMillis() - found.issuedAtMillis > timeoutMillis) {
            pending.remove(normalised);
            expired.incrementAndGet();
            expireStale();
            return Result.expired(found.toolName);
        }
        if (!found.requesterId.equals(requesterId)) {
            rejected.incrementAndGet();
            return Result.wrongRequester(found.toolName);
        }
        if (pending.remove(normalised) == null) {
            rejected.incrementAndGet();
            return Result.notFound();
        }
        confirmed.incrementAndGet();
        return Result.confirmed(found.toolName, found.summary, found.payload);
    }

    public int cancelAllFor(String requesterId) {
        int removed = 0;
        for (Map.Entry<String, Pending> entry : pending.entrySet()) {
            if (entry.getValue().requesterId.equals(requesterId)
                    && pending.remove(entry.getKey()) != null) {
                removed++;
            }
        }
        return removed;
    }

    public Optional<String> describePendingFor(String requesterId) {
        expireStale();
        return pending.values().stream()
                .filter(entry -> entry.requesterId.equals(requesterId))
                .max(java.util.Comparator.comparingLong(entry -> entry.issuedAtMillis))
                .map(entry -> entry.summary);
    }

    private void expireStale() {
        long now = clock.monotonicMillis();
        pending.entrySet().removeIf(entry -> {
            boolean stale = now - entry.getValue().issuedAtMillis > timeoutMillis;
            if (stale) {
                expired.incrementAndGet();
            }
            return stale;
        });
    }

    public int pendingCount() {
        expireStale();
        return pending.size();
    }

    public long issuedCount() {
        return issued.get();
    }

    public long confirmedCount() {
        return confirmed.get();
    }

    public long expiredCount() {
        return expired.get();
    }

    public long rejectedCount() {
        return rejected.get();
    }

    public void clear() {
        pending.clear();
    }

    public long timeoutMillis() {
        return timeoutMillis;
    }

    private record Pending(String requesterId, String toolName, String summary, Object payload,
                           long issuedAtMillis) {
    }

    public record Result(Status status, String toolName, String summary, Object payload) {

        public enum Status {
            CONFIRMED,
            NOT_FOUND,
            EXPIRED,
            WRONG_REQUESTER
        }

        static Result confirmed(String toolName, String summary, Object payload) {
            return new Result(Status.CONFIRMED, toolName, summary, payload);
        }

        static Result notFound() {
            return new Result(Status.NOT_FOUND, null, null, null);
        }

        static Result expired(String toolName) {
            return new Result(Status.EXPIRED, toolName, null, null);
        }

        static Result wrongRequester(String toolName) {
            return new Result(Status.WRONG_REQUESTER, toolName, null, null);
        }

        public boolean isConfirmed() {
            return status == Status.CONFIRMED;
        }

        public String message() {
            return switch (status) {
                case CONFIRMED -> "Confirmed: " + summary;
                case NOT_FOUND -> "That confirmation code is not recognised. "
                        + "It may already have been used, or mistyped.";
                case EXPIRED -> "That confirmation code has expired. "
                        + "Ask again to get a fresh one.";
                case WRONG_REQUESTER -> "That confirmation code was issued to someone else.";
            };
        }
    }
}
