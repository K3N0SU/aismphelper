package io.github.k3n0su.aismp;

import io.github.k3n0su.aismp.alert.AlertManager;
import io.github.k3n0su.aismp.audit.AuditLog;
import io.github.k3n0su.aismp.behavior.BehaviorListener;
import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.ai.impl.ConnectorFactory;
import io.github.k3n0su.aismp.command.AiCommand;
import io.github.k3n0su.aismp.command.AiRequestHandler;
import io.github.k3n0su.aismp.command.sub.AlertsCommand;
import io.github.k3n0su.aismp.command.sub.AnalyzeCommand;
import io.github.k3n0su.aismp.command.sub.ConfirmCommand;
import io.github.k3n0su.aismp.command.sub.ExplainCommand;
import io.github.k3n0su.aismp.command.sub.InspectCommand;
import io.github.k3n0su.aismp.command.sub.ContextCommand;
import io.github.k3n0su.aismp.command.sub.IntegrationsCommand;
import io.github.k3n0su.aismp.command.sub.MemoryCommand;
import io.github.k3n0su.aismp.command.sub.ModelCommand;
import io.github.k3n0su.aismp.command.sub.ReloadCommand;
import io.github.k3n0su.aismp.command.sub.StatusCommand;
import io.github.k3n0su.aismp.command.sub.ToolsCommand;
import io.github.k3n0su.aismp.command.sub.WatchCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.config.ConfigManager;
import io.github.k3n0su.aismp.context.ContextManager;
import io.github.k3n0su.aismp.execution.ActionExecutor;
import io.github.k3n0su.aismp.execution.AsyncWorkers;
import io.github.k3n0su.aismp.execution.MainThreadDispatcher;
import io.github.k3n0su.aismp.execution.TickBudget;
import io.github.k3n0su.aismp.integration.PluginIntegrationManager;
import io.github.k3n0su.aismp.listener.PluginStateListener;
import io.github.k3n0su.aismp.memory.MemoryManager;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.reasoning.ReasoningEngine;
import io.github.k3n0su.aismp.listener.ModerationListener;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.task.ScheduledTaskService;
import io.github.k3n0su.aismp.tool.ToolCatalogueRenderer;
import io.github.k3n0su.aismp.tool.ToolRegistry;
import io.github.k3n0su.aismp.tool.builtin.AlertTools;
import io.github.k3n0su.aismp.tool.builtin.DiagnosticTools;
import io.github.k3n0su.aismp.tool.builtin.InfoTools;
import io.github.k3n0su.aismp.tool.builtin.IntegrationTools;
import io.github.k3n0su.aismp.tool.builtin.BehaviorTools;
import io.github.k3n0su.aismp.tool.builtin.MemoryTools;
import io.github.k3n0su.aismp.tool.builtin.MetaTools;
import io.github.k3n0su.aismp.tool.builtin.ModerationTools;
import io.github.k3n0su.aismp.tool.builtin.PlayerTools;
import io.github.k3n0su.aismp.tool.builtin.ServerTools;
import io.github.k3n0su.aismp.tool.builtin.WorldLifecycleTools;
import io.github.k3n0su.aismp.tool.builtin.WorldTools;
import io.github.k3n0su.aismp.util.Clock;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.logging.Level;

public final class AiSmpHelperPlugin extends JavaPlugin {

    private ServiceContainer container;
    private ConfigManager configManager;

    @Override
    public void onEnable() {
        this.container = new ServiceContainer(getLogger());

        try {
            wireServices();
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "Failed to wire services; disabling AiSMPHelper", t);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        try {
            registerCommands();
            registerListeners();
        } catch (Throwable t) {
            getLogger().log(Level.SEVERE, "Failed to register commands or listeners", t);
        }

        int failures = container.startAll();

        logBanner(failures);
    }

    @Override
    public void onDisable() {
        ModerationTools.clearAll();

        if (container != null) {
            container.stopAll();
            container = null;
        }
        configManager = null;
        getLogger().info("AiSMPHelper disabled.");
    }

