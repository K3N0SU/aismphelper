package io.github.k3n0su.aismp.ai;

import java.time.Duration;

public record ChatResponse(
        String content,
        String model,
        FinishReason finishReason,
        int promptTokens,
        int outputTokens,
        Duration latency,
        StructuredOutputDialect dialect,
        boolean fromCache
) {

    public enum FinishReason {
        STOP,
        LENGTH,
        STOP_SEQUENCE,
        UNKNOWN;

        public static FinishReason parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return UNKNOWN;
            }
            return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "stop", "end_turn", "eos", "complete" -> STOP;
                case "length", "max_tokens", "limit" -> LENGTH;
                case "stop_sequence", "stop_word" -> STOP_SEQUENCE;
                default -> UNKNOWN;
            };
        }
    }

    public ChatResponse {
        content = content == null ? "" : content;
    }

    public boolean wasTruncated() {
        return finishReason == FinishReason.LENGTH;
    }

    public boolean isEmpty() {
        return content.isBlank();
    }

    public int totalTokens() {
        if (promptTokens < 0 || outputTokens < 0) {
            return -1;
        }
        return promptTokens + outputTokens;
    }

    public ChatResponse asCached() {
        return new ChatResponse(content, model, finishReason, promptTokens, outputTokens,
                latency, dialect, true);
    }

    public double tokensPerSecond() {
        if (outputTokens <= 0 || latency == null || latency.isZero() || latency.isNegative()) {
            return Double.NaN;
        }
        return outputTokens / (latency.toMillis() / 1000.0);
    }
}
