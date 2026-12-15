package io.github.k3n0su.aismp.tool;

import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.PolicyEngine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class ToolRegistry {

    private final Map<String, Tool> byName = new LinkedHashMap<>();

    public ToolRegistry register(Tool tool) {
        String name = tool.name();
        if (!name.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("tool name '" + name
                    + "' must be lower-case with underscores, e.g. world_time");
        }
        if (byName.containsKey(name)) {
            throw new IllegalStateException("duplicate tool name: " + name);
        }
        if (tool.description().isBlank()) {
            throw new IllegalArgumentException("tool '" + name + "' has no description");
        }
        byName.put(name, tool);
        return this;
    }

    public ToolRegistry registerAll(Collection<Tool> tools) {
        tools.forEach(this::register);
        return this;
    }

    public List<Tool> all() {
        return List.copyOf(byName.values());
    }

    public Optional<Tool> find(String name) {
        return name == null
                ? Optional.empty()
                : Optional.ofNullable(byName.get(name.toLowerCase(Locale.ROOT)));
    }

    public int size() {
        return byName.size();
    }

    public List<Tool> availableFor(PermissionTier tier, PolicyEngine policy) {
        List<Tool> out = new ArrayList<>();
        for (Tool tool : byName.values()) {
            if (!tier.satisfies(tool.requiredTier())) {
                continue;
            }
            if (policy.isToolForbidden(tool.name())) {
                continue;
            }
            if (!tool.isAvailable()) {
                continue;
            }
            out.add(tool);
        }
        return out;
    }

    public List<String> availableNamesFor(PermissionTier tier, PolicyEngine policy) {
        List<String> names = availableFor(tier, policy).stream().map(Tool::name).toList();
        if (names.isEmpty()) {
            throw new IllegalStateException(
                    "no tools are available to the " + tier.label() + " tier; "
                            + "check the permission tree and directives.hard-constraints.forbidden-tools");
        }
        return names;
    }

    public List<Tool> readOnlyFor(PermissionTier tier, PolicyEngine policy) {
        return availableFor(tier, policy).stream()
                .filter(tool -> tool.risk() == RiskLevel.READ_ONLY)
                .toList();
    }

    public Map<RiskLevel, Integer> countByRisk() {
        Map<RiskLevel, Integer> counts = new LinkedHashMap<>();
        for (RiskLevel level : RiskLevel.values()) {
            counts.put(level, 0);
        }
        for (Tool tool : byName.values()) {
            counts.merge(tool.risk(), 1, Integer::sum);
        }
        return counts;
    }
}
