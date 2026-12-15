package io.github.k3n0su.aismp.execution;

import io.github.k3n0su.aismp.Lifecycle;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class MainThreadDispatcher implements Lifecycle {

    private final JavaPlugin plugin;
    private final Logger logger;
    private final TickBudget budget;
    private final Queue<PendingTask<?>> queue = new ConcurrentLinkedQueue<>();

    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong timedOut = new AtomicLong();
    private final AtomicLong inlineRuns = new AtomicLong();

    private BukkitTask drainTask;
    private volatile boolean running;

    public MainThreadDispatcher(JavaPlugin plugin, TickBudget budget) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.budget = budget;
    }

    @Override
    public String name() {
        return "MainThreadDispatcher";
    }

    @Override
    public void start() {
        running = true;
        drainTask = Bukkit.getScheduler().runTaskTimer(plugin, this::drain, 1L, 1L);
    }

    @Override
    public void stop() {
        running = false;
        if (drainTask != null) {
            drainTask.cancel();
            drainTask = null;
        }
        PendingTask<?> pending;
        while ((pending = queue.poll()) != null) {
            pending.future.completeExceptionally(
                    new IllegalStateException("AiSMPHelper is shutting down; main-thread work cancelled"));
        }
    }

    public <T> CompletableFuture<T> submit(Supplier<T> work, Duration timeout) {
        submitted.incrementAndGet();

        if (Bukkit.isPrimaryThread()) {
            inlineRuns.incrementAndGet();
            CompletableFuture<T> immediate = new CompletableFuture<>();
            runNow(new PendingTask<>(work, immediate, System.nanoTime(), timeout.toMillis()));
            return immediate;
        }

        if (!running) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("main-thread dispatcher is not running"));
        }

        CompletableFuture<T> future = new CompletableFuture<>();
        queue.add(new PendingTask<>(work, future, System.nanoTime(), timeout.toMillis()));
        return future;
    }

    public <T> CompletableFuture<T> submit(Supplier<T> work) {
        return submit(work, Duration.ofSeconds(5));
    }

    public CompletableFuture<Void> run(Runnable work, Duration timeout) {
        return submit(() -> {
            work.run();
            return null;
        }, timeout);
    }

    private void drain() {
        if (queue.isEmpty()) {
            return;
        }
        long tick = currentTick();

        while (!queue.isEmpty()) {
            if (!budget.canRunMore(tick)) {
                budget.recordDeferral();
                return;
            }
            PendingTask<?> task = queue.poll();
            if (task == null) {
                return;
            }
            runNow(task);
        }
    }

    private <T> void runNow(PendingTask<T> task) {
        long waitedMillis = (System.nanoTime() - task.queuedAtNanos) / 1_000_000L;
        if (waitedMillis > task.timeoutMillis) {
            timedOut.incrementAndGet();
            task.future.completeExceptionally(new TimeoutException(
                    "main-thread work waited " + waitedMillis + "ms, over its "
                            + task.timeoutMillis + "ms budget, and was dropped"));
            return;
        }

        long startNanos = System.nanoTime();
        try {
            T result = task.work.get();
            task.future.complete(result);
            completed.incrementAndGet();
        } catch (Throwable t) {
            failed.incrementAndGet();
            task.future.completeExceptionally(t);
            logger.log(Level.WARNING, "Main-thread AI task threw", t);
        } finally {
            budget.recordSpend(currentTick(), System.nanoTime() - startNanos);
        }
    }

    private static long currentTick() {
        try {
            return Bukkit.getCurrentTick();
        } catch (Throwable ignored) {
            return System.nanoTime() / 50_000_000L;
        }
    }

    public int queueDepth() {
        return queue.size();
    }

    public long submitted() {
        return submitted.get();
    }

    public long completed() {
        return completed.get();
    }

    public long failed() {
        return failed.get();
    }

    public long timedOut() {
        return timedOut.get();
    }

    public long inlineRuns() {
        return inlineRuns.get();
    }

    public TickBudget budget() {
        return budget;
    }

    private record PendingTask<T>(Supplier<T> work, CompletableFuture<T> future,
                                  long queuedAtNanos, long timeoutMillis) {
    }
}
