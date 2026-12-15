package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.audit.AuditLog;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.execution.AsyncWorkers;
import io.github.k3n0su.aismp.execution.MainThreadDispatcher;
import io.github.k3n0su.aismp.execution.TickBudget;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.metrics.ServerInventory;
import io.github.k3n0su.aismp.metrics.ServerMetrics;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.util.Bytes;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.Text;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

public final class StatusCommand implements SubCommand {

    private final Supplier<AiConfig> config;
    private final MetricsManager metrics;
    private final AuditLog audit;
    private final SecurityManager security;
    private final AsyncWorkers workers;
    private final MainThreadDispatcher dispatcher;
    private final io.github.k3n0su.aismp.behavior.BehaviorManager behavior;
    private final io.github.k3n0su.aismp.alert.AlertManager alerts;
    private final io.github.k3n0su.aismp.integration.PluginIntegrationManager integrations;

    public StatusCommand(Supplier<AiConfig> config, MetricsManager metrics, AuditLog audit,
                         SecurityManager security, AsyncWorkers workers,
                         MainThreadDispatcher dispatcher,
                         io.github.k3n0su.aismp.behavior.BehaviorManager behavior,
                         io.github.k3n0su.aismp.alert.AlertManager alerts,
                         io.github.k3n0su.aismp.integration.PluginIntegrationManager integrations) {
        this.behavior = behavior;
        this.alerts = alerts;
        this.integrations = integrations;
        this.config = config;
        this.metrics = metrics;
        this.audit = audit;
        this.security = security;
        this.workers = workers;
        this.dispatcher = dispatcher;
    }

    @Override
    public String name() {
        return "status";
    }

    @Override
    public List<String> aliases() {
        return List.of("info");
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
        return "Server metrics, AI backend state and subsystem health.";
    }

    @Override
    public String usage() {
        return "status";
    }

