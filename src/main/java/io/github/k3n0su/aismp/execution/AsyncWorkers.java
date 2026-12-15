package io.github.k3n0su.aismp.execution;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.util.AsyncExecutor;

import java.util.logging.Level;
import java.util.logging.Logger;

public final class AsyncWorkers implements Lifecycle {

    private final AsyncExecutor inference;
    private final AsyncExecutor analysis;
    private final AsyncExecutor io;
    private final int reportedCores;

    public AsyncWorkers(Logger logger, int analysisThreads, int maxConcurrentInference) {
        java.util.function.Consumer<Throwable> sink =
                t -> logger.log(Level.WARNING, "Async task failed", t);

        int cores = Runtime.getRuntime().availableProcessors();

        int inferenceThreads = Math.max(2, maxConcurrentInference + 1);

        int analysisCap = Math.max(1, cores - 1);
        int effectiveAnalysis = Math.max(1, Math.min(analysisThreads, analysisCap));

        if (effectiveAnalysis < analysisThreads) {
            logger.info("Reduced the analysis pool from " + analysisThreads + " to " + effectiveAnalysis
                    + " thread(s): this host reports " + cores + " core(s), and CPU-bound analysis threads "
                    + "beyond that would take time from the game without doing more work.");
        }

        this.inference = new AsyncExecutor("Inference", inferenceThreads, sink);
        this.analysis = new AsyncExecutor("Analysis", effectiveAnalysis, sink);
        this.io = new AsyncExecutor("IO", 2, sink);
        this.reportedCores = cores;
    }

    public int reportedCores() {
        return reportedCores;
    }

    @Override
    public String name() {
        return "AsyncWorkers";
    }

    @Override
    public void stop() {
        inference.shutdown(1_500L);
        analysis.shutdown(1_500L);
        io.shutdown(3_000L);
    }

    public AsyncExecutor inference() {
        return inference;
    }

    public AsyncExecutor analysis() {
        return analysis;
    }

    public AsyncExecutor io() {
        return io;
    }

    public String summary() {
        return "inference " + describe(inference)
                + ", analysis " + describe(analysis)
                + ", io " + describe(io);
    }

    private static String describe(AsyncExecutor executor) {
        StringBuilder sb = new StringBuilder();
        sb.append(executor.queueDepth()).append(" queued");
        if (executor.failed() > 0) {
            sb.append(", ").append(executor.failed()).append(" failed");
        }
        if (executor.rejected() > 0) {
            sb.append(", ").append(executor.rejected()).append(" rejected");
        }
        return sb.toString();
    }

    public boolean isBacklogged() {
        return inference.queueDepth() > 8 || analysis.queueDepth() > 200 || io.queueDepth() > 100;
    }
}
