package io.github.k3n0su.aismp.memory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.util.AtomicFiles;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class MemoryStore {

    private final Path file;

    public MemoryStore(Path dataFolder) {
        this.file = dataFolder.resolve("memory.json");
    }

    public Path file() {
        return file;
    }

    public List<MemoryRecord> load() throws IOException {
        String json = AtomicFiles.readStringOrBackup(file);
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }

        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new IOException("memory.json is not valid JSON: " + e.getMessage(), e);
        }
        if (!root.isJsonObject()) {
            throw new IOException("memory.json does not contain a JSON object");
        }

        JsonArray array = root.getAsJsonObject().getAsJsonArray("memories");
        if (array == null) {
            return new ArrayList<>();
        }

        List<MemoryRecord> out = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            MemoryRecord record = readRecord(element.getAsJsonObject());
            if (record != null) {
                out.add(record);
            }
        }
        return out;
    }

    private static MemoryRecord readRecord(JsonObject json) {
        String id = optString(json, "id");
        String content = optString(json, "content");
        if (id == null || id.isBlank() || content == null || content.isBlank()) {
            return null;
        }
        long created = optLong(json, "createdAt", System.currentTimeMillis());
        return new MemoryRecord(
                id,
                MemoryRecord.Kind.parse(optString(json, "kind")),
                optString(json, "subject"),
                content,
                optString(json, "author"),
                created,
                optLong(json, "lastUsed", created),
                (int) optLong(json, "useCount", 0),
                readEmbedding(json));
    }

    private static float[] readEmbedding(JsonObject json) {
        JsonElement element = json.get("embedding");
        if (element == null || !element.isJsonArray()) {
            return null;
        }
        JsonArray array = element.getAsJsonArray();
        if (array.isEmpty()) {
            return null;
        }
        float[] vector = new float[array.size()];
        for (int i = 0; i < array.size(); i++) {
            try {
                vector[i] = array.get(i).getAsFloat();
            } catch (RuntimeException e) {
                return null;
            }
        }
        return vector;
    }

    public void save(List<MemoryRecord> records) throws IOException {
        JsonArray array = new JsonArray();
        for (MemoryRecord record : records) {
            array.add(writeRecord(record));
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.addProperty("savedAt", System.currentTimeMillis());
        root.add("memories", array);

        AtomicFiles.writeString(file, root.toString());
    }

    private static JsonObject writeRecord(MemoryRecord record) {
        JsonObject json = new JsonObject();
        json.addProperty("id", record.id());
        json.addProperty("kind", record.kind().name());
        json.addProperty("subject", record.subject());
        json.addProperty("content", record.content());
        json.addProperty("author", record.author());
        json.addProperty("createdAt", record.createdAtEpochMs());
        json.addProperty("lastUsed", record.lastUsedEpochMs());
        json.addProperty("useCount", record.useCount());

        if (record.hasEmbedding()) {
            JsonArray embedding = new JsonArray(record.embedding().length);
            for (float value : record.embedding()) {
                embedding.add(value);
            }
            json.add("embedding", embedding);
        }
        return json;
    }

    public boolean deleteAll() throws IOException {
        return AtomicFiles.deleteWithCompanions(file);
    }

    private static String optString(JsonObject json, String key) {
        JsonElement element = json.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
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
}
