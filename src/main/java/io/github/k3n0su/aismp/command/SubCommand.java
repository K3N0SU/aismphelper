package io.github.k3n0su.aismp.command;

import io.github.k3n0su.aismp.security.PermissionTier;

import java.util.List;

public interface SubCommand {

    String name();

    default List<String> aliases() {
        return List.of();
    }

    String permission();

    PermissionTier requiredTier();

    String description();

    String usage();

    default int fixedArity() {
        return 0;
    }

    default boolean greedyTail() {
        return false;
    }

    void execute(CommandContext ctx);

    default List<String> complete(CommandContext ctx) {
        return List.of();
    }

    default boolean matches(String name) {
        if (name().equalsIgnoreCase(name)) {
            return true;
        }
        for (String alias : aliases()) {
            if (alias.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
