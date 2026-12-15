package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.behavior.score.AnomalyScorer;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;

import java.util.List;
import java.util.function.Supplier;

public final class BehaviorTools {

    private BehaviorTools() {
    }

    public static List<Tool> all(BehaviorManager behavior, Supplier<AiConfig> config) {
        return List.of(
                behaviorInspect(behavior, config),
                behaviorList(behavior, config));
    }

    public static Tool behaviorInspect(BehaviorManager behavior, Supplier<AiConfig> config) {
        return SimpleTool.named("behavior_inspect", RiskLevel.READ_ONLY)
                .describe("Get the behavioural analysis for one player: how their recent play compares "
                        + "with their own history, with the reasons and the caveats. Use this when asked "
                        + "whether someone is behaving unusually or might be cheating.")
                .keywords("behaviour", "behavior", "suspicious", "cheating", "hacks", "hacking",
                        "analysis", "anomaly", "unusual", "profile", "inspect", "investigate",
                        "legit", "aimbot", "autoclicker", "macro")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("behavior_inspect")
                        .stringProperty("player", "The exact name of the online player.", true)
                        .build())
                .examples("{\"player\":\"Steve\"}")
                .body(context -> {
                    if (!config.get().behavior().enabled()) {
                        return ActionResult.failed("Behavioural analysis is disabled in the "
                                + "configuration, so there is nothing to report.");
                    }
                    var player = context.resolvePlayer(context.params().requireString("player"));

                    var maybeProfile = behavior.profile(player.getUniqueId());
                    if (maybeProfile.isEmpty()) {
                        throw ToolException.notPossible("No behavioural profile exists for "
                                + player.getName() + " yet. Analysis needs a few minutes of activity "
                                + "before there is anything to compare.");
                    }

                    AnomalyProfile profile = maybeProfile.get();
                    return ActionResult.report(
                            "Behavioural profile for " + player.getName() + ": "
                                    + profile.confidencePercent() + " confidence that their behaviour is "
                                    + "unusual for them.",
                            profile.toPromptDigest(1800));
                })
                .build();
    }

    public static Tool behaviorList(BehaviorManager behavior, Supplier<AiConfig> config) {
        return SimpleTool.named("behavior_list", RiskLevel.READ_ONLY)
                .describe("List every tracked player with their behavioural confidence, most unusual "
                        + "first. Use this when asked whether anyone on the server is behaving oddly.")
                .keywords("behaviour", "behavior", "anyone", "everyone", "suspicious", "list",
                        "alerts", "cheaters", "hackers", "scan", "check")
                .tier(PermissionTier.MOD)
                .body(context -> {
                    if (!config.get().behavior().enabled()) {
                        return ActionResult.failed("Behavioural analysis is disabled in the "
                                + "configuration.");
                    }
                    List<AnomalyProfile> profiles = behavior.allProfiles();
                    if (profiles.isEmpty()) {
                        return ActionResult.report("No behavioural profiles have been computed yet.",
                                "Players need a few minutes of activity before anything can be measured.");
                    }

                    double threshold = config.get().alerts().minConfidence();
                    StringBuilder detail = new StringBuilder();
                    int flagged = 0;

                    for (AnomalyProfile profile : profiles) {
                        detail.append("- ").append(AnomalyScorer.summarise(profile));
                        if (profile.provisional()) {
                            detail.append(" [provisional baseline]");
                        }
                        detail.append('\n');
                        if (profile.confidence() >= threshold) {
                            flagged++;
                        }
                    }

                    detail.append(flagged).append(" of ").append(profiles.size())
                            .append(" are above the alerting threshold.\n");
                    detail.append("These are statistical comparisons against each player's own history, "
                            + "not detections. Never recommend punishment on this basis.");

                    return ActionResult.report(
                            flagged + " of " + profiles.size()
                                    + " tracked player(s) are behaving unusually for them.",
                            detail.toString());
                })
                .build();
    }
}
