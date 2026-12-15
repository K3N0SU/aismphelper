package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Set;

public final class CitizensAdapter extends AbstractReflectiveAdapter {

    private static final String API_CLASS = "net.citizensnpcs.api.CitizensAPI";

    private volatile Object registry;
    private volatile Method isNpc;

    public CitizensAdapter() {
        super("Citizens");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.NPC_DETECTION);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object npcRegistry = Reflect.callStatic(API_CLASS, "getNPCRegistry").orElse(null);
        if (npcRegistry == null) {
            return missing("CitizensAPI.getNPCRegistry()");
        }
        Method method = requireByArity(npcRegistry.getClass(), "isNPC", 1).orElse(null);
        if (method == null) {
            return "";
        }
        this.registry = npcRegistry;
        this.isNpc = method;
        return "NPC detection available, so NPCs are excluded from behavioural profiling";
    }

    @Override
    public void detach() {
        super.detach();
        registry = null;
        isNpc = null;
    }

    public boolean isNpc(Entity entity) {
        if (entity == null) {
            return false;
        }
        Method method = isNpc;
        Object npcRegistry = registry;
        if (method != null && npcRegistry != null && isAvailable()) {
            return Reflect.booleanResult(method, npcRegistry, hasNpcMetadata(entity), entity);
        }
        return hasNpcMetadata(entity);
    }

    private static boolean hasNpcMetadata(Entity entity) {
        try {
            return entity.hasMetadata("NPC");
        } catch (RuntimeException e) {
            return false;
        }
    }
}
