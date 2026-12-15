package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.alert.Alert;
import io.github.k3n0su.aismp.alert.AlertManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;

import java.util.List;
import java.util.Locale;

public final class AlertTools {

    private AlertTools() {
    }

    public static List<Tool> all(AlertManager alerts) {
        return List.of(
                alertList(alerts),
                alertDetail(alerts));
    }

    public static Tool alertList(AlertManager alerts) {
        return SimpleTool.named("alert_list", RiskLevel.READ_ONLY)
                .describe("List behavioural alerts awaiting staff review, most recent first. Use this "
                        + "when asked whether there is anything to look at, or what has been flagged.")
                .keywords("alert", "alerts", "flagged", "review", "pending", "open", "outstanding",
                        "reports", "anything", "queue", "waiting", "unreviewed")
                .tier(PermissionTier.MOD)
                .body(context -> {
                    List<Alert> open = alerts.list(Alert.Status.OPEN);
                    if (open.isEmpty()) {
                        return ActionResult.report("No behavioural alerts are awaiting review.",
                                "Nothing has crossed the alerting threshold. This means no player's recent "
                                        + "play was unusual enough for them to be worth flagging.");
                    }

                    StringBuilder detail = new StringBuilder();
                    for (Alert alert : open) {
                        detail.append("- ").append(alert.summary()).append('\n');
                    }
                    detail.append("Each is a statistical comparison against that player's own history, "
                            + "not a detection. A moderator must review the evidence before acting. Never "
                            + "recommend a punishment on this basis.\n");
                    detail.append("To see one in full, use alert_detail with its id.");

                    return ActionResult.report(
                            open.size() + " behavioural alert(s) awaiting review.",
                            detail.toString());
                })
                .build();
    }

    public static Tool alertDetail(AlertManager alerts) {
        return SimpleTool.named("alert_detail", RiskLevel.READ_ONLY)
                .describe("Get the full findings, caveats and recommended next step for one alert, by "
                        + "its id. Use this after alert_list to explain a specific alert.")
                .keywords("alert", "detail", "explain", "why", "reasons", "evidence", "finding",
                        "specific")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("alert_detail")
                        .stringProperty("id", "The short alert id, as shown by alert_list.", true)
                        .build())
                .examples("{\"id\":\"A7K2\"}")
                .body(context -> {
                    String id = context.params().requireString("id");
                    Alert alert = alerts.find(id).orElseThrow(() -> ToolException.notPossible(
                            "No alert has the id '" + id + "'. Use alert_list to see the current ids; "
                                    + "alerts are not kept across a server restart."));

                    StringBuilder detail = new StringBuilder();
                    detail.append("Player: ").append(alert.playerName()).append('\n');
                    detail.append("Unusual for them: ").append(alert.confidencePercent()).append('\n');
                    detail.append("Status: ").append(alert.status().name().toLowerCase(Locale.ROOT))
                            .append('\n');

                    detail.append("Findings:\n");
                    for (String reason : alert.reasons()) {
                        detail.append("- ").append(reason).append('\n');
                    }

                    if (!alert.caveats().isEmpty()) {
                        detail.append("Limitations, which must be repeated to staff:\n");
                        for (String caveat : alert.caveats()) {
                            detail.append("- ").append(caveat).append('\n');
                        }
                    }
                    if (alert.provisional()) {
                        detail.append("- The baseline is still provisional, so there is not yet much of "
                                + "their own history to compare against.\n");
                    }

                    detail.append("Recommended: ").append(alert.recommendation()).append('\n');
                    detail.append("You cannot confirm or dismiss this alert. A moderator does that with "
                            + "/ai alerts confirm ").append(alert.id()).append(" or /ai alerts dismiss ")
                            .append(alert.id()).append(" with a reason.");

                    return ActionResult.report(
                            "Alert " + alert.id() + " for " + alert.playerName() + ", "
                                    + alert.confidencePercent() + " unusual for them.",
                            detail.toString());
                })
                .build();
    }
}
