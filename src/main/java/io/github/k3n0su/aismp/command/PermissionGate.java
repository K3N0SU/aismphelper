package io.github.k3n0su.aismp.command;

import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.TierResolver;

import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

public final class PermissionGate {

    private PermissionGate() {
    }

    public static boolean allows(Predicate<String> holder, SubCommand sub) {
        PermissionTier tier = TierResolver.resolve(holder);
        return tier.satisfies(sub.requiredTier()) && holder.test(sub.permission());
    }

    public static List<SubCommand> visible(Predicate<String> holder, Collection<SubCommand> all) {
        return all.stream().filter(sub -> allows(holder, sub)).toList();
    }

    public static List<String> visibleNames(Predicate<String> holder, Collection<SubCommand> all) {
        return visible(holder, all).stream().map(SubCommand::name).toList();
    }
}
