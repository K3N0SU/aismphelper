package io.github.k3n0su.aismp.task;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.Ids;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class ScheduledTaskService implements Lifecycle {

    private static final long[] WARNING_MARKS = {600, 300, 120, 60, 30, 10, 5, 4, 3, 2, 1};

    private final JavaPlugin plugin;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    public ScheduledTaskService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "ScheduledTaskService";
    }

    @Override
    public void stop() {
        for (Pending task : pending.values()) {
            if (task.bukkitTask != null) {
                task.bukkitTask.cancel();
            }
        }
        pending.clear();
    }

    public String scheduleRestart(Duration delay, String reason) {
        String id = Ids.shortId();
        long totalSeconds = Math.max(1, delay.toSeconds());

        Pending task = new Pending(id, "restart", reason,
                System.currentTimeMillis() + totalSeconds * 1000L);
        pending.put(id, task);

        task.bukkitTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long remaining = task.secondsRemaining();

            if (remaining <= 0) {
                pending.remove(id);
                if (task.bukkitTask != null) {
                    task.bukkitTask.cancel();
                }
                performRestart(reason);
                return;
            }
            if (shouldWarnAt(remaining) && task.lastWarnedAt != remaining) {
                task.lastWarnedAt = remaining;
                announce(remaining, reason);
            }
        }, 20L, 20L);

        announce(totalSeconds, reason);
        return id;
    }

    private static boolean shouldWarnAt(long secondsRemaining) {
        for (long mark : WARNING_MARKS) {
            if (secondsRemaining == mark) {
                return true;
            }
        }
        return false;
    }

    private void announce(long secondsRemaining, String reason) {
        String when = Durations.format(Duration.ofSeconds(secondsRemaining));
        Bukkit.broadcast(Text.prefixedMm(
                "<yellow>Server restarting in <bold>" + when + "</bold>. "
                        + Text.escape(reason) + "</yellow>"));
    }

    private void performRestart(String reason) {
        Bukkit.broadcast(Text.prefixedMm("<red>Restarting now. " + Text.escape(reason) + "</red>"));
        for (World world : Bukkit.getWorlds()) {
            world.save();
        }
        Bukkit.savePlayers();
        Bukkit.shutdown();
    }

    public boolean cancel(String id) {
        Pending task = pending.remove(id == null ? "" : id.toUpperCase(java.util.Locale.ROOT));
        if (task == null) {
            return false;
        }
        if (task.bukkitTask != null) {
            task.bukkitTask.cancel();
        }
        Bukkit.broadcast(Text.prefixedMm("<green>The scheduled restart has been cancelled.</green>"));
        return true;
    }

    public int cancelAll() {
        int count = pending.size();
        for (String id : new ArrayList<>(pending.keySet())) {
            cancel(id);
        }
        return count;
    }

    public List<String> describePending() {
        List<String> out = new ArrayList<>();
        for (Pending task : pending.values()) {
            out.add(task.id + ": " + task.kind + " in "
                    + Durations.format(Duration.ofSeconds(Math.max(0, task.secondsRemaining())))
                    + " (" + task.reason + ")");
        }
        return out;
    }

    public int pendingCount() {
        return pending.size();
    }

    private static final class Pending {
        private final String id;
        private final String kind;
        private final String reason;
        private final long dueAtEpochMs;
        private volatile BukkitTask bukkitTask;
        private volatile long lastWarnedAt = -1;

        Pending(String id, String kind, String reason, long dueAtEpochMs) {
            this.id = id;
            this.kind = kind;
            this.reason = reason;
            this.dueAtEpochMs = dueAtEpochMs;
        }

        long secondsRemaining() {
            return (dueAtEpochMs - System.currentTimeMillis()) / 1000L;
        }
    }
}
