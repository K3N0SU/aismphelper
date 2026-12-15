package io.github.k3n0su.aismp.execution;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class TickBudget {

    private final long budgetNanosPerTick;

    private final AtomicLong currentTick = new AtomicLong(-1);
    private final AtomicLong spentThisTickNanos = new AtomicLong();
    private final AtomicInteger tasksThisTick = new AtomicInteger();

    private final AtomicLong totalDeferred = new AtomicLong();
    private final AtomicLong totalRun = new AtomicLong();
    private final AtomicLong totalOverruns = new AtomicLong();
    private final AtomicLong worstTaskNanos = new AtomicLong();

    public TickBudget(double budgetMillisPerTick) {
        if (budgetMillisPerTick <= 0) {
            throw new IllegalArgumentException("budget must be positive, got " + budgetMillisPerTick);
        }
        this.budgetNanosPerTick = (long) (budgetMillisPerTick * 1_000_000.0);
    }

    public boolean canRunMore(long tick) {
        rollOverIfNeeded(tick);
        if (tasksThisTick.get() == 0) {
            return true;
        }
        return spentThisTickNanos.get() < budgetNanosPerTick;
    }

    public void recordSpend(long tick, long elapsedNanos) {
        rollOverIfNeeded(tick);
        long spent = spentThisTickNanos.addAndGet(elapsedNanos);
        tasksThisTick.incrementAndGet();
        totalRun.incrementAndGet();

        worstTaskNanos.accumulateAndGet(elapsedNanos, Math::max);

        if (spent > budgetNanosPerTick) {
            totalOverruns.incrementAndGet();
        }
    }

    public void recordDeferral() {
        totalDeferred.incrementAndGet();
    }

    private void rollOverIfNeeded(long tick) {
        long previous = currentTick.get();
        if (previous != tick && currentTick.compareAndSet(previous, tick)) {
            spentThisTickNanos.set(0L);
            tasksThisTick.set(0);
        }
    }

    public double budgetMillis() {
        return budgetNanosPerTick / 1_000_000.0;
    }

    public double spentThisTickMillis() {
        return spentThisTickNanos.get() / 1_000_000.0;
    }

    public long totalDeferred() {
        return totalDeferred.get();
    }

    public long totalRun() {
        return totalRun.get();
    }

    public long totalOverruns() {
        return totalOverruns.get();
    }

    public double worstTaskMillis() {
        return worstTaskNanos.get() / 1_000_000.0;
    }

    public boolean isStrained() {
        long run = totalRun.get();
        return run > 50 && totalOverruns.get() * 5 > run;
    }

    public void reset() {
        spentThisTickNanos.set(0L);
        tasksThisTick.set(0);
        totalDeferred.set(0L);
        totalRun.set(0L);
        totalOverruns.set(0L);
        worstTaskNanos.set(0L);
    }
}