    private void wireServices() {
        Clock clock = container.register(Clock.class, Clock.system());

        this.configManager = container.register(ConfigManager.class, new ConfigManager(this));
        configManager.start();

        container.register(AuditLog.class, new AuditLog(
                getDataFolder().toPath(), getLogger(), clock, this::config));

        container.register(MetricsManager.class, new MetricsManager(this, this::config));

        container.register(PluginIntegrationManager.class,
                new PluginIntegrationManager(this::config, getLogger()));

        AiConfig cfg = config();

        container.register(SecurityManager.class, new SecurityManager(cfg, clock));

        container.register(AsyncWorkers.class, new AsyncWorkers(
                getLogger(),
                cfg.behavior().workerThreads(),
                cfg.security().maxConcurrentRequests()));

        TickBudget tickBudget = container.register(TickBudget.class, new TickBudget(2.0));
        container.register(MainThreadDispatcher.class, new MainThreadDispatcher(this, tickBudget));

        container.register(ContextManager.class, new ContextManager(
                this::config, container.get(MetricsManager.class), clock));

        ToolCatalogueRenderer renderer = container.register(
                ToolCatalogueRenderer.class, new ToolCatalogueRenderer());
        ScheduledTaskService tasks = container.register(
                ScheduledTaskService.class, new ScheduledTaskService(this));

        ToolRegistry registry = container.register(ToolRegistry.class, new ToolRegistry());
        registry.registerAll(InfoTools.all());
        registry.registerAll(WorldTools.all());
        registry.registerAll(WorldLifecycleTools.all(container.get(AsyncWorkers.class)));
        registry.registerAll(DiagnosticTools.all(this::config));
        registry.registerAll(PlayerTools.all());
        registry.registerAll(ModerationTools.all());
        registry.registerAll(ServerTools.all(tasks));
        registry.registerAll(MetaTools.all(registry, renderer));

        ConnectorFactory connectors = container.register(ConnectorFactory.class,
                new ConnectorFactory(cfg, container.get(AsyncWorkers.class).inference(), clock,
                        message -> getLogger().fine(message)));

        container.register(MemoryManager.class, new MemoryManager(
                getDataFolder().toPath(), this::config, connectors.connector(),
                container.get(AsyncWorkers.class).io(), clock, getLogger()));
        registry.registerAll(MemoryTools.all(container.get(MemoryManager.class)));

        container.register(BehaviorManager.class, new BehaviorManager(
                this, this::config, container.get(MetricsManager.class),
                container.get(AsyncWorkers.class).analysis(),
                container.get(AsyncWorkers.class).io(), clock,
                container.get(PluginIntegrationManager.class)));
        registry.registerAll(BehaviorTools.all(container.get(BehaviorManager.class), this::config));

        BehaviorManager behavior = container.get(BehaviorManager.class);
        AlertManager alerts = container.register(AlertManager.class, new AlertManager(
                this, this::config, behavior.feedback(), clock, behavior::timeline));
        behavior.setProfileListener(alerts::consider);
        registry.registerAll(AlertTools.all(alerts));
        registry.registerAll(IntegrationTools.all(
                this, container.get(PluginIntegrationManager.class)));

        container.register(ActionExecutor.class, new ActionExecutor(
                registry,
                container.get(SecurityManager.class),
                container.get(MainThreadDispatcher.class),
                container.get(MetricsManager.class),
                this::config,
                getLogger()));

        container.register(ReasoningEngine.class, new ReasoningEngine(
                connectors.connector(),
                registry,
                renderer,
                container.get(ContextManager.class),
                container.get(ActionExecutor.class),
                container.get(SecurityManager.class),
                container.get(MainThreadDispatcher.class),
                this::config,
                getLogger()));
    }

