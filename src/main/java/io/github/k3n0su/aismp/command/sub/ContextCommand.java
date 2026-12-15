package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.ai.impl.TokenEstimator;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.context.ContextManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;

import java.util.List;
import java.util.function.Supplier;

public final class ContextCommand implements SubCommand {

    private final ContextManager context;
    private final Supplier<AiConfig> config;

    public ContextCommand(ContextManager context, Supplier<AiConfig> config) {
        this.context = context;
        this.config = config;
    }

    @Override
    public String name() {
        return "context";
    }

    @Override
    public String permission() {
        return "aismp.context";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Show the server-state block the AI is given, and its token cost.";
    }

    @Override
    public String usage() {
        return "context [refresh]";
    }

    @Override
    public int fixedArity() {
        return 1;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (ctx.argLower(0).equals("refresh")) {
            context.invalidate();
        }

        String block = context.current();
        AiConfig cfg = config.get();

        int contextTokens = TokenEstimator.estimate(block);
        int contextBudget = cfg.context().maxTokens();
        int catalogueBudget = cfg.reasoning().toolCatalogueTokens();
        int outputBudget = cfg.backend().maxOutputTokens();
        int windowSize = cfg.backend().contextTokens();
        int total = contextTokens + catalogueBudget + outputBudget;

        ctx.replyMm("<bold>Server context</bold> <dark_gray>as the AI receives it</dark_gray>");
        ctx.replyRaw("  <dark_gray>Estimated</dark_gray> " + contextTokens
                + " <dark_gray>tokens of a</dark_gray> " + contextBudget
                + " <dark_gray>budget</dark_gray>"
                + (contextTokens > contextBudget * 0.9
                ? "  <yellow>(near the limit - sections may be dropped)</yellow>"
                : ""));
        ctx.replyRaw("  <dark_gray>Whole prompt</dark_gray> ~" + total
                + " <dark_gray>of the model's</dark_gray> " + windowSize
                + " <dark_gray>token window (context " + contextTokens
                + " + tools " + catalogueBudget + " + reply " + outputBudget + ")</dark_gray>");
        ctx.replyRaw("  <dark_gray>Token counts are estimates: no exact tokeniser is available "
                + "without a per-model dependency, so they are biased to over-count.</dark_gray>");
        ctx.replyRaw("");

        for (String line : block.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String colour = line.startsWith("===") || line.endsWith(":")
                    ? "<gray>"
                    : line.contains("WARNING") || line.contains("NOTE")
                    ? "<yellow>"
                    : "<dark_gray>";
            ctx.replyRaw(colour + Text.escape(line) + "</" + colour.substring(1));
        }
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        return ctx.argCount() <= 1 ? List.of("refresh") : List.of();
    }
}
