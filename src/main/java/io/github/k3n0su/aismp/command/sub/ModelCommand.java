package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.ai.BackendHealth;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.ai.StructuredOutputDialect;
import io.github.k3n0su.aismp.alert.AlertManager;
import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.score.FeedbackWeights;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

public final class ModelCommand implements SubCommand {

    private final JavaPlugin plugin;
    private final LocalModelConnector connector;
    private final AlertManager alerts;
    private final Supplier<AiConfig> config;

    public ModelCommand(JavaPlugin plugin, LocalModelConnector connector, AlertManager alerts,
                        Supplier<AiConfig> config) {
        this.plugin = plugin;
        this.connector = connector;
        this.alerts = alerts;
        this.config = config;
    }

    @Override
    public String name() {
        return "model";
    }

    @Override
    public String permission() {
        return "aismp.model";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Show the local model in use and the scoring weights learned from moderator feedback.";
    }

    @Override
    public String usage() {
        return "model [weights]";
    }

    @Override
    public int fixedArity() {
        return 1;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (ctx.argLower(0).startsWith("w")) {
            showWeights(ctx, true);
            return;
        }

        AiConfig.Backend backend = config.get().backend();
        ctx.replyMm("<bold>Local model</bold>");
        ctx.replyRaw("  <dark_gray>Backend</dark_gray> <white>"
                + backend.type().name().toLowerCase(Locale.ROOT) + "</white>"
                + " <dark_gray>at</dark_gray> <gray>" + Text.escape(backend.baseUrl()) + "</gray>");
        ctx.replyRaw("  <dark_gray>Model</dark_gray> <white>" + Text.escape(backend.model())
                + "</white>  <dark_gray>context</dark_gray> " + backend.contextTokens()
                + "  <dark_gray>temperature</dark_gray> " + backend.temperature());
        ctx.replyRaw("  <dark_gray>Embeddings</dark_gray> "
                + (backend.embeddingsEnabled()
                ? "<green>" + Text.escape(backend.embeddingModel()) + "</green>"
                : "<gray>off, so memory recall is keyword-only</gray>"));

        StructuredOutputDialect dialect = connector.dialect();
        ctx.replyRaw("  <dark_gray>Structured output</dark_gray> "
                + (dialect == null
                ? "<gray>not probed yet</gray>"
                : describeDialect(dialect)));

        ctx.replyRaw("  <dark_gray>Checking the backend...</dark_gray>");
        connector.health().whenComplete((health, error) -> reply(ctx, () -> {
            if (error != null || health == null) {
                ctx.replyRaw("  <red>Health check failed: "
                        + Text.escape(error == null ? "no response" : String.valueOf(error))
                        + "</red>");
                return;
            }
            reportHealth(ctx, health, backend.model());
        }));

        showWeights(ctx, false);
    }

    private static void reportHealth(CommandContext ctx, BackendHealth health, String configured) {
        if (!health.reachable()) {
            ctx.replyRaw("  <red>Backend unreachable: " + Text.escape(health.detail()) + "</red>");
            ctx.replyRaw("  <dark_gray>Every AI request will refuse cleanly until this is fixed. "
                    + "Nothing else is affected.</dark_gray>");
            return;
        }

        ctx.replyRaw("  <dark_gray>Backend</dark_gray> <green>reachable</green> <dark_gray>in "
                + health.latency().toMillis() + "ms, " + health.availableModels().size()
                + " model(s) loaded</dark_gray>");

        if (!health.modelPresent()) {
            ctx.replyRaw("  <red>The backend is up but does not list '" + Text.escape(configured)
                    + "'.</red>");
            ctx.replyRaw("  <dark_gray>Available: "
                    + Text.escape(String.join(", ", health.availableModels()))
                    + ". Pull it, or correct ai.model in config.yml.</dark_gray>");
        }
    }

    private void showWeights(CommandContext ctx, boolean detailed) {
        FeedbackWeights feedback = alerts.feedback();
        Map<MetricId, Double> adjusted = feedback.adjusted();

        ctx.replyMm("<bold>Learned scoring weights</bold> <dark_gray>("
                + adjusted.size() + " of " + MetricId.values().length
                + " metrics moved from neutral)</dark_gray>");

        if (!feedback.hasFeedback()) {
            ctx.replyRaw("  <dark_gray>No moderator feedback recorded yet, so every metric counts "
                    + "equally. Confirming or dismissing alerts with <white>/ai alerts</white> is what "
                    + "changes this.</dark_gray>");
            return;
        }

        ctx.replyRaw("  <dark_gray>Bounded to " + FeedbackWeights.minimumWeight() + " - "
                + FeedbackWeights.maximumWeight()
                + ", so no amount of feedback can silence a metric or let one act alone.</dark_gray>");

        if (adjusted.isEmpty()) {
            ctx.replyRaw("  <dark_gray>Feedback has been recorded but the weights have cancelled "
                    + "out and sit at neutral.</dark_gray>");
        }
        for (Map.Entry<MetricId, Double> entry : adjusted.entrySet()) {
            String colour = entry.getValue() > 1.0 ? "<green>" : "<gold>";
            ctx.replyRaw("  " + colour + Text.escape(feedback.describe(entry.getKey()))
                    + "</" + colour.substring(1));
        }

        if (detailed) {
            ctx.replyRaw("<dark_gray>Metrics with no feedback</dark_gray>");
            int neutral = 0;
            StringBuilder names = new StringBuilder();
            for (MetricId metric : MetricId.values()) {
                if (!adjusted.containsKey(metric)) {
                    if (neutral++ > 0) {
                        names.append(", ");
                    }
                    names.append(metric.name().toLowerCase(Locale.ROOT));
                }
            }
            ctx.replyRaw("  <dark_gray>" + neutral + ": " + Text.escape(names.toString())
                    + "</dark_gray>");
        } else {
            ctx.replyRaw("  <dark_gray>Use <white>/ai model weights</white> for every metric."
                    + "</dark_gray>");
        }

        ctx.replyRaw("  <dark_gray>Alerts</dark_gray> " + Text.escape(alerts.summary()));
    }

    private static String describeDialect(StructuredOutputDialect dialect) {
        if (dialect == StructuredOutputDialect.NONE) {
            return "<gold>none honoured</gold> <dark_gray>- responses are parsed and repaired "
                    + "rather than schema-constrained, so expect occasional refusals</dark_gray>";
        }
        return "<green>" + dialect.name().toLowerCase(Locale.ROOT).replace('_', ' ') + "</green>"
                + " <dark_gray>(discovered by probing, not assumed)</dark_gray>";
    }

    private void reply(CommandContext ctx, Runnable work) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, work);
        } catch (IllegalStateException | IllegalArgumentException ignored) {
        }
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        return ctx.argCount() <= 1 ? List.of("weights") : List.of();
    }
}