    private void registerCommands() {
        AiCommand root = new AiCommand(getLogger());
        root.register(new StatusCommand(
                this::config,
                container.get(MetricsManager.class),
                container.get(AuditLog.class),
                container.get(SecurityManager.class),
                container.get(AsyncWorkers.class),
                container.get(MainThreadDispatcher.class),
                container.get(BehaviorManager.class),
                container.get(AlertManager.class),
                container.get(PluginIntegrationManager.class)));
        root.register(new ToolsCommand(
                container.get(ToolRegistry.class),
                container.get(ToolCatalogueRenderer.class),
                container.get(SecurityManager.class),
                this::config));
        root.register(new ContextCommand(container.get(ContextManager.class), this::config));
        root.register(new InspectCommand(container.get(BehaviorManager.class), this::config,
                this, container.get(AsyncWorkers.class)));
        root.register(new AnalyzeCommand(container.get(BehaviorManager.class), this::config));
        root.register(new AlertsCommand(container.get(AlertManager.class)));
        root.register(new WatchCommand(container.get(BehaviorManager.class), this::config));
        root.register(new MemoryCommand(
                container.get(MemoryManager.class),
                container.get(BehaviorManager.class),
                this::config));
        root.register(new ExplainCommand(
                this,
                container.get(BehaviorManager.class),
                container.get(ConnectorFactory.class).connector(),
                container.get(AsyncWorkers.class),
                container.get(AuditLog.class),
                this::config));
        root.register(new IntegrationsCommand(
                container.get(PluginIntegrationManager.class), this::config));
        root.register(new ModelCommand(
                this,
                container.get(ConnectorFactory.class).connector(),
                container.get(AlertManager.class),
                this::config));
        root.register(new ConfirmCommand(
                container.get(SecurityManager.class),
                container.get(ActionExecutor.class),
                container.get(AuditLog.class)));
        root.register(new ReloadCommand(
                configManager,
                container.get(AuditLog.class),
                container.get(MetricsManager.class),
                container.get(SecurityManager.class)));

        root.setNaturalLanguageHandler(new AiRequestHandler(
                this,
                container.get(ReasoningEngine.class),
                container.get(SecurityManager.class),
                container.get(AuditLog.class),
                container.get(AsyncWorkers.class),
                container.get(MemoryManager.class)));

        container.register(AiCommand.class, root);

        PluginCommand command = getCommand("ai");
        if (command == null) {
            getLogger().severe("Command 'ai' is missing from plugin.yml; the plugin has no command surface.");
            return;
        }
        command.setExecutor(root);
        command.setTabCompleter(root);
    }

    private void registerListeners() {
        getServer().getPluginManager().registerEvents(new ModerationListener(), this);

        if (config().behavior().enabled()) {
            Clock behaviourClock = container.get(Clock.class);
            getServer().getPluginManager().registerEvents(
                    new BehaviorListener(container.get(BehaviorManager.class),
                            behaviourClock::monotonicMillis), this);
        }

        if (config().integrations().enabled()) {
            getServer().getPluginManager().registerEvents(
                    new PluginStateListener(container.get(PluginIntegrationManager.class),
                            getName()), this);
        }
    }

    public AiConfig config() {
        ConfigManager manager = this.configManager;
        if (manager == null) {
            throw new IllegalStateException("AiSMPHelper configuration is not loaded");
        }
        return manager.config();
    }

    private void logBanner(int startFailures) {
        AiConfig cfg = config();
        getLogger().info("AiSMPHelper v" + getPluginMeta().getVersion() + " enabled.");
        getLogger().info("  Server:   " + Bukkit.getMinecraftVersion() + " (" + Bukkit.getName() + ")");
        getLogger().info("  Java:     " + System.getProperty("java.version"));
        getLogger().info("  AI:       " + cfg.backend().type().name().toLowerCase(java.util.Locale.ROOT)
                + " at " + cfg.backend().baseUrl() + ", model " + cfg.backend().model());
        getLogger().info("  Services: " + container.managedCount() + " managed");

        if (startFailures > 0) {
            getLogger().warning("  " + startFailures + " service(s) failed to start: "
                    + String.join(", ", container.startFailures()));
            getLogger().warning("  Those capabilities are unavailable. See the errors above.");
        }
        getLogger().info("  Run /ai status in-game or from the console to verify.");
    }

    public ServiceContainer services() {
        ServiceContainer current = this.container;
        if (current == null) {
            throw new IllegalStateException("AiSMPHelper is not enabled");
        }
        return current;
    }
}

