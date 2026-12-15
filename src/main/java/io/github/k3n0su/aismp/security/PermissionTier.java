package io.github.k3n0su.aismp.security;

public enum PermissionTier {

    NONE("", 0),

    MOD("aismp.mod", 1),

    ADMIN("aismp.admin", 2),

    OWNER("aismp.owner", 3);

    private final String node;
    private final int rank;

    PermissionTier(String node, int rank) {
        this.node = node;
        this.rank = rank;
    }

    public String node() {
        return node;
    }

    public int rank() {
        return rank;
    }

    public boolean satisfies(PermissionTier required) {
        return this.rank >= required.rank;
    }

    public boolean hasAccess() {
        return rank > NONE.rank;
    }

    public String label() {
        return switch (this) {
            case NONE -> "no access";
            case MOD -> "moderator";
            case ADMIN -> "administrator";
            case OWNER -> "owner";
        };
    }
}
