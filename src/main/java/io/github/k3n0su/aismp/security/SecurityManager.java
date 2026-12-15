package io.github.k3n0su.aismp.security;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.util.Clock;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Supplier;

public final class SecurityManager implements Lifecycle {

    private final Clock clock;
    private final Supplier<Map<String, String[]>> aliasSupplier;

    private volatile PolicyEngine policy;
    private volatile CommandGuard commandGuard;
    private volatile ConfirmationService confirmations;
    private volatile RateLimiter rateLimiter;

    public SecurityManager(AiConfig config, Clock clock) {
        this(config, clock, SecurityManager::bukkitAliases);
    }

    SecurityManager(AiConfig config, Clock clock, Supplier<Map<String, String[]>> aliasSupplier) {
        this.clock = clock;
        this.aliasSupplier = aliasSupplier;
        this.policy = new PolicyEngine(config.directives().hardConstraints());
        this.commandGuard = new CommandGuard(config.security(), policy, aliasSupplier);
        this.confirmations = new ConfirmationService(
                config.security().confirmationTimeout().toMillis(), clock);
        this.rateLimiter = new RateLimiter(
                config.security().requestsPerMinute(), config.security().burst(), clock);
    }

    public int applyConfig(AiConfig config) {
        PolicyEngine freshPolicy = new PolicyEngine(config.directives().hardConstraints());
        CommandGuard freshGuard = new CommandGuard(config.security(), freshPolicy, aliasSupplier);

        int invalidated = confirmations.pendingCount();
        ConfirmationService freshConfirmations = new ConfirmationService(
                config.security().confirmationTimeout().toMillis(), clock);

        this.policy = freshPolicy;
        this.commandGuard = freshGuard;
        this.confirmations = freshConfirmations;

        return invalidated;
    }

    private static Map<String, String[]> bukkitAliases() {
        try {
            return Bukkit.getCommandAliases();
        } catch (Throwable ignored) {
            return Map.of();
        }
    }

    @Override
    public String name() {
        return "SecurityManager";
    }

    @Override
    public void stop() {
        confirmations.clear();
    }

    public Authorization authorizeRequest(CommandSender sender) {
        PermissionTier tier = TierResolver.resolve(sender);
        if (!tier.hasAccess()) {
            return Authorization.denied(tier,
                    "You do not have access to the AI administrator.");
        }

        String requesterId = requesterId(sender);
        if (!rateLimiter.tryAcquire(requesterId)) {
            long waitMillis = rateLimiter.millisUntilNextToken(requesterId);
            return Authorization.denied(tier,
                    "You are sending requests too quickly. Try again in "
                            + Math.max(1L, waitMillis / 1000L) + "s.");
        }
        return Authorization.allowed(tier);
    }

    public static String requesterId(CommandSender sender) {
        if (sender instanceof Player player) {
            return player.getUniqueId().toString();
        }
        return sender instanceof org.bukkit.command.RemoteConsoleCommandSender ? "RCON" : "CONSOLE";
    }

    public PolicyEngine policy() {
        return policy;
    }

    public CommandGuard commandGuard() {
        return commandGuard;
    }

    public ConfirmationService confirmations() {
        return confirmations;
    }

    public RateLimiter rateLimiter() {
        return rateLimiter;
    }

    public String summary() {
        return policy.constraintCount() + " constraint(s), "
                + confirmations.pendingCount() + " pending confirmation(s), "
                + rateLimiter.trackedRequesters() + " tracked requester(s), raw commands "
                + (commandGuard.rawCommandsAllowed() ? "ALLOWED" : "blocked");
    }

    public record Authorization(boolean allowed, PermissionTier tier, String reason) {

        static Authorization allowed(PermissionTier tier) {
            return new Authorization(true, tier, null);
        }

        static Authorization denied(PermissionTier tier, String reason) {
            return new Authorization(false, tier, reason);
        }
    }
}
