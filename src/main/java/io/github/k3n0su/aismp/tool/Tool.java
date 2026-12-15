package io.github.k3n0su.aismp.tool;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.security.PermissionTier;

import java.util.List;

public interface Tool {

    String name();

    String description();

    RiskLevel risk();

    default PermissionTier requiredTier() {
        return risk().minimumTier();
    }

    default boolean requiresMainThread() {
        return true;
    }

    JsonSchema parameterSchema();

    ActionResult execute(ToolContext context) throws ToolException;

    default List<String> keywords() {
        return List.of();
    }

    default List<String> examples() {
        return List.of();
    }

    default boolean isAvailable() {
        return true;
    }

    default String toCatalogueLine() {
        StringBuilder sb = new StringBuilder(name());
        JsonSchema schema = parameterSchema();
        if (schema == null) {
            sb.append("()");
        }
        sb.append(": ").append(description());
        if (risk().requiresConfirmation()) {
            sb.append(" [").append(risk().label()).append(", needs confirmation]");
        }
        return sb.toString();
    }
}
