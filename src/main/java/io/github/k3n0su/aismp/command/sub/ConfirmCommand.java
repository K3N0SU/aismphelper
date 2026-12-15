package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.audit.AuditEvent;
import io.github.k3n0su.aismp.audit.AuditLog;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.execution.ActionExecutor;
import io.github.k3n0su.aismp.security.ConfirmationService;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.util.Ids;
import io.github.k3n0su.aismp.util.Text;

import java.time.Duration;
import java.util.List;

public final class ConfirmCommand implements SubCommand {

    private final SecurityManager security;
    private final ActionExecutor executor;
    private final AuditLog audit;

    public ConfirmCommand(SecurityManager security, ActionExecutor executor, AuditLog audit) {
        this.security = security;
        this.executor = executor;
        this.audit = audit;
    }

    @Override
    public String name() {
        return "confirm";
    }

    @Override
    public String permission() {
        return "aismp.use";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.ADMIN;
    }

    @Override
    public String description() {
        return "Confirm a destructive action the AI proposed, using the code it gave you.";
    }

    @Override
    public String usage() {
        return "confirm <code>";
    }

    @Override
    public int fixedArity() {
        return 1;
    }

    @Override
    public void execute(CommandContext ctx) {
        String code = ctx.arg(0);
        if (code.isBlank()) {
            security.confirmations().describePendingFor(
                            SecurityManager.requesterId(ctx.sender()))
                    .ifPresentOrElse(
                            pending -> {
                                ctx.replyError("Provide the confirmation code.");
                                ctx.replyRaw("  <gray>Awaiting: " + Text.escape(pending) + "</gray>");
                            },
                            () -> ctx.replyError("You have nothing awaiting confirmation."));
            return;
        }

        String requesterId = SecurityManager.requesterId(ctx.sender());
        ConfirmationService.Result result = security.confirmations().redeem(code, requesterId);

        if (!result.isConfirmed()) {
            ctx.replyError(result.message());
            return;
        }

        Object payload = result.payload();
        if (!(payload instanceof ActionExecutor.PendingAction pending)) {
            ctx.replyError("That confirmation is no longer valid.");
            return;
        }

        String requestId = Ids.requestId();
        long startNanos = System.nanoTime();
        ctx.replyMm("<gray>Confirmed. Running...</gray>");

        executor.executeConfirmed(ctx.sender(), ctx.tier(), pending, requestId)
                .whenComplete((actionResult, error) -> {
                    Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);

                    if (error != null) {
                        audit.record(AuditEvent.builder(requestId, ctx.senderName())
                                .tier(ctx.tier().label())
                                .request("confirm " + pending.toolName())
                                .outcome(AuditEvent.Outcome.ERROR)
                                .error(String.valueOf(error))
                                .build(audit.now(), elapsed));
                        ctx.replyError("That action failed. Check the server console.");
                        return;
                    }

                    audit.record(AuditEvent.builder(requestId, ctx.senderName())
                            .tier(ctx.tier().label())
                            .request("confirm " + pending.toolName())
                            .reasoning("operator confirmed a " + pending.toolName() + " action")
                            .command(pending.toolName() + " " + pending.params())
                            .result(actionResult.summary())
                            .outcome(outcomeFor(actionResult))
                            .build(audit.now(), elapsed));

                    if (actionResult.changedSomething() || actionResult.status()
                            == io.github.k3n0su.aismp.tool.ActionResult.Status.NO_OP) {
                        ctx.replySuccess(Text.escape(actionResult.summary()));
                        if (actionResult.undoHint() != null) {
                            ctx.replyRaw("  <dark_gray>To reverse: "
                                    + Text.escape(actionResult.undoHint()) + "</dark_gray>");
                        }
                    } else {
                        ctx.replyError(Text.escape(actionResult.summary()));
                    }
                });
    }

    private static AuditEvent.Outcome outcomeFor(io.github.k3n0su.aismp.tool.ActionResult result) {
        return switch (result.status()) {
            case SUCCESS, NO_OP -> AuditEvent.Outcome.SUCCESS;
            case PARTIAL -> AuditEvent.Outcome.PARTIAL;
            case DENIED -> AuditEvent.Outcome.DENIED_POLICY;
            case FAILED, NEEDS_CONFIRMATION -> AuditEvent.Outcome.ERROR;
        };
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        return List.of();
    }
}
