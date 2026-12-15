package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Set;

public final class PlaceholderApiAdapter extends AbstractReflectiveAdapter {

    private static final String API_CLASS = "me.clip.placeholderapi.PlaceholderAPI";

    private volatile Method setPlaceholders;

    public PlaceholderApiAdapter() {
        super("PlaceholderAPI");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.PLACEHOLDER_RESOLUTION);
    }

    @Override
    protected String bind(Plugin plugin) {
        Class<?> api = requireClass(API_CLASS).orElse(null);
        if (api == null) {
            return "";
        }
        Method method = require(api, "setPlaceholders", OfflinePlayer.class, String.class)
                .orElse(null);
        if (method == null) {
            return "";
        }
        this.setPlaceholders = method;
        return "placeholder resolution available";
    }

    @Override
    public void detach() {
        super.detach();
        setPlaceholders = null;
    }

    public String resolve(OfflinePlayer player, String text) {
        Method method = setPlaceholders;
        if (method == null || text == null || text.isEmpty() || !isAvailable()) {
            return text == null ? "" : text;
        }
        return Reflect.invokeAs(String.class, method, null, player, text).orElse(text);
    }

    public static boolean containsPlaceholder(String text) {
        if (text == null) {
            return false;
        }
        int first = text.indexOf('%');
        return first >= 0 && text.indexOf('%', first + 1) > first;
    }
}
