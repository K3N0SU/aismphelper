package io.github.k3n0su.aismp.ai;

import java.time.Duration;
import java.util.List;

public record ChatRequest(
        List<ChatMessage> messages,
        String model,
        double temperature,
        double topP,
        int maxOutputTokens,
        int contextTokens,
        JsonSchema schema,
        boolean stream,
        List<String> stopSequences,
        Duration timeout,
        int keepAliveSeconds
) {

    public ChatRequest {
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("a chat request needs at least one message");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("model must not be blank");
        }
        messages = List.copyOf(messages);
        stopSequences = stopSequences == null ? List.of() : List.copyOf(stopSequences);
    }

    public boolean isStructured() {
        return schema != null;
    }

    public int approximatePromptChars() {
        int total = 0;
        for (ChatMessage message : messages) {
            total += message.approximateChars();
        }
        return total;
    }

    public ChatRequest withoutStreaming() {
        return new ChatRequest(messages, model, temperature, topP, maxOutputTokens, contextTokens,
                schema, false, stopSequences, timeout, keepAliveSeconds);
    }

    public ChatRequest withoutSchema() {
        return new ChatRequest(messages, model, temperature, topP, maxOutputTokens, contextTokens,
                null, stream, stopSequences, timeout, keepAliveSeconds);
    }

    public ChatRequest plus(ChatMessage message) {
        List<ChatMessage> extended = new java.util.ArrayList<>(messages);
        extended.add(message);
        return new ChatRequest(extended, model, temperature, topP, maxOutputTokens, contextTokens,
                schema, stream, stopSequences, timeout, keepAliveSeconds);
    }

    public static Builder builder(String model) {
        return new Builder(model);
    }

    public static final class Builder {
        private final List<ChatMessage> messages = new java.util.ArrayList<>();
        private final String model;
        private double temperature = 0.2;
        private double topP = 0.9;
        private int maxOutputTokens = -1;
        private int contextTokens = -1;
        private JsonSchema schema;
        private boolean stream;
        private List<String> stopSequences = List.of();
        private Duration timeout = Duration.ofSeconds(120);
        private int keepAliveSeconds = -1;

        private Builder(String model) {
            this.model = model;
        }

        public Builder message(ChatMessage message) {
            this.messages.add(message);
            return this;
        }

        public Builder messages(List<ChatMessage> toAdd) {
            this.messages.addAll(toAdd);
            return this;
        }

        public Builder system(String content) {
            return message(ChatMessage.system(content));
        }

        public Builder user(String content) {
            return message(ChatMessage.user(content));
        }

        public Builder assistant(String content) {
            return message(ChatMessage.assistant(content));
        }

        public Builder temperature(double temperature) {
            this.temperature = temperature;
            return this;
        }

        public Builder topP(double topP) {
            this.topP = topP;
            return this;
        }

        public Builder maxOutputTokens(int tokens) {
            this.maxOutputTokens = tokens;
            return this;
        }

        public Builder contextTokens(int tokens) {
            this.contextTokens = tokens;
            return this;
        }

        public Builder schema(JsonSchema schema) {
            this.schema = schema;
            return this;
        }

        public Builder stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        public Builder stopSequences(List<String> stops) {
            this.stopSequences = stops;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Builder keepAliveSeconds(int seconds) {
            this.keepAliveSeconds = seconds;
            return this;
        }

        public ChatRequest build() {
            return new ChatRequest(messages, model, temperature, topP, maxOutputTokens,
                    contextTokens, schema, stream, stopSequences, timeout, keepAliveSeconds);
        }
    }
}
