package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.audit.AuditLog;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.ConfigManager;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.util.Text;

import java.util.List;

public final class ReloadCommand implements SubCommand {

    private final ConfigManager configManager;
    private final AuditLog audit;
    private final MetricsManager metrics;
    private final SecurityManager security;

    public ReloadCommand(ConfigManager configManager, AuditLog audit, MetricsManager metrics,
                         SecurityManager security) {
        this.configManager = configManager;
        this.audit = audit;
        this.metrics = metrics;
        this.security = security;
    }

    @Override
    public String name() {
        return "reload";
    }

    @Override
    public String permission() {
        return "aismp.reload";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.ADMIN;
    }

    @Override
    public String description() {
        return "Reload config.yml. Invalid files are rejected and the current settings kept.";
    }

    @Override
    public String usage() {
        return "reload";
    }

    @Override
    public void execute(CommandContext ctx) {
        ConfigManager.ReloadResult result = configManager.reload();

        if (!result.ok()) {
            ctx.replyError("Reload rejected - your previous settings are still active.");
            if (result.path() != null) {
                ctx.replyRaw("  <red>at</red> <white>" + Text.escape(result.path()) + "</white>");
            }
            ctx.replyRaw("  <gray>" + Text.escape(String.valueOf(result.error())) + "</gray>");
            return;
        }

        audit.refreshRedactor();
        metrics.resetHistory();

        int invalidatedConfirmations = security.applyConfig(configManager.config());

        if (result.changed().isEmpty()) {
            ctx.replySuccess("Reloaded. No effective changes.");
        } else {
            ctx.replySuccess("Reloaded. Changed: " + Text.escape(String.join(", ", result.changed())) + ".");
            ctx.replyRaw("  <dark_gray>Tick-time history was reset, so MSPT percentiles need a "
                    + "moment to refill.</dark_gray>");
        }
        if (invalidatedConfirmations > 0) {
            ctx.replyRaw("  <yellow>" + invalidatedConfirmations
                    + " pending confirmation(s) were cancelled and must be requested again.</yellow>");
        }
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        return List.of();
    }
}

