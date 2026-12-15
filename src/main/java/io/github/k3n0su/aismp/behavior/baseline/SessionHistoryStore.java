package io.github.k3n0su.aismp.behavior.baseline;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.k3n0su.aismp.behavior.MetricId;
import io.github.k3n0su.aismp.util.AtomicFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class SessionHistoryStore {

    public static final int MAX_SESSIONS = 40;

    private static final String DIRECTORY = "sessions";

    private final Path root;

    public SessionHistoryStore(Path dataFolder) {
        this.root = dataFolder.resolve(DIRECTORY);
    }

    public Path root() {
        return root;
    }

    public Path fileFor(UUID playerId) {
        String id = playerId.toString();
        return root.resolve(id.substring(0, 2)).resolve(id + ".json");
    }

    public List<SessionRecord> load(UUID playerId) {
        Path file = fileFor(playerId);
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            JsonArray array = com.google.gson.JsonParser.parseString(json).getAsJsonArray();

            List<SessionRecord> records = new ArrayList<>(array.size());
            for (var element : array) {
                fromJson(element.getAsJsonObject()).ifPresent(records::add);
            }
            records.sort(java.util.Comparator.comparingLong(SessionRecord::startEpochMs));
            return records;
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    public List<SessionRecord> append(UUID playerId, SessionRecord record) throws IOException {
        List<SessionRecord> history = new ArrayList<>(load(playerId));
        history.add(record);

        while (history.size() > MAX_SESSIONS) {
            history.remove(0);
        }

        JsonArray array = new JsonArray();
        for (SessionRecord entry : history) {
            array.add(toJson(entry));
        }

        Path file = fileFor(playerId);
        Files.createDirectories(file.getParent());
        AtomicFiles.writeString(file, array.toString());
        return history;
    }

    public boolean delete(UUID playerId) {
        try {
            return Files.deleteIfExists(fileFor(playerId));
        } catch (IOException e) {
            return false;
        }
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
            return 0;
        }
    }

    private static JsonObject toJson(SessionRecord record) {
        JsonObject root = new JsonObject();
        root.addProperty("start", record.startEpochMs());
        root.addProperty("end", record.endEpochMs());
        root.addProperty("duration", record.durationMs());
        root.addProperty("peak", record.peakConfidence());
        root.addProperty("flagged", record.wasFlagged());
        root.addProperty("laggy", record.laggyFraction());

        JsonObject metrics = new JsonObject();
        record.metricMeans().forEach((metric, value) ->
                metrics.addProperty(metric.name().toLowerCase(Locale.ROOT), value));
        root.add("metrics", metrics);
        return root;
    }

    private static java.util.Optional<SessionRecord> fromJson(JsonObject json) {
        try {
            Map<MetricId, Double> metrics = new EnumMap<>(MetricId.class);
            if (json.has("metrics") && json.get("metrics").isJsonObject()) {
                for (var entry : json.getAsJsonObject("metrics").entrySet()) {
                    parseMetric(entry.getKey()).ifPresent(metric ->
                            metrics.put(metric, entry.getValue().getAsDouble()));
                }
            }
            return java.util.Optional.of(new SessionRecord(
                    json.get("start").getAsLong(),
                    json.get("end").getAsLong(),
                    json.get("duration").getAsLong(),
                    metrics,
                    json.has("peak") ? json.get("peak").getAsDouble() : 0.0,
                    json.has("flagged") && json.get("flagged").getAsBoolean(),
                    json.has("laggy") ? json.get("laggy").getAsDouble() : 0.0));
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    private static java.util.Optional<MetricId> parseMetric(String name) {
        try {
            return java.util.Optional.of(MetricId.valueOf(name.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty();
        }
    }
}
