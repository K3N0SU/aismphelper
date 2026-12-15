package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.IntegrationAdapter;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Optional;

public abstract class AbstractReflectiveAdapter implements IntegrationAdapter {

    private final String pluginName;

    private volatile String unavailableReason = "not attached yet";

    private volatile boolean attached;

    protected AbstractReflectiveAdapter(String pluginName) {
        this.pluginName = pluginName;
    }

    @Override
    public final String pluginName() {
        return pluginName;
    }

    @Override
    public final String attach() {
        detach();

        Plugin plugin = Bukkit.getPluginManager().getPlugin(pluginName);
        if (plugin == null) {
            unavailableReason = "not installed";
            return pluginName + ": not installed";
        }
        if (!plugin.isEnabled()) {
            unavailableReason = "installed but not enabled";
            return pluginName + ": installed but not enabled";
        }

        unavailableReason = "";
        String result;
        try {
            result = bind(plugin);
        } catch (RuntimeException | LinkageError e) {
            unavailableReason = "threw while binding: " + e;
            return pluginName + ": failed to bind, " + e;
        }

        if (unavailableReason.isEmpty()) {
            attached = true;
            return pluginName + ": " + result;
        }
        return pluginName + ": " + unavailableReason;
    }

    protected abstract String bind(Plugin plugin);

    @Override
    public void detach() {
        attached = false;
        unavailableReason = "not attached";
    }

    @Override
    public final boolean isAvailable() {
        if (!attached) {
            return false;
        }
        Plugin plugin = Bukkit.getPluginManager().getPlugin(pluginName);
        return plugin != null && plugin.isEnabled();
    }

    @Override
    public final String unavailableReason() {
        if (attached && !isAvailable()) {
            return "was enabled but has since been disabled";
        }
        return unavailableReason;
    }

    protected final <T> Optional<T> signatureMissing(String signature) {
        if (unavailableReason.isEmpty()) {
            unavailableReason = "API mismatch: expected " + signature
                    + ", which this version does not have";
        }
        return Optional.empty();
    }

    protected final String missing(String signature) {
        signatureMissing(signature);
        return "";
    }

    protected final Optional<Method> require(Class<?> owner, String name, Class<?>... parameters) {
        Optional<Method> method = Reflect.findMethod(owner, name, parameters);
        if (method.isEmpty()) {
            return signatureMissing(describe(owner, name, parameters.length));
        }
        return method;
    }

    protected final Optional<Method> requireByArity(Class<?> owner, String name, int arity) {
        Optional<Method> method = Reflect.findMethodByArity(owner, name, arity);
        if (method.isEmpty()) {
            return signatureMissing(describe(owner, name, arity));
        }
        return method;
    }

    protected final Optional<Class<?>> requireClass(String className) {
        Optional<Class<?>> type = Reflect.findClass(className);
        return type.isEmpty() ? signatureMissing("class " + className) : type;
    }

    private static String describe(Class<?> owner, String name, int arity) {
        return (owner == null ? "?" : owner.getSimpleName()) + "." + name + "/" + arity;
    }

}
