package io.github.k3n0su.aismp.tool;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import io.github.k3n0su.aismp.util.Durations;

public final class Params {

    private final JsonObject json;

    public Params(JsonObject json) {
        this.json = json == null ? new JsonObject() : json;
    }

    public static Params empty() {
        return new Params(new JsonObject());
    }

    public boolean has(String key) {
        JsonElement element = json.get(key);
        return element != null && !element.isJsonNull();
    }

    public JsonObject raw() {
        return json;
    }

    public List<String> keys() {
        return new ArrayList<>(json.keySet());
    }

    public String requireString(String key) {
        return optString(key).orElseThrow(() -> ToolException.missingParameter(key, "a string"));
    }

    public Optional<String> optString(String key) {
        if (!has(key)) {
            return Optional.empty();
        }
        JsonElement element = json.get(key);
        String value;
        if (element.isJsonPrimitive()) {
            value = element.getAsString();
        } else {
            value = element.toString();
        }
        return value.isBlank() ? Optional.empty() : Optional.of(value.strip());
    }

    public String string(String key, String fallback) {
        return optString(key).orElse(fallback);
    }

    public int requireInt(String key) {
        return optInt(key).orElseThrow(() -> ToolException.missingParameter(key, "an integer"));
    }

    public Optional<Integer> optInt(String key) {
        if (!has(key)) {
            return Optional.empty();
        }
        JsonElement element = json.get(key);
        try {
            if (element.isJsonPrimitive()) {
                var primitive = element.getAsJsonPrimitive();
                if (primitive.isNumber()) {
                    return Optional.of(primitive.getAsInt());
                }
                String text = primitive.getAsString().strip();
                return Optional.of((int) Math.round(Double.parseDouble(text)));
            }
        } catch (NumberFormatException | UnsupportedOperationException ignored) {
        }
        return Optional.empty();
    }

    public int intInRange(String key, int fallback, int min, int max) {
        int value = optInt(key).orElse(fallback);
        return Math.max(min, Math.min(max, value));
    }

    public Optional<Double> optDouble(String key) {
        if (!has(key)) {
            return Optional.empty();
        }
        JsonElement element = json.get(key);
        try {
            if (element.isJsonPrimitive()) {
                var primitive = element.getAsJsonPrimitive();
                return Optional.of(primitive.isNumber()
                        ? primitive.getAsDouble()
                        : Double.parseDouble(primitive.getAsString().strip()));
            }
        } catch (NumberFormatException | UnsupportedOperationException ignored) {
        }
        return Optional.empty();
    }

    public double doubleValue(String key, double fallback) {
        return optDouble(key).orElse(fallback);
    }

    public boolean bool(String key, boolean fallback) {
        if (!has(key)) {
            return fallback;
        }
        JsonElement element = json.get(key);
        if (!element.isJsonPrimitive()) {
            return fallback;
        }
        var primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean();
        }
        String text = primitive.getAsString().strip().toLowerCase(Locale.ROOT);
        return switch (text) {
            case "true", "yes", "y", "on", "1", "enable", "enabled" -> true;
            case "false", "no", "n", "off", "0", "disable", "disabled" -> false;
            default -> fallback;
        };
    }

    public Optional<Duration> optDuration(String key) {
        if (!has(key)) {
            return Optional.empty();
        }
        JsonElement element = json.get(key);
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            long seconds = element.getAsLong();
            return seconds > 0 ? Optional.of(Duration.ofSeconds(seconds)) : Optional.empty();
        }
        return optString(key).flatMap(Durations::parse);
    }

    public Duration requireDuration(String key) {
        return optDuration(key).orElseThrow(() -> ToolException.missingParameter(key,
                "a duration such as 30s, 10m, or 'ten minutes'"));
    }

    public List<String> stringList(String key) {
        if (!has(key)) {
            return List.of();
        }
        JsonElement element = json.get(key);
        if (element.isJsonArray()) {
            JsonArray array = element.getAsJsonArray();
            List<String> out = new ArrayList<>(array.size());
            for (JsonElement entry : array) {
                if (entry.isJsonPrimitive()) {
                    String value = entry.getAsString().strip();
                    if (!value.isBlank()) {
                        out.add(value);
                    }
                }
            }
            return out;
        }
        return optString(key).map(List::of).orElse(List.of());
    }

    public <E extends Enum<E>> E requireEnum(String key, Class<E> type) {
        String raw = requireString(key);
        String normalised = raw.strip().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        for (E candidate : type.getEnumConstants()) {
            if (candidate.name().equals(normalised)) {
                return candidate;
            }
        }
        List<String> valid = new ArrayList<>();
        for (E candidate : type.getEnumConstants()) {
            valid.add(candidate.name().toLowerCase(Locale.ROOT));
        }
        throw new ToolException("'" + raw + "' is not a valid value for '" + key
                + "'. Valid options: " + String.join(", ", valid));
    }

    public <E extends Enum<E>> Optional<E> optEnum(String key, Class<E> type) {
        try {
            return has(key) ? Optional.of(requireEnum(key, type)) : Optional.empty();
        } catch (ToolException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return json.toString();
    }
}
