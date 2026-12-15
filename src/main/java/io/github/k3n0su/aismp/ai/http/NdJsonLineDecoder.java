package io.github.k3n0su.aismp.ai.http;

import java.util.Optional;

public final class NdJsonLineDecoder {

    private NdJsonLineDecoder() {
    }

    public static Optional<String> payload(String line) {
        if (line == null) {
            return Optional.empty();
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        if (!trimmed.startsWith("{")) {
            return Optional.empty();
        }
        return Optional.of(trimmed);
    }
}
