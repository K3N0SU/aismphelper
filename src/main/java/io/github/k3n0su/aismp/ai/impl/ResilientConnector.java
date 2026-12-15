package io.github.k3n0su.aismp.ai.impl;

import io.github.k3n0su.aismp.ai.BackendHealth;
import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.ai.ModelException;
import io.github.k3n0su.aismp.ai.StreamHandler;
import io.github.k3n0su.aismp.ai.StructuredOutputDialect;
import io.github.k3n0su.aismp.util.Clock;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

public final class ResilientConnector implements LocalModelConnector {

    private final LocalModelConnector delegate;
    private final CircuitBreaker breaker;
    private final ResponseCache cache;
    private final Semaphore concurrency;
    private final int maxConcurrent;

    private final AtomicLong totalRequests = new AtomicLong();
    private final AtomicLong totalFailures = new AtomicLong();
    private final AtomicLong rejectedForConcurrency = new AtomicLong();

    public ResilientConnector(LocalModelConnector delegate, int maxConcurrent, int cacheSize,
                              long cacheTtlMillis, Clock clock) {
        this.delegate = delegate;
        this.maxConcurrent = Math.max(1, maxConcurrent);
        this.concurrency = new Semaphore(this.maxConcurrent);
        this.cache = new ResponseCache(cacheSize, cacheTtlMillis, clock);
        this.breaker = new CircuitBreaker(3, 30_000L, clock);
    }

    @Override
    public String id() {
        return delegate.id();
    }

    @Override
    public String baseUrl() {
        return delegate.baseUrl();
    }

    @Override
    public StructuredOutputDialect dialect() {
        return delegate.dialect();
    }

    @Override
    public CompletableFuture<ChatResponse> chat(ChatRequest request) {
        ChatResponse cached = cache.get(request);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        return guarded(() -> delegate.chat(request)
                .thenApply(response -> {
                    cache.put(request, response);
                    return response;
                }));
    }

    @Override
    public CompletableFuture<ChatResponse> chatStreaming(ChatRequest request, StreamHandler handler) {
        return guarded(() -> delegate.chatStreaming(request, handler));
    }

    @Override
    public CompletableFuture<List<float[]>> embed(List<String> texts, String model) {
        return delegate.embed(texts, model);
    }

    @Override
    public CompletableFuture<BackendHealth> health() {
        return delegate.health();
    }

    @Override
    public CompletableFuture<StructuredOutputDialect> probeDialect() {
        return delegate.probeDialect();
    }

    private <T> CompletableFuture<T> guarded(java.util.function.Supplier<CompletableFuture<T>> call) {
        if (!breaker.allowRequest()) {
            return CompletableFuture.failedFuture(
                    new ModelException.CircuitOpen(breaker.retryInMillis()));
        }
        if (!concurrency.tryAcquire()) {
            rejectedForConcurrency.incrementAndGet();
            return CompletableFuture.failedFuture(new ModelException.RateLimited(
                    "All " + maxConcurrent + " inference slots are busy. "
                            + "Wait for the current request to finish, or raise "
                            + "security.max-concurrent-requests."));
        }

        totalRequests.incrementAndGet();
        CompletableFuture<T> future;
        try {
            future = call.get();
        } catch (RuntimeException immediate) {
            concurrency.release();
            breaker.recordFailure();
            totalFailures.incrementAndGet();
            return CompletableFuture.failedFuture(immediate);
        }

        return future.whenComplete((value, error) -> {
            concurrency.release();
            if (error != null) {
                totalFailures.incrementAndGet();
                if (countsAgainstHealth(error)) {
                    breaker.recordFailure();
                }
            } else {
                breaker.recordSuccess();
            }
        });
    }

    static boolean countsAgainstHealth(Throwable error) {
        Throwable cause = error;
        while ((cause instanceof java.util.concurrent.CompletionException
                || cause instanceof java.util.concurrent.ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof ModelException.SchemaRejected) {
            return false;
        }
        if (cause instanceof ModelException.Protocol) {
            return false;
        }
        if (cause instanceof ModelException.RateLimited) {
            return false;
        }
        if (cause instanceof ModelException.CircuitOpen) {
            return false;
        }
        return true;
    }

    public CircuitBreaker breaker() {
        return breaker;
    }

    public ResponseCache cache() {
        return cache;
    }

    public long totalRequests() {
        return totalRequests.get();
    }

    public long totalFailures() {
        return totalFailures.get();
    }

    public long rejectedForConcurrency() {
        return rejectedForConcurrency.get();
    }

    public int availableSlots() {
        return concurrency.availablePermits();
    }

    public int maxConcurrent() {
        return maxConcurrent;
    }

    @Override
    public void close() {
        delegate.close();
    }
}
