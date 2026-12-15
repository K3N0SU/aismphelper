package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;

public final class GeyserAdapter extends AbstractReflectiveAdapter {

    private static final String API_CLASS = "org.geysermc.geyser.api.GeyserApi";

    private volatile Object api;
    private volatile Method isBedrockPlayer;

    public GeyserAdapter() {
        super("Geyser-Spigot");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.BEDROCK_DETECTION);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object instance = Reflect.callStatic(API_CLASS, "api").orElse(null);
        if (instance == null) {
            return missing("GeyserApi.api()");
        }
        Method method = requireByArity(instance.getClass(), "isBedrockPlayer", 1).orElse(null);
        if (method == null) {
            return "";
        }
        this.api = instance;
        this.isBedrockPlayer = method;
        return "Bedrock player detection available";
    }

    @Override
    public void detach() {
        super.detach();
        api = null;
        isBedrockPlayer = null;
    }

    public boolean isBedrockPlayer(UUID playerId) {
        Method method = isBedrockPlayer;
        Object instance = api;
        if (method == null || instance == null || !isAvailable()) {
            return false;
        }
        return Reflect.booleanResult(method, instance, false, playerId);
    }
}
