package io.github.k3n0su.aismp.ai.http;

import java.util.Optional;

public final class SseLineDecoder {

    private static final String DATA_PREFIX = "data:";
    private static final String DONE_SENTINEL = "[DONE]";

    private SseLineDecoder() {
    }

    public static Optional<String> payload(String line) {
        if (line == null) {
            return Optional.empty();
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        if (trimmed.startsWith(":")) {
            return Optional.empty();
        }
        if (!trimmed.startsWith(DATA_PREFIX)) {
            return looksLikeJson(trimmed) ? Optional.of(trimmed) : Optional.empty();
        }
        String data = trimmed.substring(DATA_PREFIX.length()).strip();
        if (data.isEmpty() || DONE_SENTINEL.equals(data)) {
            return Optional.empty();
        }
        return Optional.of(data);
    }

    public static boolean isDone(String line) {
        if (line == null) {
            return false;
        }
        String trimmed = line.strip();
        if (!trimmed.startsWith(DATA_PREFIX)) {
            return false;
        }
        return DONE_SENTINEL.equals(trimmed.substring(DATA_PREFIX.length()).strip());
    }

    private static boolean looksLikeJson(String text) {
        return text.startsWith("{") || text.startsWith("[");
    }
}
