package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class WorldGuardAdapter extends AbstractReflectiveAdapter {

    private static final String WORLDGUARD_CLASS = "com.sk89q.worldguard.WorldGuard";
    private static final String BUKKIT_ADAPTER_CLASS = "com.sk89q.worldedit.bukkit.BukkitAdapter";

    private volatile Object query;
    private volatile Method getApplicableRegions;
    private volatile Method adaptLocation;

    public WorldGuardAdapter() {
        super("WorldGuard");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.REGION_LOOKUP);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object worldGuard = Reflect.callStatic(WORLDGUARD_CLASS, "getInstance").orElse(null);
        if (worldGuard == null) {
            return missing("WorldGuard.getInstance()");
        }
        Object platform = Reflect.findMethod(worldGuard.getClass(), "getPlatform")
                .flatMap(method -> Reflect.invoke(method, worldGuard))
                .orElse(null);
        if (platform == null) {
            return missing("WorldGuard.getPlatform()");
        }
        Object container = Reflect.findMethod(platform.getClass(), "getRegionContainer")
                .flatMap(method -> Reflect.invoke(method, platform))
                .orElse(null);
        if (container == null) {
            return missing("WorldGuardPlatform.getRegionContainer()");
        }
        Object regionQuery = Reflect.findMethod(container.getClass(), "createQuery")
                .flatMap(method -> Reflect.invoke(method, container))
                .orElse(null);
        if (regionQuery == null) {
            return missing("RegionContainer.createQuery()");
        }

        Method regions = requireByArity(regionQuery.getClass(), "getApplicableRegions", 1)
                .orElse(null);
        if (regions == null) {
            return "";
        }
        Method adapt = Reflect.findClass(BUKKIT_ADAPTER_CLASS)
                .flatMap(type -> Reflect.findMethod(type, "adapt", Location.class))
                .orElse(null);
        if (adapt == null) {
            return missing("BukkitAdapter.adapt(org.bukkit.Location)");
        }

        this.query = regionQuery;
        this.getApplicableRegions = regions;
        this.adaptLocation = adapt;
        return "region lookup available";
    }

    @Override
    public void detach() {
        super.detach();
        query = null;
        getApplicableRegions = null;
        adaptLocation = null;
    }

    public List<String> regionsAt(Location location) {
        Object regionQuery = query;
        Method regions = getApplicableRegions;
        Method adapt = adaptLocation;
        if (regionQuery == null || regions == null || adapt == null || location == null
                || !isAvailable()) {
            return List.of();
        }

        Object worldEditLocation = Reflect.invoke(adapt, null, location).orElse(null);
        if (worldEditLocation == null) {
            return List.of();
        }

        Object set = Reflect.invoke(regions, regionQuery, worldEditLocation).orElse(null);
        if (set == null) {
            return List.of();
        }

        if (!(set instanceof Iterable<?> iterable)) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        for (Object region : iterable) {
            Reflect.findMethod(region.getClass(), "getId")
                    .flatMap(method -> Reflect.invokeAs(String.class, method, region))
                    .ifPresent(ids::add);
        }
        return ids;
    }

    public Optional<String> describeProtection(Location location) {
        if (!isAvailable()) {
            return Optional.empty();
        }
        List<String> regions = regionsAt(location);
        return Optional.of(regions.isEmpty()
                ? "not inside any WorldGuard region"
                : "inside WorldGuard region(s): " + String.join(", ", regions));
    }
}
