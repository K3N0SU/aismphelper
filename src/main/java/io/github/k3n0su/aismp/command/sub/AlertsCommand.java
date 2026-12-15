package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.alert.Alert;
import io.github.k3n0su.aismp.alert.AlertManager;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.evidence.AnomalyTimeline;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.Text;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

public final class AlertsCommand implements SubCommand {

    private final AlertManager alerts;

    public AlertsCommand(AlertManager alerts) {
        this.alerts = alerts;
    }

    @Override
    public String name() {
        return "alerts";
    }

    @Override
    public String permission() {
        return "aismp.alerts";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "List behavioural alerts, and confirm or dismiss them to improve future scoring.";
    }

    @Override
    public String usage() {
        return "alerts [list|open|<id> [timeline]|confirm <id> [note]|dismiss <id> <reason> [note]|reopen <id>]";
    }

    @Override
    public int fixedArity() {
        return 3;
    }

    @Override
    public boolean greedyTail() {
        return true;
    }

    @Override
    public void execute(CommandContext ctx) {
        String mode = ctx.argLower(0);

        switch (mode) {
            case "", "list", "open" -> listAlerts(ctx, mode.equals("list") ? null : Alert.Status.OPEN);
            case "all" -> listAlerts(ctx, null);
            case "confirm" -> review(ctx, true);
            case "dismiss" -> review(ctx, false);
            case "reopen" -> reopen(ctx);
            default -> {
                if (ctx.argLower(1).startsWith("t")) {
                    showTimeline(ctx, ctx.arg(0));
                } else {
                    showOne(ctx, ctx.arg(0));
                }
            }
        }
    }

    private void showTimeline(CommandContext ctx, String id) {
        var maybeAlert = alerts.find(id);
        if (maybeAlert.isEmpty()) {
            ctx.replyError("No alert with id '" + Text.escape(id) + "'.");
            return;
        }
        Alert alert = maybeAlert.get();

        ctx.replyMm("<bold>Timeline for alert " + alert.id() + "</bold> <dark_gray>- "
                + Text.escape(alert.playerName()) + "</dark_gray>");

        if (!alert.hasTimeline()) {
            ctx.replyRaw("  <dark_gray>No timeline was captured. Analysis had not run often enough "
                    + "during this session to have a shape worth showing.</dark_gray>");
            return;
        }
        for (String line : AnomalyTimeline.render(alert.timeline(), 24)) {
            ctx.replyRaw("  <gray>" + Text.escape(line) + "</gray>");
        }
        ctx.replyRaw("  <dark_gray>Each row is one analysis pass. A row marked "
                + "<white>[server lagging]</white> is weak evidence: lag regularises client timings and "
                + "makes anyone look automated.</dark_gray>");
    }

    private void listAlerts(CommandContext ctx, Alert.Status filter) {
        List<Alert> list = alerts.list(filter);
        if (list.isEmpty()) {
            ctx.replyMm("<green>No " + (filter == Alert.Status.OPEN ? "open " : "")
                    + "behavioural alerts.</green>");
            return;
        }

        ctx.replyMm("<bold>Alerts</bold> <dark_gray>(" + list.size() + ", "
                + alerts.openCount() + " open)</dark_gray>");

        for (Alert alert : list) {
            String colour = switch (alert.status()) {
                case OPEN -> alert.confidence() >= 0.8 ? "red" : "yellow";
                case CONFIRMED -> "gold";
                case DISMISSED -> "dark_gray";
            };
            ctx.replyRaw("  <" + colour + ">" + Text.escape(alert.summary()) + "</" + colour + ">"
                    + " <dark_gray>" + describeAge(alert.raisedAtEpochMs()) + "</dark_gray>");
        }
        ctx.replyRaw("  <dark_gray>Use <white>/ai alerts</white> with an id for the detail.</dark_gray>");
    }

    private void showOne(CommandContext ctx, String id) {
        var maybeAlert = alerts.find(id);
        if (maybeAlert.isEmpty()) {
            ctx.replyError("No alert with id '" + Text.escape(id)
                    + "'. Use /ai alerts to list them.");
            return;
        }
        Alert alert = maybeAlert.get();

        ctx.replyMm("<bold>Alert " + alert.id() + "</bold> <dark_gray>- "
                + Text.escape(alert.playerName()) + "</dark_gray>");
        ctx.replyRaw("  <dark_gray>Unusual for them</dark_gray> " + alert.confidencePercent()
                + "  <dark_gray>raised</dark_gray> " + describeAge(alert.raisedAtEpochMs())
                + "  <dark_gray>status</dark_gray> "
                + alert.status().name().toLowerCase(Locale.ROOT));

        ctx.replyRaw("  <dark_gray>Findings</dark_gray>");
        for (String reason : alert.reasons()) {
            ctx.replyRaw("    <gray>- " + Text.escape(reason) + "</gray>");
        }

        if (!alert.caveats().isEmpty()) {
            ctx.replyRaw("  <dark_gray>Read before acting</dark_gray>");
            for (String caveat : alert.caveats()) {
                ctx.replyRaw("    <red>- " + Text.escape(caveat) + "</red>");
            }
        }

        ctx.replyRaw("  <dark_gray>Recommended</dark_gray> <white>"
                + Text.escape(alert.recommendation()) + "</white>");

        if (!alert.contributingMetrics().isEmpty()) {
            ctx.replyRaw("  <dark_gray>Metrics involved</dark_gray> <dark_gray>"
                    + Text.escape(String.join(", ", alert.contributingMetrics().stream()
                    .map(metric -> metric.name().toLowerCase(Locale.ROOT)).toList()))
                    + "</dark_gray>");
        }

        if (alert.status() != Alert.Status.OPEN) {
            String reviewer = alert.reviewedBy() == null ? "unknown" : alert.reviewedBy();
            String note = alert.reviewNote() == null ? "no note" : alert.reviewNote();
            ctx.replyRaw("  <dark_gray>Reviewed by</dark_gray> " + Text.escape(reviewer)
                    + " <dark_gray>-</dark_gray> " + Text.escape(note));
        } else {
            if (alert.hasTimeline()) {
                ctx.replyRaw("  <dark_gray>Evidence</dark_gray> <white>/ai alerts " + alert.id()
                        + " timeline</white> <dark_gray>shows when this changed during their session"
                        + "</dark_gray>");
            }
            ctx.replyRaw("  <dark_gray>Confirm with</dark_gray> <white>/ai alerts confirm "
                    + alert.id() + "</white>");
            ctx.replyRaw("  <dark_gray>Dismiss with</dark_gray> <white>/ai alerts dismiss "
                    + alert.id() + " (" + describeReasons() + ")</white>");
        }
    }

