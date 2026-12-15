package io.github.k3n0su.aismp.command;

import io.github.k3n0su.aismp.audit.AuditEvent;
import io.github.k3n0su.aismp.audit.AuditLog;
import io.github.k3n0su.aismp.execution.AsyncWorkers;
import io.github.k3n0su.aismp.reasoning.ReasoningEngine;
import io.github.k3n0su.aismp.reasoning.ReasoningResult;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.util.Ids;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AiRequestHandler implements AiCommand.NaturalLanguageHandler {

    private final JavaPlugin plugin;
    private final ReasoningEngine engine;
    private final SecurityManager security;
    private final AuditLog audit;
    private final AsyncWorkers workers;
    private final io.github.k3n0su.aismp.memory.MemoryManager memory;
    private final Logger logger;

    public AiRequestHandler(JavaPlugin plugin, ReasoningEngine engine, SecurityManager security,
                            AuditLog audit, AsyncWorkers workers,
                            io.github.k3n0su.aismp.memory.MemoryManager memory) {
        this.plugin = plugin;
        this.engine = engine;
        this.security = security;
        this.audit = audit;
        this.workers = workers;
        this.memory = memory;
        this.logger = plugin.getLogger();
    }

    @Override
    public void handle(CommandContext ctx, String request) {
        CommandSender sender = ctx.sender();

        SecurityManager.Authorization authorization = security.authorizeRequest(sender);
        if (!authorization.allowed()) {
            ctx.replyError(authorization.reason());
            audit.record(AuditEvent.builder(Ids.requestId(), senderName(sender))
                    .tier(authorization.tier().label())
                    .request(request)
                    .outcome(AuditEvent.Outcome.RATE_LIMITED)
                    .error(authorization.reason())
                    .build(audit.now(), Duration.ZERO));
            return;
        }

        String requestId = Ids.requestId();
        long startNanos = System.nanoTime();
        ctx.replyMm("<gray>Thinking...</gray>");

        workers.inference().execute(() -> {
            try {
                List<String> recalled = memory.recall(request);

                engine.handle(sender, authorization.tier(), request, requestId, recalled)
                        .whenComplete((result, error) -> {
                            if (error != null) {
                                reportInternalFailure(sender, request, requestId, authorization,
                                        startNanos, error);
                            } else {
                                deliver(sender, request, requestId, authorization, result);
                            }
                        });
            } catch (Throwable t) {
                reportInternalFailure(sender, request, requestId, authorization, startNanos, t);
            }
        });
    }

    private void deliver(CommandSender sender, String request, String requestId,
                         SecurityManager.Authorization authorization, ReasoningResult result) {
        AuditEvent.Builder entry = AuditEvent.builder(requestId, senderName(sender))
                .tier(authorization.tier().label())
                .request(request)
                .reasoning(result.reasoningSummary())
                .result(result.reply())
                .outcome(result.outcome())
                .error(result.error())
                .promptTokens(result.promptTokens());

        if (sender instanceof Player player) {
            entry.actorUuid(player.getUniqueId().toString());
        }
        for (String command : result.executedCommands()) {
            entry.command(command);
        }
        for (int i = 0; i < result.modelCalls(); i++) {
            entry.countModelCall();
        }
        audit.record(entry.build(audit.now(), result.duration()));

        runOnMainThread(() -> {
            if (!canStillReceive(sender)) {
                return;
            }
            switch (result.outcome()) {
                case SUCCESS, PARTIAL -> sendSuccess(sender, result);
                case AWAITING_CONFIRMATION -> sendConfirmationPrompt(sender, result);
                default -> sendFailure(sender, result);
            }
        });
    }

    private static void sendSuccess(CommandSender sender, ReasoningResult result) {
        for (String line : result.reply().split("\n")) {
            if (!line.isBlank()) {
                sender.sendMessage(Text.prefixed(Text.plain(line)));
            }
        }
        if (!result.steps().isEmpty()) {
            sender.sendMessage(Text.mm("  <dark_gray>" + result.steps().size()
                    + " action(s), " + result.duration().toMillis() + "ms, "
                    + result.modelCalls() + " model call(s)</dark_gray>"));
        }
    }

    private static void sendConfirmationPrompt(CommandSender sender, ReasoningResult result) {
        sender.sendMessage(Text.prefixedMm("<yellow>This needs your confirmation.</yellow>"));
        for (String line : result.reply().split("\n")) {
            if (!line.isBlank()) {
                sender.sendMessage(Text.mm("  <gray>" + Text.escape(line) + "</gray>"));
            }
        }
    }

    private static void sendFailure(CommandSender sender, ReasoningResult result) {
        sender.sendMessage(Text.prefixedMm("<red>" + Text.escape(result.reply()) + "</red>"));
        if (!result.steps().isEmpty()) {
            sender.sendMessage(Text.mm("  <dark_gray>Completed " + result.steps().size()
                    + " step(s) before stopping.</dark_gray>"));
        }
    }

    private void reportInternalFailure(CommandSender sender, String request, String requestId,
                                       SecurityManager.Authorization authorization,
                                       long startNanos, Throwable error) {
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
        logger.log(Level.SEVERE, "AI request " + requestId + " failed unexpectedly", error);

        audit.record(AuditEvent.builder(requestId, senderName(sender))
                .tier(authorization.tier().label())
                .request(request)
                .outcome(AuditEvent.Outcome.ERROR)
                .error(String.valueOf(error))
                .build(audit.now(), elapsed));

        runOnMainThread(() -> {
            if (canStillReceive(sender)) {
                sender.sendMessage(Text.prefixedMm(
                        "<red>Something went wrong handling that. Check the server console.</red>"));
            }
        });
    }

    private void runOnMainThread(Runnable work) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, work);
        } catch (IllegalStateException | IllegalArgumentException ignored) {
        }
    }

    private static boolean canStillReceive(CommandSender sender) {
        return !(sender instanceof Player player) || player.isOnline();
    }

    private static String senderName(CommandSender sender) {
        if (sender instanceof RemoteConsoleCommandSender) {
            return "RCON";
        }
        if (sender instanceof ConsoleCommandSender) {
            return "CONSOLE";
        }
        return sender.getName();
    }
}
