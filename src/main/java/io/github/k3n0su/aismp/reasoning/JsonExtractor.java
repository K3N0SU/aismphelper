package io.github.k3n0su.aismp.reasoning;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class JsonExtractor {

    private static final Pattern CODE_FENCE = Pattern.compile(
            "```(?:json|JSON)?\\s*\\n?(.*?)```", Pattern.DOTALL);

    private static final Pattern REASONING_BLOCK = Pattern.compile(
            "<(think|thinking|reasoning|scratchpad)>.*?</\\1>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static final Pattern UNCLOSED_REASONING = Pattern.compile(
            "<(think|thinking|reasoning|scratchpad)>.*",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private JsonExtractor() {
    }

    public static Optional<JsonObject> extract(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }

        String cleaned = REASONING_BLOCK.matcher(raw).replaceAll(" ");
        if (cleaned.contains("<think") || cleaned.contains("<Think")) {
            cleaned = UNCLOSED_REASONING.matcher(cleaned).replaceAll(" ");
        }

        Optional<JsonObject> direct = tryParse(cleaned.strip());
        if (direct.isPresent()) {
            return direct;
        }

        Matcher fence = CODE_FENCE.matcher(cleaned);
        while (fence.find()) {
            Optional<JsonObject> fenced = tryParse(fence.group(1).strip());
            if (fenced.isPresent()) {
                return fenced;
            }
        }

        Optional<JsonObject> balanced = lastBalancedObject(cleaned);
        if (balanced.isPresent()) {
            return balanced;
        }

        return Optional.empty();
    }

    static Optional<JsonObject> lastBalancedObject(String text) {
        List<String> topLevelRegions = new ArrayList<>();
        int depth = 0;
        int regionStart = -1;
        boolean inString = false;
        boolean escaped = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{' -> {
                    if (depth == 0) {
                        regionStart = i;
                    }
                    depth++;
                }
                case '}' -> {
                    depth--;
                    if (depth == 0 && regionStart >= 0) {
                        topLevelRegions.add(text.substring(regionStart, i + 1));
                        regionStart = -1;
                    }
                    if (depth < 0) {
                        depth = 0;
                    }
                }
                default -> {
                }
            }
        }

        for (int i = topLevelRegions.size() - 1; i >= 0; i--) {
            Optional<JsonObject> parsed = tryParse(topLevelRegions.get(i));
            if (parsed.isPresent()) {
                return parsed;
            }
        }
        return Optional.empty();
    }

    static int matchingBrace(String text, int open) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    static Optional<JsonObject> tryParse(String text) {
        if (text == null || text.isEmpty() || text.charAt(0) != '{') {
            return Optional.empty();
        }
        try (com.google.gson.stream.JsonReader reader =
                     new com.google.gson.stream.JsonReader(new java.io.StringReader(text))) {
            reader.setStrictness(com.google.gson.Strictness.STRICT);
            JsonElement parsed = com.google.gson.internal.Streams.parse(reader);
            if (reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT) {
                return Optional.empty();
            }
            return parsed.isJsonObject() ? Optional.of(parsed.getAsJsonObject()) : Optional.empty();
        } catch (RuntimeException | java.io.IOException e) {
            return Optional.empty();
        }
    }

    public static boolean looksTruncated(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String trimmed = raw.strip();
        if (!trimmed.contains("{")) {
            return false;
        }
        int lastOpen = trimmed.lastIndexOf('{');
        return matchingBrace(trimmed, lastOpen) < 0;
    }
}
