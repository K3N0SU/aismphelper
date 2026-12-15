package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.PluginIntegrationManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;

import java.util.List;
import java.util.function.Supplier;

public final class IntegrationsCommand implements SubCommand {

    private final PluginIntegrationManager integrations;
    private final Supplier<AiConfig> config;

    public IntegrationsCommand(PluginIntegrationManager integrations, Supplier<AiConfig> config) {
        this.integrations = integrations;
        this.config = config;
    }

    @Override
    public String name() {
        return "integrations";
    }

    @Override
    public List<String> aliases() {
        return List.of("integration");
    }

    @Override
    public String permission() {
        return "aismp.status";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Show which other plugins are integrated, and why any are not.";
    }

    @Override
    public String usage() {
        return "integrations [rescan]";
    }

    @Override
    public int fixedArity() {
        return 1;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (!config.get().integrations().enabled()) {
            ctx.replyMm("<gray>Integrations are disabled in configuration "
                    + "(<white>integrations.enabled</white>).</gray>");
            return;
        }

        if (ctx.argLower(0).startsWith("re")) {
            if (!ctx.has("aismp.reload")) {
                ctx.replyError("Rescanning needs aismp.reload.");
                return;
            }
            integrations.attachAll();
            ctx.replySuccess("Rescanned. " + Text.escape(integrations.summary()));
        }

        List<Capability> available = integrations.availableCapabilities();
        ctx.replyMm("<bold>Integrations</bold> <dark_gray>" + Text.escape(integrations.summary())
                + "</dark_gray>");

        if (available.isEmpty()) {
            ctx.replyRaw("  <dark_gray>Nothing extra is available. Every feature of this plugin still "
                    + "works; integrations only add what other plugins know.</dark_gray>");
        } else {
            ctx.replyRaw("<dark_gray>What this adds</dark_gray>");
            for (Capability capability : available) {
                ctx.replyRaw("  <green>+</green> <gray>" + Text.escape(capability.description())
                        + "</gray> <dark_gray>via "
                        + Text.escape(integrations.providerOf(capability).orElse("unknown"))
                        + "</dark_gray>");
            }
        }

        ctx.replyRaw("<dark_gray>Per plugin</dark_gray>");
        for (String line : integrations.describeAll()) {
            boolean ok = line.endsWith(": available");
            ctx.replyRaw("  " + (ok ? "<white>" : "<dark_gray>") + Text.escape(line)
                    + (ok ? "</white>" : "</dark_gray>"));
        }
        ctx.replyRaw("  <dark_gray>\"not installed\" is normal and needs no action. An API mismatch "
                + "names the method that was expected, and usually means a version difference."
                + "</dark_gray>");
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        return ctx.argCount() <= 1 ? List.of("rescan") : List.of();
    }
}
