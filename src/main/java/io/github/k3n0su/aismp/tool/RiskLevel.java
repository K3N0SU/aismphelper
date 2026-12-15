package io.github.k3n0su.aismp.tool;

import io.github.k3n0su.aismp.security.PermissionTier;

public enum RiskLevel {

    READ_ONLY,

    PLUGIN_DATA,

    LOW,

    MEDIUM,

    HIGH,

    DESTRUCTIVE;

    public boolean requiresConfirmation() {
        return this == HIGH || this == DESTRUCTIVE;
    }

    public boolean confirmationIsMandatory() {
        return this == DESTRUCTIVE;
    }

    public boolean mutates() {
        return this != READ_ONLY;
    }

    public boolean affectsServerState() {
        return this != READ_ONLY && this != PLUGIN_DATA;
    }

    public PermissionTier minimumTier() {
        return switch (this) {
            case READ_ONLY, PLUGIN_DATA -> PermissionTier.MOD;
            case LOW, MEDIUM, HIGH -> PermissionTier.ADMIN;
            case DESTRUCTIVE -> PermissionTier.OWNER;
        };
    }

    public String label() {
        return switch (this) {
            case READ_ONLY -> "read-only";
            case PLUGIN_DATA -> "note-taking";
            case LOW -> "low risk";
            case MEDIUM -> "medium risk";
            case HIGH -> "high risk";
            case DESTRUCTIVE -> "DESTRUCTIVE";
        };
    }
}