    private void review(CommandContext ctx, boolean confirming) {
        if (!ctx.has("aismp.alerts.review")) {
            ctx.replyError("You can read alerts but not review them. "
                    + "Reviewing adjusts future scoring and needs aismp.alerts.review.");
            return;
        }

        String id = ctx.arg(1);
        if (id.isBlank()) {
            ctx.replyError("Usage: /ai alerts " + (confirming ? "confirm <id> [note]"
                    : "dismiss <id> <reason> [note]"));
            return;
        }

        if (confirming) {
            String note = ctx.joinFrom(2);
            alerts.confirm(id, ctx.senderName(), note).ifPresentOrElse(
                    alert -> {
                        ctx.replySuccess("Confirmed alert " + alert.id() + " for "
                                + Text.escape(alert.playerName()) + ".");
                        ctx.replyRaw("  <dark_gray>The metrics involved will be trusted more in "
                                + "future. This records your judgement; it does not punish anyone."
                                + "</dark_gray>");
                    },
                    () -> ctx.replyError("No alert with id '" + Text.escape(id) + "'."));
            return;
        }

        String reasonText = ctx.arg(2);
        if (reasonText.isBlank()) {
            ctx.replyError("Dismissing needs a reason: " + describeReasons());
            ctx.replyRaw("  <dark_gray>The reason matters: a dismissal for lag does not penalise the "
                    + "metrics, whereas a false positive does.</dark_gray>");
            return;
        }
        Alert.DismissReason reason = Alert.DismissReason.parse(reasonText);
        String note = ctx.joinFrom(3);

        alerts.dismiss(id, ctx.senderName(), reason, note).ifPresentOrElse(
                alert -> {
                    ctx.replySuccess("Dismissed alert " + alert.id() + " - "
                            + Text.escape(reason.description()) + ".");
                    ctx.replyRaw(reason.penalisesMetrics()
                            ? "  <dark_gray>The metrics involved will be trusted less in future."
                            + "</dark_gray>"
                            : "  <dark_gray>The metrics were not penalised, because this reason says "
                            + "nothing about them.</dark_gray>");
                },
                () -> ctx.replyError("No alert with id '" + Text.escape(id) + "'."));
    }

    private void reopen(CommandContext ctx) {
        if (!ctx.has("aismp.alerts.review")) {
            ctx.replyError("Reopening alerts needs aismp.alerts.review.");
            return;
        }
        String id = ctx.arg(1);
        alerts.reopen(id).ifPresentOrElse(
                alert -> {
                    ctx.replySuccess("Reopened alert " + alert.id() + ".");
                    ctx.replyRaw("  <dark_gray>Note that the earlier review already adjusted the "
                            + "metric weights; reopening does not undo that.</dark_gray>");
                },
                () -> ctx.replyError("No alert with id '" + Text.escape(id) + "'."));
    }

    private static String describeReasons() {
        List<String> options = new java.util.ArrayList<>();
        for (Alert.DismissReason reason : Alert.DismissReason.values()) {
            options.add(reason.name().toLowerCase(Locale.ROOT));
        }
        return String.join(", ", options);
    }

    private static String describeAge(long epochMs) {
        long ageMs = Math.max(0, System.currentTimeMillis() - epochMs);
        return Durations.format(Duration.ofMillis(ageMs)) + " ago";
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        if (ctx.argCount() <= 1) {
            List<String> options = new java.util.ArrayList<>(
                    List.of("list", "open", "all", "confirm", "dismiss", "reopen"));
            alerts.list(Alert.Status.OPEN).forEach(alert -> options.add(alert.id()));
            return options;
        }
        String mode = ctx.argLower(0);
        if (ctx.argCount() == 2 && (mode.equals("confirm") || mode.equals("dismiss")
                || mode.equals("reopen"))) {
            return alerts.list(null).stream().map(Alert::id).toList();
        }
        if (ctx.argCount() == 3 && mode.equals("dismiss")) {
            List<String> reasons = new java.util.ArrayList<>();
            for (Alert.DismissReason reason : Alert.DismissReason.values()) {
                reasons.add(reason.name().toLowerCase(Locale.ROOT));
            }
            return reasons;
        }
        return List.of();
    }
}
