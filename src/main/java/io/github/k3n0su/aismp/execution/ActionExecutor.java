package io.github.k3n0su.aismp.execution;

import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.PolicyEngine;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.Params;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolContext;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.tool.ToolRegistry;
import org.bukkit.command.CommandSender;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ActionExecutor {

    private final ToolRegistry registry;
    private final SecurityManager security;
    private final MainThreadDispatcher dispatcher;
    private final MetricsManager metrics;
    private final Supplier<AiConfig> config;
    private final Logger logger;

    public ActionExecutor(ToolRegistry registry, SecurityManager security,
                          MainThreadDispatcher dispatcher, MetricsManager metrics,
                          Supplier<AiConfig> config, Logger logger) {
        this.registry = registry;
        this.security = security;
        this.dispatcher = dispatcher;
        this.metrics = metrics;
        this.config = config;
        this.logger = logger;
    }

    public CompletableFuture<ActionResult> execute(CommandSender requester, PermissionTier tier,
                                                   String toolName, Params params, String requestId) {
        Optional<Tool> found = registry.find(toolName);
        if (found.isEmpty()) {
            return CompletableFuture.completedFuture(ActionResult.failed(
                    "There is no tool named '" + toolName + "'. Use tool_search to find the right one."));
        }
        Tool tool = found.get();

        if (!tier.satisfies(tool.requiredTier())) {
            return CompletableFuture.completedFuture(ActionResult.denied(
                    "You need the " + tool.requiredTier().label() + " permission level to use "
                            + toolName + "; you have " + tier.label() + "."));
        }

        PolicyEngine.Decision policyDecision = security.policy().checkAction(
                toolName, List.of(), List.of());
        if (policyDecision.denied()) {
            return CompletableFuture.completedFuture(ActionResult.denied(
                    policyDecision.modelMessage()));
        }

        if (!tool.isAvailable()) {
            return CompletableFuture.completedFuture(ActionResult.failed(
                    "The tool " + toolName + " is not usable right now, most likely because a plugin "
                            + "it depends on is missing or disabled."));
        }

        boolean needsConfirmation = tool.risk().requiresConfirmation()
                || security.policy().requiresConfirmation(toolName);
        if (needsConfirmation) {
            String requesterId = SecurityManager.requesterId(requester);
            String summary = describePendingAction(tool, params);
            String token = security.confirmations().issue(
                    requesterId, toolName, summary, new PendingAction(toolName, params));
            return CompletableFuture.completedFuture(
                    ActionResult.needsConfirmation(summary, token));
        }

        return runTool(tool, requester, tier, params, requestId);
    }

    public CompletableFuture<ActionResult> executeConfirmed(CommandSender requester,
                                                            PermissionTier tier,
                                                            PendingAction pending,
                                                            String requestId) {
        Optional<Tool> found = registry.find(pending.toolName());
        if (found.isEmpty()) {
            return CompletableFuture.completedFuture(
                    ActionResult.failed("That tool no longer exists."));
        }
        Tool tool = found.get();

        if (!tier.satisfies(tool.requiredTier())) {
            return CompletableFuture.completedFuture(ActionResult.denied(
                    "You no longer have permission to perform that action."));
        }
        if (security.policy().isToolForbidden(pending.toolName())) {
            return CompletableFuture.completedFuture(ActionResult.denied(
                    "That action has since been forbidden by an operator constraint."));
        }
        return runTool(tool, requester, tier, pending.params(), requestId);
    }

    private CompletableFuture<ActionResult> runTool(Tool tool, CommandSender requester,
                                                     PermissionTier tier, Params params,
                                                     String requestId) {
        ToolContext context = new ToolContext(
                requester, tier, params, config.get(), security, metrics, requestId);

        Supplier<ActionResult> body = () -> {
            try {
                ActionResult result = tool.execute(context);
                return appendNotes(result, context.notes());
            } catch (ToolException e) {
                return ActionResult.failed(e.getMessage());
            } catch (Throwable t) {
                logger.log(Level.WARNING, "Tool '" + tool.name() + "' threw", t);
                return ActionResult.failed("The tool " + tool.name()
                        + " failed with an internal error. It has been logged to the console.");
            }
        };

        if (!tool.requiresMainThread()) {
            return CompletableFuture.completedFuture(body.get());
        }
        return dispatcher.submit(body, Duration.ofSeconds(10))
                .exceptionally(error -> ActionResult.failed(
                        "That action could not run on the server thread in time: "
                                + rootMessage(error)));
    }

    private static ActionResult appendNotes(ActionResult result, List<String> notes) {
        if (notes.isEmpty()) {
            return result;
        }
        String combined = result.summary() + " (" + String.join("; ", notes) + ")";
        return new ActionResult(result.status(), combined, result.detail(),
                result.affectedPlayers(), result.affectedWorlds(), result.undoHint());
    }

    private static String describePendingAction(Tool tool, Params params) {
        StringBuilder sb = new StringBuilder();
        sb.append(tool.name());
        if (!params.keys().isEmpty()) {
            sb.append(' ').append(params);
        }
        sb.append(" - ").append(tool.description());
        if (tool.risk() == RiskLevel.DESTRUCTIVE) {
            sb.append(" THIS CANNOT BE UNDONE.");
        }
        return sb.toString();
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current != current.getCause()) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null ? current.getClass().getSimpleName() : message;
    }

    public record PendingAction(String toolName, Params params) {
    }
}
