package io.github.k3n0su.aismp.security;

import io.github.k3n0su.aismp.config.AiConfig;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public final class CommandGuard {

    private static final Set<String> ALWAYS_BLOCKED = Set.of(
            "ai", "aismp", "aihelper",
            "stop", "restart", "reload", "rl");

    private final List<Pattern> blacklist;
    private final List<String> blacklistSources;
    private final PolicyEngine policy;
    private final Supplier<Map<String, String[]>> aliasSupplier;
    private final boolean rawCommandsAllowed;

    public CommandGuard(AiConfig.Security config, PolicyEngine policy,
                        Supplier<Map<String, String[]>> aliasSupplier) {
        this.rawCommandsAllowed = config.allowRawCommands();
        this.blacklistSources = List.copyOf(config.commandBlacklist());
        this.blacklist = config.commandBlacklist().stream()
                .map(pattern -> Pattern.compile(pattern, Pattern.CASE_INSENSITIVE))
                .toList();
        this.policy = policy;
        this.aliasSupplier = aliasSupplier;
    }

    public PolicyEngine.Decision check(String command, PermissionTier tier) {
        if (command == null || command.isBlank()) {
            return PolicyEngine.Decision.denied("empty", "no command was given");
        }
        if (!rawCommandsAllowed) {
            return PolicyEngine.Decision.denied("security.allow-raw-commands",
                    "raw console command dispatch is disabled. Enable security.allow-raw-commands "
                            + "to permit it, or use a specific tool instead");
        }
        if (!tier.satisfies(PermissionTier.OWNER)) {
            return PolicyEngine.Decision.denied("permission",
                    "raw console commands require the owner tier; you are " + tier.label());
        }

        String canonical = canonicalName(command);

        if (ALWAYS_BLOCKED.contains(canonical)) {
            return PolicyEngine.Decision.denied("built-in",
                    "'" + canonical + "' can never be dispatched by the AI"
                            + (canonical.startsWith("ai")
                            ? " — that would let one request spawn more"
                            : " — use the dedicated tool, which applies proper safeguards"));
        }

        String resolvedFull = "/" + canonical + tail(command);

        for (int i = 0; i < blacklist.size(); i++) {
            Pattern pattern = blacklist.get(i);
            if (pattern.matcher(resolvedFull).find()
                    || pattern.matcher(canonical).find()
                    || pattern.matcher(normalise(command)).find()) {
                return PolicyEngine.Decision.denied(
                        "security.command-blacklist[" + blacklistSources.get(i) + "]",
                        "'" + command + "' is blocked by the command blacklist");
            }
        }

        PolicyEngine.Decision policyDecision = policy.checkCommand(resolvedFull);
        if (policyDecision.denied()) {
            return policyDecision;
        }

        return PolicyEngine.Decision.allowed();
    }

    public String canonicalName(String command) {
        String normalised = normalise(command);
        int space = normalised.indexOf(' ');
        String head = space < 0 ? normalised : normalised.substring(0, space);

        int colon = head.indexOf(':');
        if (colon >= 0 && colon < head.length() - 1) {
            head = head.substring(colon + 1);
        }
        head = head.toLowerCase(Locale.ROOT);

        Map<String, String[]> aliases = safeAliases();
        String[] target = aliases.get(head);
        if (target != null && target.length > 0 && target[0] != null && !target[0].isBlank()) {
            String resolvedHead = target[0].strip();
            if (resolvedHead.startsWith("/")) {
                resolvedHead = resolvedHead.substring(1);
            }
            int resolvedSpace = resolvedHead.indexOf(' ');
            if (resolvedSpace >= 0) {
                resolvedHead = resolvedHead.substring(0, resolvedSpace);
            }
            int resolvedColon = resolvedHead.indexOf(':');
            if (resolvedColon >= 0 && resolvedColon < resolvedHead.length() - 1) {
                resolvedHead = resolvedHead.substring(resolvedColon + 1);
            }
            if (!resolvedHead.isBlank()) {
                head = resolvedHead.toLowerCase(Locale.ROOT);
            }
        }
        return head;
    }

    private static String tail(String command) {
        String normalised = normalise(command);
        int space = normalised.indexOf(' ');
        return space < 0 ? "" : normalised.substring(space);
    }

    private static String normalise(String command) {
        String trimmed = command.strip();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        return trimmed.replaceAll("\\s+", " ").strip();
    }

    private Map<String, String[]> safeAliases() {
        try {
            Map<String, String[]> aliases = aliasSupplier.get();
            return aliases == null ? Map.of() : aliases;
        } catch (Throwable ignored) {
            return Map.of();
        }
    }

    public boolean rawCommandsAllowed() {
        return rawCommandsAllowed;
    }

    public static Set<String> alwaysBlocked() {
        return ALWAYS_BLOCKED;
    }
}
