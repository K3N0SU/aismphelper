package io.github.k3n0su.aismp.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TierResolverTest {

    private static Predicate<String> holding(String... nodes) {
        Set<String> held = Set.of(nodes);
        return held::contains;
    }

    @Test
    @DisplayName("no nodes means no access")
    void noNodesMeansNone() {
        assertEquals(PermissionTier.NONE, TierResolver.resolve(holding()));
        assertFalse(TierResolver.resolve(holding()).hasAccess());
    }

    @Test
    @DisplayName("each node resolves to its own tier")
    void eachNodeResolves() {
        assertEquals(PermissionTier.MOD, TierResolver.resolve(holding("aismp.mod")));
        assertEquals(PermissionTier.ADMIN, TierResolver.resolve(holding("aismp.admin")));
        assertEquals(PermissionTier.OWNER, TierResolver.resolve(holding("aismp.owner")));
    }

    @Test
    @DisplayName("the highest held node wins, not the first one checked")
    void highestNodeWins() {
        assertEquals(PermissionTier.OWNER,
                TierResolver.resolve(holding("aismp.mod", "aismp.admin", "aismp.owner")));
        assertEquals(PermissionTier.ADMIN,
                TierResolver.resolve(holding("aismp.mod", "aismp.admin")));
    }

    @Test
    @DisplayName("an unrelated node grants nothing")
    void unrelatedNodesGrantNothing() {
        assertEquals(PermissionTier.NONE,
                TierResolver.resolve(holding("essentials.tp", "aismp.status", "aismp")));
    }

    @Test
    @DisplayName("a wildcard-style holder that grants everything resolves to owner")
    void permissiveHolderResolvesToOwner() {
        assertEquals(PermissionTier.OWNER, TierResolver.resolve(node -> true));
    }

    @Test
    @DisplayName("tier ranks are strictly ordered")
    void ranksAreOrdered() {
        assertTrue(PermissionTier.NONE.rank() < PermissionTier.MOD.rank());
        assertTrue(PermissionTier.MOD.rank() < PermissionTier.ADMIN.rank());
        assertTrue(PermissionTier.ADMIN.rank() < PermissionTier.OWNER.rank());
    }

    @Test
    @DisplayName("satisfies() is reflexive and upward-closed")
    void satisfiesIsUpwardClosed() {
        for (PermissionTier tier : PermissionTier.values()) {
            assertTrue(tier.satisfies(tier), tier + " should satisfy itself");
            assertTrue(tier.satisfies(PermissionTier.NONE),
                    tier + " should satisfy a NONE requirement");
        }

        assertTrue(PermissionTier.OWNER.satisfies(PermissionTier.ADMIN));
        assertTrue(PermissionTier.OWNER.satisfies(PermissionTier.MOD));
        assertTrue(PermissionTier.ADMIN.satisfies(PermissionTier.MOD));
    }

    @Test
    @DisplayName("satisfies() never grants upward")
    void satisfiesNeverGrantsUpward() {
        assertFalse(PermissionTier.MOD.satisfies(PermissionTier.ADMIN));
        assertFalse(PermissionTier.MOD.satisfies(PermissionTier.OWNER));
        assertFalse(PermissionTier.ADMIN.satisfies(PermissionTier.OWNER));
        assertFalse(PermissionTier.NONE.satisfies(PermissionTier.MOD));
        assertFalse(PermissionTier.NONE.satisfies(PermissionTier.ADMIN));
        assertFalse(PermissionTier.NONE.satisfies(PermissionTier.OWNER));
    }

    @Test
    @DisplayName("only NONE lacks access")
    void accessMatchesTier() {
        assertFalse(PermissionTier.NONE.hasAccess());
        assertTrue(PermissionTier.MOD.hasAccess());
        assertTrue(PermissionTier.ADMIN.hasAccess());
        assertTrue(PermissionTier.OWNER.hasAccess());
    }

    @Test
    @DisplayName("every tier has a distinct human-readable label")
    void labelsAreDistinct() {
        Set<String> labels = Set.of(
                PermissionTier.NONE.label(),
                PermissionTier.MOD.label(),
                PermissionTier.ADMIN.label(),
                PermissionTier.OWNER.label());
        assertEquals(4, labels.size(), "labels must be distinct for the audit log to be readable");
    }

    @Test
    @DisplayName("the NONE tier has no permission node to accidentally grant")
    void noneHasNoNode() {
        assertEquals("", PermissionTier.NONE.node());
        assertFalse(PermissionTier.MOD.node().isEmpty());
        assertFalse(PermissionTier.ADMIN.node().isEmpty());
        assertFalse(PermissionTier.OWNER.node().isEmpty());
    }
}