    @Override
    public void execute(CommandContext ctx) {
        AiConfig cfg = config.get();
        ServerMetrics m = metrics.current();
        ServerInventory inv = ServerInventory.collect(System.currentTimeMillis());

        ctx.replyMm("<bold>Status</bold>");

        ctx.replyRaw("<dark_gray>▏</dark_gray> <gray>Performance</gray>");
        ctx.replyRaw("  <dark_gray>TPS</dark_gray> " + colourTps(m)
                + " <dark_gray>(5m " + fmt(m.tps5m()) + ", 15m " + fmt(m.tps15m()) + ")</dark_gray>"
                + "  <dark_gray>health</dark_gray> " + colourHealth(m.tpsHealth()));

        if (m.tickRate() != 20.0f) {
            ctx.replyRaw("  <yellow>Target tick rate is " + fmt(m.tickRate())
                    + ", not 20 — low TPS is expected here.</yellow>");
        }
        if (m.frozen()) {
            ctx.replyRaw("  <yellow>Tick loop is frozen (/tick freeze).</yellow>");
        }
        if (m.sprinting()) {
            ctx.replyRaw("  <yellow>Server is sprinting (/tick sprint).</yellow>");
        }

        ctx.replyRaw("  <dark_gray>MSPT</dark_gray> mean " + fmt(m.msptMean())
                + "ms, p95 " + fmt(m.msptP95()) + "ms, max " + fmt(m.msptMax()) + "ms"
                + "  <dark_gray>(" + m.sampleCount() + " samples)</dark_gray>");

        ctx.replyRaw("  <dark_gray>Heap</dark_gray> " + Bytes.format(m.heapUsedBytes())
                + " / " + Bytes.format(m.heapMaxBytes())
                + " <dark_gray>(" + Bytes.percentOf(m.heapUsedBytes(), m.heapMaxBytes()) + ")</dark_gray>"
                + "  <dark_gray>off-heap</dark_gray> " + Bytes.format(m.offHeapUsedBytes()));

        String cpuLine = "  <dark_gray>CPU</dark_gray> process " + Bytes.percent(m.processCpuLoad())
                + ", system " + Bytes.percent(m.systemCpuLoad())
                + " <dark_gray>over " + m.availableProcessors() + " core(s)</dark_gray>";
        if (!metrics.cpuMetricsAvailable()) {
            cpuLine += " <dark_gray>(unsupported on this JVM)</dark_gray>";
        } else if (Double.isNaN(m.processCpuLoad())) {
            cpuLine += " <dark_gray>(warming up)</dark_gray>";
        }
        ctx.replyRaw(cpuLine);

        if (m.systemMemoryTotalBytes() > 0) {
            long used = m.systemMemoryTotalBytes() - m.systemMemoryFreeBytes();
            ctx.replyRaw("  <dark_gray>System RAM</dark_gray> " + Bytes.format(used)
                    + " / " + Bytes.format(m.systemMemoryTotalBytes()) + " used");
        }
        if (m.isHeapPressured()) {
            ctx.replyRaw("  <red>Heap above 90% — GC pauses are a likely lag cause.</red>");
        }

        ctx.replyRaw("<dark_gray>▏</dark_gray> <gray>World</gray>");
        ctx.replyRaw("  <dark_gray>Players</dark_gray> " + m.onlinePlayers() + "/" + m.maxPlayers()
                + "  <dark_gray>chunks</dark_gray> " + m.loadedChunks()
                + "  <dark_gray>entities</dark_gray> " + m.loadedEntities()
                + "  <dark_gray>worlds</dark_gray> " + inv.worlds().size());

        for (ServerInventory.WorldInfo w : inv.worlds()) {
            ctx.replyRaw("    <white>" + Text.escape(w.name()) + "</white> <dark_gray>"
                    + w.environment().toLowerCase(Locale.ROOT)
                    + " · " + w.chunks() + " chunks · " + w.entities() + " entities · "
                    + w.tileEntities() + " block-entities · " + w.players() + " players"
                    + (w.nonDefaultRules().isEmpty()
                    ? ""
                    : " · " + w.nonDefaultRules().size() + " non-default gamerule(s)")
                    + "</dark_gray>");
        }

        ctx.replyRaw("<dark_gray>▏</dark_gray> <gray>Platform</gray>");
        ctx.replyRaw("  <dark_gray>Minecraft</dark_gray> " + Text.escape(inv.minecraftVersion())
                + "  <dark_gray>server</dark_gray> " + Text.escape(inv.serverBrand())
                + "  <dark_gray>Java</dark_gray> " + Text.escape(inv.javaVersion())
                + "  <dark_gray>OS</dark_gray> " + Text.escape(inv.osName())
                + " " + Text.escape(inv.osArch()));
        ctx.replyRaw("  <dark_gray>Uptime</dark_gray> " + Durations.format(Duration.ofMillis(m.uptimeMillis()))
                + "  <dark_gray>view/sim distance</dark_gray> " + inv.viewDistance() + "/" + inv.simulationDistance()
                + "  <dark_gray>online-mode</dark_gray> " + inv.onlineMode()
                + "  <dark_gray>whitelist</dark_gray> " + inv.whitelistEnabled());
        ctx.replyRaw("  <dark_gray>Plugins</dark_gray> " + inv.enabledPluginCount()
                + " enabled of " + inv.plugins().size()
                + "  <dark_gray>datapacks</dark_gray> " + inv.datapacks().size()
                + "  <dark_gray>scoreboard</dark_gray> " + inv.scoreboardObjectives()
                + " objectives, " + inv.scoreboardTeams() + " teams"
                + "  <dark_gray>boss bars (API-registered)</dark_gray> " + inv.apiRegisteredBossBars());

        List<ServerInventory.DatapackInfo> incompatible = inv.incompatibleDatapacks();
        if (!incompatible.isEmpty()) {
            ctx.replyRaw("  <yellow>Version-mismatched datapack(s): "
                    + Text.escape(String.join(", ",
                    incompatible.stream().map(d -> d.name() + " (" + d.compatibility() + ")").toList()))
                    + "</yellow>");
        }

        ctx.replyRaw("<dark_gray>▏</dark_gray> <gray>AI</gray>");
        ctx.replyRaw("  <dark_gray>Backend</dark_gray> " + cfg.backend().type().name().toLowerCase(Locale.ROOT)
                + " <dark_gray>at</dark_gray> " + Text.escape(cfg.backend().baseUrl())
                + "  <dark_gray>model</dark_gray> <white>" + Text.escape(cfg.backend().model()) + "</white>");
        ctx.replyRaw("  <dark_gray>Context</dark_gray> " + cfg.backend().contextTokens() + " tokens"
                + "  <dark_gray>temperature</dark_gray> " + cfg.backend().temperature()
                + "  <dark_gray>embeddings</dark_gray> "
                + (cfg.backend().embeddingsEnabled()
                ? "<white>" + Text.escape(cfg.backend().embeddingModel()) + "</white>"
                : "<dark_gray>off (keyword recall only)</dark_gray>"));

        AiConfig.Directives d = cfg.directives();
        AiConfig.HardConstraints h = d.hardConstraints();
        ctx.replyRaw("<dark_gray>▏</dark_gray> <gray>Operator directives</gray>");
        ctx.replyRaw("  <dark_gray>Persona</dark_gray> " + Text.escape(d.persona())
                + "  <dark_gray>custom prompt</dark_gray> "
                + (d.systemPrompt().isBlank()
                ? "<dark_gray>none</dark_gray>"
                : d.systemPromptMode().name().toLowerCase(Locale.ROOT))
                + "  <dark_gray>rules</dark_gray> " + d.rules().size()
                + "  <dark_gray>server-info lines</dark_gray> " + d.serverInfo().size());
        ctx.replyRaw("  <dark_gray>Enforced</dark_gray> "
                + h.forbiddenTools().size() + " forbidden tool(s), "
                + h.forbiddenCommands().size() + " command pattern(s), "
                + h.protectedPlayers().size() + " protected player(s), "
                + h.protectedWorlds().size() + " protected world(s)"
                + (h.hasPlayerCap() ? ", max " + h.maxAffectedPlayers() + " players per action" : ""));
        ctx.replyRaw("  <dark_gray>Raw console commands</dark_gray> "
                + (cfg.security().allowRawCommands()
                ? "<yellow>allowed</yellow>"
                : "<green>blocked</green>"));

        ctx.replyRaw("<dark_gray>▏</dark_gray> <gray>Subsystems</gray>");
        String auditLine = "  <dark_gray>Audit log</dark_gray> " + audit.written() + " written, "
                + audit.queueDepth() + " queued";
        if (audit.dropped() > 0) {
            auditLine += ", <red>" + audit.dropped() + " dropped</red>";
        }
        ctx.replyRaw(auditLine);
        ctx.replyRaw("  <dark_gray>Behaviour analysis</dark_gray> "
                + (cfg.behavior().enabled() ? "<green>on</green>" : "<dark_gray>off</dark_gray>")
                + "  <dark_gray>alerts</dark_gray> "
                + (cfg.alerts().enabled() ? "<green>on</green>" : "<dark_gray>off</dark_gray>")
                + "  <dark_gray>memory</dark_gray> "
                + (cfg.memory().enabled() ? "<green>on</green>" : "<dark_gray>off</dark_gray>"));
        ctx.replyRaw("  <dark_gray>Metric samples taken</dark_gray> " + metrics.samplesTaken());

        if (behavior != null && cfg.behavior().enabled()) {
            ctx.replyRaw("  <dark_gray>Profiling</dark_gray> " + Text.escape(behavior.summary()));
            ctx.replyRaw("  <dark_gray>Baselines stored on disk</dark_gray> "
                    + behavior.store().countStored()
                    + "  <dark_gray>learned metric weights</dark_gray> "
                    + behavior.feedback().adjusted().size());
        }

        if (alerts != null && cfg.alerts().enabled()) {
            int open = alerts.openCount();
            ctx.replyRaw("  <dark_gray>Alert queue</dark_gray> "
                    + (open > 0 ? "<yellow>" + open + " awaiting review</yellow>"
                    : "<green>nothing awaiting review</green>"));
            ctx.replyRaw("  <dark_gray>Alerts</dark_gray> " + Text.escape(alerts.summary()));
        }

        if (integrations != null) {
            ctx.replyRaw("  <dark_gray>Integrations</dark_gray> <gray>"
                    + Text.escape(integrations.summary()) + "</gray>");
        }

        if (security != null) {
            ctx.replyRaw("  <dark_gray>Security</dark_gray> " + Text.escape(security.summary()));
            ctx.replyRaw("  <dark_gray>Rate limit</dark_gray> "
                    + security.rateLimiter().allowedCount() + " allowed, "
                    + security.rateLimiter().throttledCount() + " throttled"
                    + "  <dark_gray>confirmations</dark_gray> "
                    + security.confirmations().confirmedCount() + " confirmed, "
                    + security.confirmations().expiredCount() + " expired, "
                    + security.confirmations().rejectedCount() + " refused");
        }
        if (workers != null) {
            String workerLine = "  <dark_gray>Workers</dark_gray> " + Text.escape(workers.summary())
                    + "  <dark_gray>cores</dark_gray> " + workers.reportedCores();
            if (workers.isBacklogged()) {
                workerLine += " <yellow>(backlogged)</yellow>";
            }
            ctx.replyRaw(workerLine);
            if (workers.reportedCores() <= 2) {
                ctx.replyRaw("  <dark_gray>This host reports only " + workers.reportedCores()
                        + " core(s). Everything works, but if you see MSPT rise, "
                        + "<white>behavior.analysis-interval</white> is the first setting to raise."
                        + "</dark_gray>");
            }
        }
        if (dispatcher != null) {
            TickBudget budget = dispatcher.budget();
            String tickLine = "  <dark_gray>Main-thread queue</dark_gray> " + dispatcher.queueDepth()
                    + "  <dark_gray>budget</dark_gray> " + fmt(budget.budgetMillis()) + "ms/tick"
                    + "  <dark_gray>worst task</dark_gray> " + fmt(budget.worstTaskMillis()) + "ms"
                    + "  <dark_gray>deferred</dark_gray> " + budget.totalDeferred();
            if (budget.isStrained()) {
                tickLine += " <yellow>(overrunning its budget often)</yellow>";
            }
            ctx.replyRaw(tickLine);
            if (dispatcher.timedOut() > 0) {
                ctx.replyRaw("  <yellow>" + dispatcher.timedOut()
                        + " main-thread task(s) were dropped after waiting too long.</yellow>");
            }
        }
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String colourTps(ServerMetrics m) {
        String value = fmt(m.tps1m());
        return switch (m.tpsHealth()) {
            case GOOD -> "<green>" + value + "</green>";
            case DEGRADED -> "<yellow>" + value + "</yellow>";
            case POOR -> "<red>" + value + "</red>";
            case NOT_APPLICABLE -> "<dark_gray>" + value + "</dark_gray>";
        };
    }

    private static String colourHealth(ServerMetrics.Health health) {
        return switch (health) {
            case GOOD -> "<green>good</green>";
            case DEGRADED -> "<yellow>degraded</yellow>";
            case POOR -> "<red>poor</red>";
            case NOT_APPLICABLE -> "<dark_gray>n/a</dark_gray>";
        };
    }
}
