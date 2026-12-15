package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public final class SparkAdapter extends AbstractReflectiveAdapter {

    private static final String PROVIDER_CLASS = "me.lucko.spark.api.SparkProvider";

    private volatile Object spark;
    private volatile Method tps;
    private volatile Method mspt;

    public SparkAdapter() {
        super("spark");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.PROFILING);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object api = Reflect.callStatic(PROVIDER_CLASS, "get").orElse(null);
        if (api == null) {
            return missing("SparkProvider.get() (the spark API module may not be present)");
        }
        Method tpsMethod = require(api.getClass(), "tps").orElse(null);
        if (tpsMethod == null) {
            return "";
        }
        Method msptMethod = require(api.getClass(), "mspt").orElse(null);
        if (msptMethod == null) {
            return "";
        }
        this.spark = api;
        this.tps = tpsMethod;
        this.mspt = msptMethod;
        return "detailed TPS and tick-duration statistics available";
    }

    @Override
    public void detach() {
        super.detach();
        spark = null;
        tps = null;
        mspt = null;
    }

    public List<String> tickDurations() {
        Object api = spark;
        Method method = mspt;
        if (api == null || method == null || !isAvailable()) {
            return List.of();
        }
        Object statistic = Reflect.invoke(method, api).orElse(null);
        if (statistic == null) {
            return List.of();
        }

        List<String> lines = new ArrayList<>();
        aggregate(statistic, "mean").ifPresent(value ->
                lines.add(String.format(Locale.ROOT, "mean tick %.1fms", value)));
        aggregate(statistic, "percentile95th").ifPresent(value ->
                lines.add(String.format(Locale.ROOT, "95th percentile tick %.1fms "
                        + "(this is what players feel)", value)));
        aggregate(statistic, "max").ifPresent(value ->
                lines.add(String.format(Locale.ROOT, "worst tick %.1fms", value)));
        return lines;
    }

    public List<String> ticksPerSecond() {
        Object api = spark;
        Method method = tps;
        if (api == null || method == null || !isAvailable()) {
            return List.of();
        }
        Object statistic = Reflect.invoke(method, api).orElse(null);
        if (statistic == null) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        aggregate(statistic, "mean").ifPresent(value ->
                lines.add(String.format(Locale.ROOT, "mean TPS %.2f", value)));
        aggregate(statistic, "min").ifPresent(value ->
                lines.add(String.format(Locale.ROOT, "lowest TPS %.2f", value)));
        return lines;
    }

    private static Optional<Double> aggregate(Object statistic, String name) {
        return Reflect.findMethod(statistic.getClass(), name)
                .flatMap(method -> Reflect.invoke(method, statistic))
                .filter(Number.class::isInstance)
                .map(value -> ((Number) value).doubleValue())
                .filter(Double::isFinite);
    }
}
