package io.github.k3n0su.aismp.ai.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Set;

public final class GeminiSchema {

    private static final Set<String> ALLOWED = Set.of(
            "type", "format", "title", "description", "nullable", "enum",
            "items", "properties", "required", "propertyOrdering",
            "minItems", "maxItems", "minimum", "maximum", "minLength", "maxLength", "pattern");

    private GeminiSchema() {
    }

    public static JsonObject sanitize(JsonObject schema) {
        JsonObject out = new JsonObject();
        if (schema == null) {
            return out;
        }

        for (var entry : schema.entrySet()) {
            String key = entry.getKey();
            if (!ALLOWED.contains(key)) {
                continue;
            }
            JsonElement value = entry.getValue();

            switch (key) {
                case "properties" -> {
                    JsonObject properties = new JsonObject();
                    if (value.isJsonObject()) {
                        for (var property : value.getAsJsonObject().entrySet()) {
                            properties.add(property.getKey(),
                                    property.getValue().isJsonObject()
                                            ? sanitize(property.getValue().getAsJsonObject())
                                            : property.getValue());
                        }
                    }
                    out.add("properties", properties);
                }
                case "items" -> out.add("items", value.isJsonObject()
                        ? sanitize(value.getAsJsonObject())
                        : value);
                default -> out.add(key, value);
            }
        }

        if (isEmptyObjectSchema(out)) {
            return new JsonObject();
        }
        return out;
    }

    public static boolean isUnusable(JsonObject sanitized) {
        return sanitized == null || sanitized.isEmpty();
    }

    private static boolean isEmptyObjectSchema(JsonObject schema) {
        if (!schema.has("type")) {
            return true;
        }
        if (!"object".equalsIgnoreCase(asString(schema.get("type")))) {
            return false;
        }
        JsonElement properties = schema.get("properties");
        return properties == null || !properties.isJsonObject()
                || properties.getAsJsonObject().isEmpty();
    }

    private static String asString(JsonElement element) {
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    public static void applyPropertyOrdering(JsonObject schema) {
        if (schema == null || !schema.has("properties")
                || !schema.get("properties").isJsonObject()) {
            return;
        }
        JsonObject properties = schema.getAsJsonObject("properties");
        if (properties.isEmpty() || schema.has("propertyOrdering")) {
            return;
        }
        JsonArray order = new JsonArray();
        properties.keySet().forEach(order::add);
        schema.add("propertyOrdering", order);

        for (var entry : properties.entrySet()) {
            if (entry.getValue().isJsonObject()) {
                applyPropertyOrdering(entry.getValue().getAsJsonObject());
            }
        }
    }
}
