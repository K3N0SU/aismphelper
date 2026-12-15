package io.github.k3n0su.aismp.behavior;

import io.github.k3n0su.aismp.behavior.baseline.PlayerBaseline;
import io.github.k3n0su.aismp.util.DoubleRing;
import io.github.k3n0su.aismp.util.MathUtil;
import io.github.k3n0su.aismp.util.TimedRing;

import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PlayerSession {

    private static final int TIMING_CAPACITY = 256;
    private static final int ROTATION_CAPACITY = 256;
    private static final int MOVEMENT_CAPACITY = 128;

    private final UUID playerId;
    private final String name;
    private final long sessionStartMs;
    private final PlayerBaseline baseline;

    private final ConcurrentLinkedQueue<Runnable> mailbox = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean scheduled = new AtomicBoolean();
    private final Executor executor;

    private final TimedRing attackIntervals = new TimedRing(TIMING_CAPACITY);
    private final TimedRing swingIntervals = new TimedRing(TIMING_CAPACITY);
    private final DoubleRing yawDeltas = new DoubleRing(ROTATION_CAPACITY);
    private final DoubleRing pitchDeltas = new DoubleRing(ROTATION_CAPACITY);
    private final DoubleRing yawAccelerations = new DoubleRing(ROTATION_CAPACITY);
    private final DoubleRing horizontalSpeeds = new DoubleRing(MOVEMENT_CAPACITY);
    private final TimedRing sprintResetIntervals = new TimedRing(TIMING_CAPACITY);
    private final TimedRing blockPlaceIntervals = new TimedRing(TIMING_CAPACITY);
    private final TimedRing blockBreakIntervals = new TimedRing(TIMING_CAPACITY);
    private final TimedRing inventoryClickIntervals = new TimedRing(TIMING_CAPACITY);
    private final TimedRing reactionTimes = new TimedRing(TIMING_CAPACITY);
    private final DoubleRing bridgeHeadings = new DoubleRing(64);

    private long lastAttackMs;
    private long lastSwingMs;
    private long lastBlockPlaceMs;
    private long lastBlockBreakMs;
    private long lastInventoryClickMs;
    private long lastSprintToggleMs;
    private float lastYaw;
    private float lastPitch;
    private double lastYawDelta;
    private boolean hasLastTransform;

    private int oresBroken;
    private int blocksBroken;
    private int projectilesLaunched;
    private int projectilesHitPlayer;
    private int jumps;

    private long graceUntilMs;

    public PlayerSession(UUID playerId, String name, long nowMs, PlayerBaseline baseline,
                         Executor executor) {
        this.playerId = playerId;
        this.name = name;
        this.sessionStartMs = nowMs;
        this.baseline = baseline;
        this.executor = executor;
    }

    public UUID playerId() {
        return playerId;
    }

    public String name() {
        return name;
    }

    public PlayerBaseline baseline() {
        return baseline;
    }

    public long durationMs(long nowMs) {
        return Math.max(0, nowMs - sessionStartMs);
    }

    public void submit(Runnable task) {
        mailbox.add(task);
        if (scheduled.compareAndSet(false, true)) {
            executor.execute(this::drain);
        }
    }

    private void drain() {
        try {
            Runnable task;
            while ((task = mailbox.poll()) != null) {
                try {
                    task.run();
                } catch (Throwable ignored) {
                }
            }
        } finally {
            scheduled.set(false);
            if (!mailbox.isEmpty() && scheduled.compareAndSet(false, true)) {
                executor.execute(this::drain);
            }
        }
    }

    public void openGraceWindow(long nowMs, long durationMs) {
        this.graceUntilMs = Math.max(graceUntilMs, nowMs + durationMs);
        this.hasLastTransform = false;
    }

    public boolean inGraceWindow(long nowMs) {
        return nowMs < graceUntilMs;
    }

    public void onTransform(double x, double y, double z, float yaw, float pitch, long nowMs) {
        if (inGraceWindow(nowMs)) {
            return;
        }
        if (hasLastTransform) {
            double yawDelta = Math.abs(MathUtil.angleDelta(yaw, lastYaw));
            double pitchDelta = Math.abs(MathUtil.angleDelta(pitch, lastPitch));

            yawDeltas.add(yawDelta);
            pitchDeltas.add(pitchDelta);
            yawAccelerations.add(Math.abs(yawDelta - lastYawDelta));
            lastYawDelta = yawDelta;
        }
        lastYaw = yaw;
        lastPitch = pitch;
        hasLastTransform = true;
    }

    public void onSpeed(double blocksPerTick) {
        horizontalSpeeds.add(blocksPerTick);
    }

    public void onAttack(long nowMs) {
        if (lastAttackMs > 0) {
            long interval = nowMs - lastAttackMs;
            if (interval > 0 && interval < 3_000) {
                attackIntervals.add(interval, nowMs);
            }
        }
        lastAttackMs = nowMs;
    }

    public void onSwing(long nowMs) {
        if (lastSwingMs > 0) {
            long interval = nowMs - lastSwingMs;
            if (interval > 0 && interval < 3_000) {
                swingIntervals.add(interval, nowMs);
            }
        }
        lastSwingMs = nowMs;
    }

    public void onSprintToggle(long nowMs) {
        if (lastAttackMs > 0) {
            long sinceAttack = nowMs - lastAttackMs;
            if (sinceAttack >= 0 && sinceAttack < 500) {
                sprintResetIntervals.add(sinceAttack, nowMs);
            }
        }
        lastSprintToggleMs = nowMs;
    }

    public void onJump() {
        jumps++;
    }

    public void onBlockPlace(long nowMs, double headingDegrees, boolean hasHeading) {
        if (lastBlockPlaceMs > 0) {
            long interval = nowMs - lastBlockPlaceMs;
            if (interval > 0 && interval < 5_000) {
                blockPlaceIntervals.add(interval, nowMs);
            }
        }
        lastBlockPlaceMs = nowMs;
        if (hasHeading) {
            bridgeHeadings.add(headingDegrees);
        }
    }

    public void onBlockBreak(long nowMs, boolean wasOre) {
        if (lastBlockBreakMs > 0) {
            long interval = nowMs - lastBlockBreakMs;
            if (interval > 0 && interval < 5_000) {
                blockBreakIntervals.add(interval, nowMs);
            }
        }
        lastBlockBreakMs = nowMs;
        blocksBroken++;
        if (wasOre) {
            oresBroken++;
        }
    }

    public void onInventoryClick(long nowMs) {
        if (lastInventoryClickMs > 0) {
            long interval = nowMs - lastInventoryClickMs;
            if (interval > 0 && interval < 3_000) {
                inventoryClickIntervals.add(interval, nowMs);
            }
        }
        lastInventoryClickMs = nowMs;
    }

    public void onReaction(long reactionMs, long nowMs) {
        if (reactionMs > 0 && reactionMs < 2_000) {
            reactionTimes.add(reactionMs, nowMs);
        }
    }

    public void onProjectileLaunched() {
        projectilesLaunched++;
    }

    public void onProjectileHitPlayer() {
        projectilesHitPlayer++;
    }

    public double[] attackIntervals(long nowMs, long windowMs) {
        return attackIntervals.within(nowMs, windowMs);
    }

    public double[] swingIntervals(long nowMs, long windowMs) {
        return swingIntervals.within(nowMs, windowMs);
    }

    public double[] sprintResetIntervals(long nowMs, long windowMs) {
        return sprintResetIntervals.within(nowMs, windowMs);
    }

    public double[] blockPlaceIntervals(long nowMs, long windowMs) {
        return blockPlaceIntervals.within(nowMs, windowMs);
    }

    public double[] blockBreakIntervals(long nowMs, long windowMs) {
        return blockBreakIntervals.within(nowMs, windowMs);
    }

    public double[] inventoryClickIntervals(long nowMs, long windowMs) {
        return inventoryClickIntervals.within(nowMs, windowMs);
    }

    public double[] reactionTimes(long nowMs, long windowMs) {
        return reactionTimes.within(nowMs, windowMs);
    }

    public double[] yawDeltas() {
        return yawDeltas.toArrayOldestFirst();
    }

    public double[] yawAccelerations() {
        return yawAccelerations.toArrayOldestFirst();
    }

    public double[] pitchDeltas() {
        return pitchDeltas.toArrayOldestFirst();
    }

    public double[] horizontalSpeeds() {
        return horizontalSpeeds.toArrayOldestFirst();
    }

    public double[] bridgeHeadings() {
        return bridgeHeadings.toArrayOldestFirst();
    }

    public double oreFraction() {
        return blocksBroken < 50 ? -1 : oresBroken / (double) blocksBroken;
    }

    public double projectileAccuracy() {
        return projectilesLaunched < 10 ? -1 : projectilesHitPlayer / (double) projectilesLaunched;
    }

    public double jumpsPerMinute(long nowMs) {
        long minutes = Math.max(1, durationMs(nowMs) / 60_000L);
        return jumps / (double) minutes;
    }

    public int bufferedSampleCount() {
        return attackIntervals.size() + yawDeltas.size() + horizontalSpeeds.size();
    }
}
