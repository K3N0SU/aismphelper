package io.github.k3n0su.aismp.security;

import io.github.k3n0su.aismp.config.AiConfig;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class PolicyEngine {

    private final Set<String> forbiddenTools;
    private final List<Pattern> forbiddenCommands;
    private final List<String> forbiddenCommandSources;
    private final Set<String> protectedPlayers;
    private final Set<String> protectedWorlds;
    private final int maxAffectedPlayers;
    private final Set<String> alwaysConfirm;

    public PolicyEngine(AiConfig.HardConstraints constraints) {
        this.forbiddenTools = lowerCased(constraints.forbiddenTools());
        this.forbiddenCommandSources = List.copyOf(constraints.forbiddenCommands());
        this.forbiddenCommands = constraints.forbiddenCommands().stream()
                .map(pattern -> Pattern.compile(pattern, Pattern.CASE_INSENSITIVE))
                .toList();
        this.protectedPlayers = lowerCased(constraints.protectedPlayers());
        this.protectedWorlds = lowerCased(constraints.protectedWorlds());
        this.maxAffectedPlayers = constraints.maxAffectedPlayers();
        this.alwaysConfirm = lowerCased(constraints.alwaysConfirm());
    }

    private static Set<String> lowerCased(Collection<String> values) {
        Set<String> out = new LinkedHashSet<>();
        for (String value : values) {
            out.add(value.toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(out);
    }

    public boolean isToolForbidden(String toolName) {
        return toolName != null && forbiddenTools.contains(toolName.toLowerCase(Locale.ROOT));
    }

    public boolean requiresConfirmation(String toolName) {
        return toolName != null && alwaysConfirm.contains(toolName.toLowerCase(Locale.ROOT));
    }

    public Decision checkCommand(String command) {
        if (command == null || command.isBlank()) {
            return Decision.denied("empty command", "an empty command was proposed");
        }
        String normalised = command.startsWith("/") ? command : "/" + command;
        for (int i = 0; i < forbiddenCommands.size(); i++) {
            Pattern pattern = forbiddenCommands.get(i);
            if (pattern.matcher(normalised).find() || pattern.matcher(command).find()) {
                return Decision.denied(
                        "directives.hard-constraints.forbidden-commands["
                                + forbiddenCommandSources.get(i) + "]",
                        "the command '" + command + "' is blocked by an operator constraint");
            }
        }
        return Decision.allowed();
    }

    public Decision checkPlayerTarget(String playerName) {
        if (playerName == null || playerName.isBlank()) {
            return Decision.allowed();
        }
        if (protectedPlayers.contains(playerName.toLowerCase(Locale.ROOT))) {
            return Decision.denied("directives.hard-constraints.protected-players",
                    "'" + playerName + "' is a protected player and cannot be targeted");
        }
        return Decision.allowed();
    }

    public Decision checkWorldTarget(String worldName) {
        if (worldName == null || worldName.isBlank()) {
            return Decision.allowed();
        }
        if (protectedWorlds.contains(worldName.toLowerCase(Locale.ROOT))) {
            return Decision.denied("directives.hard-constraints.protected-worlds",
                    "'" + worldName + "' is a protected world and cannot be modified");
        }
        return Decision.allowed();
    }

    public Decision checkAffectedPlayers(int affected) {
        if (maxAffectedPlayers < 0) {
            return Decision.allowed();
        }
        if (affected > maxAffectedPlayers) {
            return Decision.denied("directives.hard-constraints.max-affected-players",
                    "that would affect " + affected + " players, above the configured limit of "
                            + maxAffectedPlayers);
        }
        return Decision.allowed();
    }

    public Decision checkAction(String toolName, Collection<String> playerTargets,
                                Collection<String> worldTargets) {
        if (isToolForbidden(toolName)) {
            return Decision.denied("directives.hard-constraints.forbidden-tools",
                    "the tool '" + toolName + "' is disabled by an operator constraint");
        }
        for (String player : playerTargets) {
            Decision decision = checkPlayerTarget(player);
            if (decision.denied()) {
                return decision;
            }
        }
        for (String world : worldTargets) {
            Decision decision = checkWorldTarget(world);
            if (decision.denied()) {
                return decision;
            }
        }
        return checkAffectedPlayers(playerTargets.size());
    }

    public Set<String> forbiddenTools() {
        return forbiddenTools;
    }

    public boolean hasConstraints() {
        return !forbiddenTools.isEmpty() || !forbiddenCommands.isEmpty()
                || !protectedPlayers.isEmpty() || !protectedWorlds.isEmpty()
                || maxAffectedPlayers >= 0 || !alwaysConfirm.isEmpty();
    }

    public int constraintCount() {
        return forbiddenTools.size() + forbiddenCommands.size() + protectedPlayers.size()
                + protectedWorlds.size() + alwaysConfirm.size() + (maxAffectedPlayers >= 0 ? 1 : 0);
    }

    public record Decision(boolean denied, String rule, String reason) {

        private static final Decision ALLOWED = new Decision(false, null, null);

        public static Decision allowed() {
            return ALLOWED;
        }

        public static Decision denied(String rule, String reason) {
            return new Decision(true, rule, reason);
        }

        public boolean allowedResult() {
            return !denied;
        }

        public String modelMessage() {
            if (!denied) {
                return "";
            }
            return "DENIED BY OPERATOR POLICY (" + rule + "): " + reason
                    + ". Do not attempt this again; explain the refusal to the staff member.";
        }
    }
}
