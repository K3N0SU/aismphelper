package io.github.k3n0su.aismp.behavior.baseline;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.behavior.stats.Ewma;
import io.github.k3n0su.aismp.behavior.stats.P2Quantile;
import io.github.k3n0su.aismp.behavior.stats.SlowReference;
import io.github.k3n0su.aismp.behavior.stats.Welford;
import io.github.k3n0su.aismp.util.AtomicFiles;
import io.github.k3n0su.aismp.util.Ids;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class BaselineStore {

    private static final int FORMAT_VERSION = 1;

    private final Path root;

    public BaselineStore(Path dataFolder) {
        this.root = dataFolder.resolve("baselines");
    }

    public Path root() {
        return root;
    }

    public Path fileFor(UUID playerId) {
        return root.resolve(Ids.shard(playerId)).resolve(playerId + ".json");
    }

    public PlayerBaseline load(UUID playerId) throws IOException {
        String json = AtomicFiles.readStringOrBackup(fileFor(playerId));
        if (json == null || json.isBlank()) {
            return null;
        }

        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("baseline for " + playerId + " is not valid JSON", e);
        }

        PlayerBaseline baseline = new PlayerBaseline(
                playerId,
                optString(root, "name"),
                optLong(root, "firstSeen", System.currentTimeMillis()),
                optLong(root, "lastSeen", System.currentTimeMillis()),
                optLong(root, "playtimeMs", 0),
                (int) optLong(root, "sessions", 0),
                optBoolean(root, "withheld", true));

        JsonObject metrics = root.getAsJsonObject("metrics");
        if (metrics != null) {
            for (String key : metrics.keySet()) {
                MetricId metric = parseMetric(key);
                if (metric == null) {
                    continue;
                }
                MetricBaseline restored = readMetric(metric, metrics.getAsJsonObject(key));
                if (restored != null) {
                    baseline.putMetric(metric, restored);
                }
            }
        }
        baseline.clearDirty();
        return baseline;
    }

    private static MetricId parseMetric(String name) {
        try {
            return MetricId.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static MetricBaseline readMetric(MetricId metric, JsonObject json) {
        if (json == null) {
            return null;
        }
        Welford lifetime = new Welford(
                optLong(json, "n", 0),
                optDouble(json, "mean", 0),
                optDouble(json, "m2", 0),
                optDouble(json, "min", 0),
                optDouble(json, "max", 0));

        Ewma recent = new Ewma(MetricBaseline.RECENT_HALF_LIFE,
                optDouble(json, "recent", 0),
                optLong(json, "recentN", 0));

        SlowReference reference = new SlowReference(SlowReference.DEFAULT_HALF_LIFE,
                optDouble(json, "refMean", 0),
                optDouble(json, "refVar", 0),
                optLong(json, "refN", 0));

        P2Quantile median = readQuantile(json.getAsJsonObject("median"));
        return new MetricBaseline(metric, lifetime, recent, reference, median);
    }

    private static P2Quantile readQuantile(JsonObject json) {
        if (json == null) {
            return new P2Quantile(0.5);
        }
        double[] heights = readDoubleArray(json, "heights");
        double[] positions = readDoubleArray(json, "positions");
        double[] desired = readDoubleArray(json, "desired");

        if (heights == null || positions == null || desired == null) {
            return new P2Quantile(0.5);
        }
        return P2Quantile.restore(new P2Quantile.Snapshot(
                optDouble(json, "target", 0.5), optLong(json, "n", 0),
                heights, positions, desired));
    }

    private static double[] readDoubleArray(JsonObject json, String key) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonArray()) {
            return null;
        }
        JsonArray array = element.getAsJsonArray();
        if (array.size() != 5) {
            return null;
        }
        double[] out = new double[5];
        for (int i = 0; i < 5; i++) {
            try {
                out[i] = array.get(i).getAsDouble();
            } catch (RuntimeException e) {
                return null;
            }
        }
        return out;
    }

    public void save(PlayerBaseline baseline) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("version", FORMAT_VERSION);
        root.addProperty("uuid", baseline.playerId().toString());
        root.addProperty("name", baseline.lastKnownName());
        root.addProperty("firstSeen", baseline.firstSeenEpochMs());
        root.addProperty("lastSeen", baseline.lastSeenEpochMs());
        root.addProperty("playtimeMs", baseline.totalPlaytimeMs());
        root.addProperty("sessions", baseline.sessionCount());
        root.addProperty("withheld", baseline.isWithheld());

        JsonObject metrics = new JsonObject();
        baseline.metrics().forEach((metric, metricBaseline) ->
                metrics.add(metric.name(), writeMetric(metricBaseline)));
        root.add("metrics", metrics);

        AtomicFiles.writeString(fileFor(baseline.playerId()), root.toString());
        baseline.clearDirty();
    }

    private static JsonObject writeMetric(MetricBaseline baseline) {
        JsonObject json = new JsonObject();
        Welford lifetime = baseline.lifetime();
        json.addProperty("n", lifetime.count());
        json.addProperty("mean", lifetime.mean());
        json.addProperty("m2", lifetime.sumSquaredDeltas());
        json.addProperty("min", lifetime.min());
        json.addProperty("max", lifetime.max());

        json.addProperty("recent", baseline.recent().value());
        json.addProperty("recentN", baseline.recent().count());

        SlowReference reference = baseline.reference();
        json.addProperty("refMean", reference.mean());
        json.addProperty("refVar", reference.variance());
        json.addProperty("refN", reference.count());

        P2Quantile.Snapshot snapshot = baseline.median().snapshot();
        JsonObject median = new JsonObject();
        median.addProperty("target", snapshot.target());
        median.addProperty("n", snapshot.count());
        median.add("heights", toArray(snapshot.heights()));
        median.add("positions", toArray(snapshot.positions()));
        median.add("desired", toArray(snapshot.desired()));
        json.add("median", median);

        return json;
    }

    private static JsonArray toArray(double[] values) {
        JsonArray array = new JsonArray(values.length);
        for (double value : values) {
            array.add(value);
        }
        return array;
    }

    public boolean delete(UUID playerId) throws IOException {
        return AtomicFiles.deleteWithCompanions(fileFor(playerId));
    }

    public int countStored() {
        if (!Files.isDirectory(root)) {
            return 0;
        }
        try (var shards = Files.list(root)) {
            int total = 0;
            for (Path shard : shards.toList()) {
                if (!Files.isDirectory(shard)) {
                    continue;
                }
                try (var files = Files.list(shard)) {
                    total += (int) files.filter(path -> path.toString().endsWith(".json")).count();
                }
            }
            return total;
        } catch (IOException e) {
            return -1;
        }
    }

    private static String optString(JsonObject json, String key) {
        JsonElement element = json.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static long optLong(JsonObject json, String key, long fallback) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return element.getAsLong();
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double optDouble(JsonObject json, String key, double fallback) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return element.getAsDouble();
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean optBoolean(JsonObject json, String key, boolean fallback) {
        JsonElement element = json.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsBoolean() : fallback;
    }
}
