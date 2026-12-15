package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class LuckPermsAdapter extends AbstractReflectiveAdapter {

    private static final String PROVIDER_CLASS = "net.luckperms.api.LuckPermsProvider";

    private volatile Object userManager;
    private volatile Method getUser;

    public LuckPermsAdapter() {
        super("LuckPerms");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.PERMISSION_LOOKUP);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object api = Reflect.callStatic(PROVIDER_CLASS, "get").orElse(null);
        if (api == null) {
            return missing("LuckPermsProvider.get()");
        }
        Object manager = Reflect.findMethod(api.getClass(), "getUserManager")
                .flatMap(method -> Reflect.invoke(method, api))
                .orElse(null);
        if (manager == null) {
            return missing("LuckPerms.getUserManager()");
        }
        Method lookup = require(manager.getClass(), "getUser", UUID.class).orElse(null);
        if (lookup == null) {
            return "";
        }
        this.userManager = manager;
        this.getUser = lookup;
        return "permission group lookup available";
    }

    @Override
    public void detach() {
        super.detach();
        userManager = null;
        getUser = null;
    }

    public Optional<String> primaryGroup(UUID playerId) {
        return user(playerId)
                .flatMap(user -> Reflect.findMethod(user.getClass(), "getPrimaryGroup")
                        .flatMap(method -> Reflect.invokeAs(String.class, method, user)));
    }

    public List<String> inheritedGroups(UUID playerId) {
        Optional<Object> maybeUser = user(playerId);
        if (maybeUser.isEmpty()) {
            return List.of();
        }
        Object user = maybeUser.get();

        List<String> groups = new ArrayList<>();
        primaryGroup(playerId).ifPresent(groups::add);

        Reflect.findMethod(user.getClass(), "getNodes")
                .flatMap(method -> Reflect.invoke(method, user))
                .filter(Iterable.class::isInstance)
                .ifPresent(nodes -> {
                    for (Object node : (Iterable<?>) nodes) {
                        String key = Reflect.findMethod(node.getClass(), "getKey")
                                .flatMap(method -> Reflect.invokeAs(String.class, method, node))
                                .orElse("");
                        if (key.startsWith("group.")) {
                            String name = key.substring("group.".length());
                            if (!groups.contains(name)) {
                                groups.add(name);
                            }
                        }
                    }
                });
        return groups;
    }

    public List<String> directNodes(UUID playerId) {
        Optional<Object> maybeUser = user(playerId);
        if (maybeUser.isEmpty()) {
            return List.of();
        }
        Object user = maybeUser.get();

        List<String> out = new ArrayList<>();
        Reflect.findMethod(user.getClass(), "getNodes")
                .flatMap(method -> Reflect.invoke(method, user))
                .filter(Iterable.class::isInstance)
                .ifPresent(nodes -> {
                    for (Object node : (Iterable<?>) nodes) {
                        String key = Reflect.findMethod(node.getClass(), "getKey")
                                .flatMap(method -> Reflect.invokeAs(String.class, method, node))
                                .orElse("");
                        boolean value = Reflect.findMethod(node.getClass(), "getValue")
                                .map(method -> Reflect.booleanResult(method, node, true))
                                .orElse(true);
                        if (!key.isEmpty() && !key.startsWith("group.")) {
                            out.add((value ? "" : "-") + key);
                        }
                    }
                });
        return out;
    }

    private Optional<Object> user(UUID playerId) {
        Method lookup = getUser;
        Object manager = userManager;
        if (lookup == null || manager == null || playerId == null || !isAvailable()) {
            return Optional.empty();
        }
        return Reflect.invoke(lookup, manager, playerId);
    }
}
