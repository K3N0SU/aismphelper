package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolCatalogueRenderer;
import io.github.k3n0su.aismp.tool.ToolRegistry;
import io.github.k3n0su.aismp.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

public final class ToolsCommand implements SubCommand {

    private final ToolRegistry registry;
    private final ToolCatalogueRenderer renderer;
    private final SecurityManager security;
    private final Supplier<AiConfig> config;

    public ToolsCommand(ToolRegistry registry, ToolCatalogueRenderer renderer,
                        SecurityManager security, Supplier<AiConfig> config) {
        this.registry = registry;
        this.renderer = renderer;
        this.security = security;
        this.config = config;
    }

    @Override
    public String name() {
        return "tools";
    }

    @Override
    public String permission() {
        return "aismp.tools";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "List the tools the AI can use on your behalf.";
    }

    @Override
    public String usage() {
        return "tools [search <keyword> | describe <tool> | prompt <request...>]";
    }

    @Override
    public int fixedArity() {
        return 2;
    }

    @Override
    public boolean greedyTail() {
        return true;
    }

    @Override
    public void execute(CommandContext ctx) {
        List<Tool> available = registry.availableFor(ctx.tier(), security.policy());
        String mode = ctx.argLower(0);

        switch (mode) {
            case "search" -> {
                String keyword = ctx.joinFrom(1);
                if (keyword.isBlank()) {
                    ctx.replyError("Usage: /ai tools search <keyword>");
                    return;
                }
                ctx.replyMm("<bold>Tools matching '" + Text.escape(keyword) + "'</bold>");
                sendBlock(ctx, renderer.search(available, keyword, 20));
            }
            case "describe" -> {
                String toolName = ctx.arg(1);
                if (toolName.isBlank()) {
                    ctx.replyError("Usage: /ai tools describe <tool>");
                    return;
                }
                ctx.replyMm("<bold>" + Text.escape(toolName) + "</bold>");
                sendBlock(ctx, renderer.describe(available, List.of(toolName)));
            }
            case "prompt" -> {
                String request = ctx.joinFrom(1);
                int budget = config.get().reasoning().toolCatalogueTokens();
                ctx.replyMm("<bold>Catalogue as the AI would see it</bold> <dark_gray>(budget "
                        + budget + " tokens)</dark_gray>");
                sendBlock(ctx, renderer.render(available, request, budget));
            }
            default -> summarise(ctx, available);
        }
    }

    private void summarise(CommandContext ctx, List<Tool> available) {
        ctx.replyMm("<bold>Tools</bold> <dark_gray>available to you as "
                + ctx.tier().label() + "</dark_gray>");

        int total = registry.size();
        int withheld = total - available.size();
        ctx.replyRaw("  <dark_gray>" + available.size() + " of " + total
                + " registered"
                + (withheld > 0
                ? ", " + withheld + " withheld by your tier or operator policy"
                : "")
                + "</dark_gray>");

        var forbidden = security.policy().forbiddenTools();
        if (!forbidden.isEmpty()) {
            ctx.replyRaw("  <yellow>Disabled by operator policy: "
                    + Text.escape(String.join(", ", forbidden)) + "</yellow>");
        }

        for (RiskLevel level : RiskLevel.values()) {
            List<Tool> atLevel = available.stream()
                    .filter(tool -> tool.risk() == level)
                    .toList();
            if (atLevel.isEmpty()) {
                continue;
            }
            ctx.replyRaw("<dark_gray>-</dark_gray> <gray>" + level.label()
                    + "</gray> <dark_gray>(" + atLevel.size() + ")</dark_gray>");
            for (Tool tool : atLevel) {
                String marker = tool.risk().requiresConfirmation() ? " <yellow>[confirm]</yellow>" : "";
                ctx.replyRaw("    <aqua>" + tool.name() + "</aqua>" + marker
                        + " <dark_gray>" + Text.escape(shorten(tool.description())) + "</dark_gray>");
            }
        }

        ctx.replyRaw("  <dark_gray>Use</dark_gray> <white>/ai tools describe <tool></white> "
                + "<dark_gray>for parameters, or</dark_gray> "
                + "<white>/ai tools prompt <request></white> "
                + "<dark_gray>to see what the AI would be told.</dark_gray>");
    }

    private static String shorten(String description) {
        int stop = description.indexOf(". ");
        String first = stop > 0 ? description.substring(0, stop + 1) : description;
        return first.length() > 90 ? first.substring(0, 87) + "..." : first;
    }

    private static void sendBlock(CommandContext ctx, String block) {
        for (String line : block.split("\n")) {
            if (!line.isBlank()) {
                ctx.replyRaw("<gray>" + Text.escape(line) + "</gray>");
            }
        }
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        if (ctx.argCount() <= 1) {
            return List.of("search", "describe", "prompt");
        }
        if (ctx.argLower(0).equals("describe")) {
            return registry.availableFor(ctx.tier(), security.policy()).stream()
                    .map(Tool::name)
                    .toList();
        }
        return List.of();
    }
}
