package io.github.k3n0su.aismp.alert;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.behavior.score.FeedbackWeights;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.util.Clock;
import io.github.k3n0su.aismp.util.Ids;
import io.github.k3n0su.aismp.util.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public final class AlertManager implements Lifecycle {

    private final JavaPlugin plugin;
    private final Supplier<AiConfig> config;
    private final FeedbackWeights feedback;
    private final Clock clock;
    private final java.util.function.Function<UUID,
            List<io.github.k3n0su.aismp.evidence.AnomalyTimeline.Point>> timelineSource;

    private final Map<String, Alert> alerts = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAlertedAt = new ConcurrentHashMap<>();

    private long totalRaised;
    private long totalSuppressed;

    public AlertManager(JavaPlugin plugin, Supplier<AiConfig> config, FeedbackWeights feedback,
                        Clock clock,
                        java.util.function.Function<UUID, List<io.github.k3n0su.aismp.evidence.AnomalyTimeline.Point>>
                                timelineSource) {
        this.plugin = plugin;
        this.config = config;
        this.feedback = feedback;
        this.clock = clock;
        this.timelineSource = timelineSource == null ? id -> List.of() : timelineSource;
    }

    @Override
    public String name() {
        return "AlertManager";
    }

    @Override
    public void stop() {
        alerts.clear();
        lastAlertedAt.clear();
    }

    public Optional<Alert> consider(UUID playerId, AnomalyProfile profile) {
        AiConfig.Alerts cfg = config.get().alerts();
        sweepExpired(cfg.retainFor());

        if (!cfg.enabled() || !profile.isNoteworthy(cfg.minConfidence())) {
            return Optional.empty();
        }

        long now = clock.monotonicMillis();
        Long previous = lastAlertedAt.get(playerId);
        if (previous != null && now - previous < cfg.cooldown().toMillis()) {
            totalSuppressed++;
            return Optional.empty();
        }

        Alert alert = Alert.from(Ids.shortId(), playerId, profile,
                timelineSource.apply(playerId), clock.epochMillis());
        alerts.put(alert.id(), alert);
        lastAlertedAt.put(playerId, now);
        totalRaised++;

        pruneIfOverCap(cfg.maxOpen());

        if (cfg.notifyStaff()) {
            notifyStaff(alert);
        }
        return Optional.of(alert);
    }

    private void sweepExpired(java.time.Duration retainFor) {
        if (retainFor == null || retainFor.isZero() || retainFor.isNegative()) {
            return;
        }
        long cutoff = clock.epochMillis() - retainFor.toMillis();
        alerts.values().removeIf(alert -> !alert.isOpen() && alert.reviewedAtEpochMs() > 0
                && alert.reviewedAtEpochMs() < cutoff);
    }

    private void pruneIfOverCap(int maxOpen) {
        List<Alert> open = alerts.values().stream()
                .filter(Alert::isOpen)
                .sorted(Comparator.comparingDouble(Alert::confidence))
                .toList();

        int excess = open.size() - maxOpen;
        for (int i = 0; i < excess; i++) {
            alerts.remove(open.get(i).id());
        }
    }

    private void notifyStaff(Alert alert) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                Component message = render(alert);
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (player.hasPermission("aismp.alerts.receive")) {
                        player.sendMessage(message);
                    }
                }
                Bukkit.getConsoleSender().sendMessage(message);
            });
        } catch (IllegalStateException | IllegalArgumentException ignored) {
        }
    }

    private Component render(Alert alert) {
        StringBuilder out = new StringBuilder();
        out.append("\n<dark_gray>--------------------------------</dark_gray>\n");
        out.append("<yellow><bold>Behaviour alert</bold></yellow> <dark_gray>[")
                .append(alert.id()).append("]</dark_gray>\n");
        out.append("  <dark_gray>Player</dark_gray> <white>")
                .append(Text.escape(alert.playerName())).append("</white>")
                .append("  <dark_gray>unusual for them</dark_gray> ")
                .append(alert.confidence() >= 0.8 ? "<red>" : "<gold>")
                .append(alert.confidencePercent())
                .append(alert.confidence() >= 0.8 ? "</red>" : "</gold>").append('\n');

        out.append("  <dark_gray>Why</dark_gray>\n");
        for (String reason : alert.reasons()) {
            out.append("    <gray>- ").append(Text.escape(reason)).append("</gray>\n");
        }

        if (!alert.caveats().isEmpty()) {
            out.append("  <dark_gray>But</dark_gray>\n");
            for (String caveat : alert.caveats()) {
                out.append("    <red>- ").append(Text.escape(caveat)).append("</red>\n");
            }
        }

        out.append("  <dark_gray>Do</dark_gray> <white>")
                .append(Text.escape(alert.recommendation())).append("</white>\n");
        out.append("  <dark_gray>Then</dark_gray> <white>/ai alerts confirm ").append(alert.id())
                .append("</white> <dark_gray>or</dark_gray> <white>/ai alerts dismiss ")
                .append(alert.id()).append(" <reason></white>\n");
        out.append("<dark_gray>--------------------------------</dark_gray>");

        return Text.mm(out.toString());
    }

    public Optional<Alert> find(String id) {
        return id == null
                ? Optional.empty()
                : Optional.ofNullable(alerts.get(id.toUpperCase(java.util.Locale.ROOT)));
    }

    public List<Alert> list(Alert.Status status) {
        List<Alert> out = new ArrayList<>();
        for (Alert alert : alerts.values()) {
            if (status == null || alert.status() == status) {
                out.add(alert);
            }
        }
        out.sort(Comparator.comparingLong(Alert::raisedAtEpochMs).reversed());
        return out;
    }

    public Optional<Alert> confirm(String id, String reviewer, String note) {
        return find(id).map(alert -> {
            Alert reviewed = alert.confirmed(reviewer, note, clock.epochMillis());
            alerts.put(reviewed.id(), reviewed);
            feedback.recordConfirmed(alert.contributingMetrics());
            return reviewed;
        });
    }

    public Optional<Alert> dismiss(String id, String reviewer, Alert.DismissReason reason,
                                   String note) {
        return find(id).map(alert -> {
            Alert reviewed = alert.dismissed(reviewer, reason, note, clock.epochMillis());
            alerts.put(reviewed.id(), reviewed);
            if (reason.penalisesMetrics()) {
                feedback.recordDismissed(alert.contributingMetrics());
            }
            return reviewed;
        });
    }

    public Optional<Alert> reopen(String id) {
        return find(id).map(alert -> {
            Alert reopened = alert.reopened();
            alerts.put(reopened.id(), reopened);
            return reopened;
        });
    }

    public int openCount() {
        return (int) alerts.values().stream().filter(Alert::isOpen).count();
    }

    public long totalRaised() {
        return totalRaised;
    }

    public long totalSuppressed() {
        return totalSuppressed;
    }

    public FeedbackWeights feedback() {
        return feedback;
    }

    public String summary() {
        return openCount() + " open, " + totalRaised + " raised, "
                + totalSuppressed + " suppressed by cooldown, "
                + feedback.adjusted().size() + " metric weight(s) learned";
    }

    public Map<MetricId, Double> learnedWeights() {
        return feedback.adjusted();
    }
}
