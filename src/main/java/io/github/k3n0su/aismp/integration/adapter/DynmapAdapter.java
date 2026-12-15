package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class DynmapAdapter extends AbstractReflectiveAdapter {

    private final Supplier<String> mapUrl;

    public DynmapAdapter(Supplier<String> mapUrl) {
        super("dynmap");
        this.mapUrl = mapUrl;
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.MAP_LINK);
    }

    @Override
    protected String bind(Plugin plugin) {
        if (baseUrl().isEmpty()) {
            return missing("integrations.map-url to be set in config.yml "
                    + "(Dynmap's public address cannot be detected from inside the server)");
        }
        return "map links available at " + baseUrl();
    }

    public Optional<String> linkTo(Location location) {
        if (!isAvailable() || location == null || location.getWorld() == null) {
            return Optional.empty();
        }
        String base = baseUrl();
        if (base.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(String.format(Locale.ROOT,
                "%s/?worldname=%s&mapname=surface&zoom=5&x=%d&y=%d&z=%d",
                base, encode(location.getWorld().getName()),
                location.getBlockX(), location.getBlockY(), location.getBlockZ()));
    }

    private String baseUrl() {
        String url = mapUrl.get();
        return url == null ? "" : url.strip();
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
