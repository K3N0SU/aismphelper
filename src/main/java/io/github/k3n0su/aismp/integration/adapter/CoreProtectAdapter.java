package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class CoreProtectAdapter extends AbstractReflectiveAdapter {

    private static final int MAX_RESULTS = 12;

    private volatile Object api;
    private volatile Method blockLookup;
    private volatile Method parseResult;

    public CoreProtectAdapter() {
        super("CoreProtect");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.BLOCK_HISTORY);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object coreProtectApi = Reflect.findMethod(plugin.getClass(), "getAPI")
                .flatMap(method -> Reflect.invoke(method, plugin))
                .orElse(null);
        if (coreProtectApi == null) {
            return missing("CoreProtect.getAPI()");
        }

        boolean ready = Reflect.findMethod(coreProtectApi.getClass(), "isEnabled")
                .map(method -> Reflect.booleanResult(method, coreProtectApi, true))
                .orElse(true);
        if (!ready) {
            return missing("CoreProtectAPI to report itself enabled (its database may still be starting)");
        }

        Method lookup = requireByArity(coreProtectApi.getClass(), "blockLookup", 2).orElse(null);
        if (lookup == null) {
            return "";
        }
        Method parse = requireByArity(coreProtectApi.getClass(), "parseResult", 1).orElse(null);
        if (parse == null) {
            return "";
        }

        this.api = coreProtectApi;
        this.blockLookup = lookup;
        this.parseResult = parse;
        return "block history lookup available";
    }

    @Override
    public void detach() {
        super.detach();
        api = null;
        blockLookup = null;
        parseResult = null;
    }

    public List<String> lookup(Block block, int seconds) {
        if (Bukkit.isPrimaryThread()) {
            return List.of("Block history could not be read: the lookup was requested on the server's "
                    + "main thread, where a database query would freeze the game. This is a bug; "
                    + "please report it.");
        }
        Object coreProtectApi = api;
        Method lookup = blockLookup;
        Method parse = parseResult;
        if (coreProtectApi == null || lookup == null || parse == null || block == null
                || !isAvailable()) {
            return List.of();
        }

        Object raw = Reflect.invoke(lookup, coreProtectApi, block, Math.max(1, seconds)).orElse(null);
        if (!(raw instanceof List<?> results)) {
            return List.of();
        }
        if (results.isEmpty()) {
            return List.of("No recorded changes to this block in the last " + seconds + " seconds.");
        }

        List<String> lines = new ArrayList<>();
        for (Object result : results) {
            if (lines.size() >= MAX_RESULTS) {
                lines.add("... and " + (results.size() - MAX_RESULTS) + " older change(s).");
                break;
            }
            Object parsed = Reflect.invoke(parse, coreProtectApi, result).orElse(null);
            if (parsed == null) {
                continue;
            }
            String player = string(parsed, "getPlayer", "unknown");
            String action = string(parsed, "getActionString", "changed");
            String type = string(parsed, "getType", "");
            boolean rolledBack = Reflect.findMethod(parsed.getClass(), "isRolledBack")
                    .map(method -> Reflect.booleanResult(method, parsed, false))
                    .orElse(false);

            lines.add(player + " " + action + (type.isEmpty() ? "" : " " + type.toLowerCase())
                    + (rolledBack ? " (since rolled back)" : ""));
        }
        return lines;
    }

    private static String string(Object target, String methodName, String fallback) {
        return Reflect.findMethod(target.getClass(), methodName)
                .flatMap(method -> Reflect.invokeAs(String.class, method, target))
                .filter(value -> !value.isBlank())
                .orElse(fallback);
    }
}
