package io.github.k3n0su.aismp.util;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class AsyncExecutor implements Executor {

    private final String name;
    private final ThreadPoolExecutor pool;
    private final Consumer<Throwable> errorSink;
    private final AtomicLong submitted = new AtomicLong();
    private final AtomicLong completed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();

    public AsyncExecutor(String name, int threads, Consumer<Throwable> errorSink) {
        this.name = name;
        this.errorSink = errorSink;
        int n = Math.max(1, threads);
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger id = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "AiSMPHelper-" + name + "-" + id.incrementAndGet());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }
        };
        this.pool = new ThreadPoolExecutor(
                n, n,
                30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
        this.pool.allowCoreThreadTimeOut(true);
    }

    @Override
    public void execute(Runnable task) {
        submitted.incrementAndGet();
        try {
            pool.execute(() -> {
                try {
                    task.run();
                } catch (Throwable t) {
                    failed.incrementAndGet();
                    reportQuietly(t);
                } finally {
                    completed.incrementAndGet();
                }
            });
        } catch (RuntimeException ex) {
            rejected.incrementAndGet();
        }
    }

    private void reportQuietly(Throwable t) {
        try {
            errorSink.accept(t);
        } catch (Throwable ignored) {
        }
    }

    public String name() {
        return name;
    }

    public int queueDepth() {
        return pool.getQueue().size();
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

    public long rejected() {
        return rejected.get();
    }

    public boolean isShutdown() {
        return pool.isShutdown();
    }

    public boolean shutdown(long graceMillis) {
        pool.shutdown();
        try {
            if (pool.awaitTermination(graceMillis, TimeUnit.MILLISECONDS)) {
                return true;
            }
            pool.shutdownNow();
            return false;
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
