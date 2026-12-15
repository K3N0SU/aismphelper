package io.github.k3n0su.aismp.metrics;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.util.DoubleRing;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.RuntimeMXBean;
import java.util.Arrays;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class MetricsManager implements Lifecycle {

    private final JavaPlugin plugin;
    private final Logger logger;
    private final Supplier<AiConfig> configSupplier;

    private final MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
    private final RuntimeMXBean runtimeBean = ManagementFactory.getRuntimeMXBean();

    private final com.sun.management.OperatingSystemMXBean osBean;

    private DoubleRing tickTimeHistory;
    private volatile ServerMetrics snapshot = ServerMetrics.unavailable();
    private BukkitTask task;
    private int samplesTaken;

    public MetricsManager(JavaPlugin plugin, Supplier<AiConfig> configSupplier) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.configSupplier = configSupplier;
        this.osBean = resolveOsBean(logger);
    }

    private static com.sun.management.OperatingSystemMXBean resolveOsBean(Logger logger) {
        java.lang.management.OperatingSystemMXBean base = ManagementFactory.getOperatingSystemMXBean();
        if (base instanceof com.sun.management.OperatingSystemMXBean extended) {
            return extended;
        }
        logger.warning("This JVM does not expose com.sun.management.OperatingSystemMXBean; "
                + "CPU and system memory metrics will report as unavailable.");
        return null;
    }

    @Override
    public String name() {
        return "MetricsManager";
    }

    @Override
    public void start() {
        AiConfig.Metrics cfg = configSupplier.get().metrics();
        this.tickTimeHistory = new DoubleRing(cfg.historySamples());

        long periodTicks = Math.max(1L, cfg.sampleInterval().toMillis() / 50L);
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::sample, periodTicks, periodTicks);

        sample();
    }

    @Override
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    public ServerMetrics current() {
        return snapshot;
    }

    private void sample() {
        try {
            snapshot = collect();
            samplesTaken++;
        } catch (Throwable t) {
            logger.log(Level.WARNING, "Metrics sampling failed; keeping the previous snapshot", t);
        }
    }

    private ServerMetrics collect() {
        AiConfig.Metrics cfg = configSupplier.get().metrics();

        double[] tps = Bukkit.getTPS();
        double tps1 = tps.length > 0 ? tps[0] : 20.0;
        double tps5 = tps.length > 1 ? tps[1] : tps1;
        double tps15 = tps.length > 2 ? tps[2] : tps5;

        float tickRate = 20.0f;
        boolean frozen = false;
        boolean sprinting = false;
        try {
            var tickManager = Bukkit.getServerTickManager();
            tickRate = tickManager.getTickRate();
            frozen = tickManager.isFrozen();
            sprinting = tickManager.isSprinting();
        } catch (Throwable ignored) {
        }

        recordTickTimes();
        double[] history = tickTimeHistory.toArrayOldestFirst();
        double msptMean = Bukkit.getAverageTickTime();
        double msptP95 = percentile(history, 0.95);
        double msptMax = history.length == 0 ? 0.0 : Arrays.stream(history).max().orElse(0.0);

        long heapUsed = memoryBean.getHeapMemoryUsage().getUsed();
        long heapMax = memoryBean.getHeapMemoryUsage().getMax();
        long heapCommitted = memoryBean.getHeapMemoryUsage().getCommitted();
        long offHeap = memoryBean.getNonHeapMemoryUsage().getUsed();

        double systemCpu = Double.NaN;
        double processCpu = Double.NaN;
        long ramTotal = -1L;
        long ramFree = -1L;
        if (osBean != null) {
            systemCpu = normaliseLoad(osBean.getCpuLoad());
            processCpu = normaliseLoad(osBean.getProcessCpuLoad());
            ramTotal = osBean.getTotalMemorySize();
            ramFree = osBean.getFreeMemorySize();
        }

        int chunks = 0;
        int entities = 0;
        if (cfg.trackChunkCounts()) {
            for (World world : Bukkit.getWorlds()) {
                chunks += world.getChunkCount();
                entities += world.getEntityCount();
            }
        }

        return new ServerMetrics(
                tps1, tps5, tps15, tickRate, frozen, sprinting,
                msptMean, msptP95, msptMax,
                heapUsed, heapMax, heapCommitted, offHeap,
                systemCpu, processCpu, Runtime.getRuntime().availableProcessors(),
                ramTotal, ramFree,
                Bukkit.getOnlinePlayers().size(), Bukkit.getMaxPlayers(),
                chunks, entities,
                runtimeBean.getUptime(), history.length);
    }

    private void recordTickTimes() {
        try {
            long[] times = Bukkit.getTickTimes();
            if (times.length > 0) {
                long newest = times[times.length - 1];
                if (newest > 0) {
                    tickTimeHistory.add(newest / 1_000_000.0);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static double normaliseLoad(double raw) {
        return raw < 0.0 ? Double.NaN : raw;
    }

    static double percentile(double[] values, double q) {
        if (values.length == 0) {
            return 0.0;
        }
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int index = (int) Math.ceil(q * sorted.length) - 1;
        if (index < 0) {
            index = 0;
        }
        if (index >= sorted.length) {
            index = sorted.length - 1;
        }
        return sorted[index];
    }

    public int samplesTaken() {
        return samplesTaken;
    }

    public boolean cpuMetricsAvailable() {
        return osBean != null;
    }

    public void resetHistory() {
        this.tickTimeHistory = new DoubleRing(configSupplier.get().metrics().historySamples());
    }
}
