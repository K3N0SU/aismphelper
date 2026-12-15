package io.github.k3n0su.aismp.ai.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import io.github.k3n0su.aismp.ai.BackendHealth;
import io.github.k3n0su.aismp.ai.ChatMessage;
import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.ai.ModelException;
import io.github.k3n0su.aismp.ai.StreamHandler;
import io.github.k3n0su.aismp.ai.StructuredOutputDialect;
import io.github.k3n0su.aismp.ai.http.HttpTransport;
import io.github.k3n0su.aismp.ai.http.NdJsonLineDecoder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class OllamaConnector implements LocalModelConnector {

    private final String baseUrl;
    private final HttpTransport transport;
    private final int keepAliveSeconds;
    private final Consumer<String> debugLog;
    private final AtomicReference<StructuredOutputDialect> dialect = new AtomicReference<>();

    public OllamaConnector(String baseUrl, HttpTransport transport, int keepAliveSeconds,
                           Consumer<String> debugLog) {
        this.baseUrl = baseUrl;
        this.transport = transport;
        this.keepAliveSeconds = keepAliveSeconds;
        this.debugLog = debugLog == null ? line -> {
        } : debugLog;
    }

    @Override
    public String id() {
        return "ollama";
    }

    @Override
    public String baseUrl() {
        return baseUrl;
    }

    @Override
    public StructuredOutputDialect dialect() {
        return dialect.get();
    }

    @Override
    public CompletableFuture<ChatResponse> chat(ChatRequest request) {
        long startNanos = System.nanoTime();
        String body = buildChatBody(request, false, effectiveDialect(request));
        return transport.postJson(baseUrl + "/api/chat", body, request.timeout())
                .thenApply(raw -> parseChatResponse(raw, startNanos, request));
    }

    @Override
    public CompletableFuture<ChatResponse> chatStreaming(ChatRequest request, StreamHandler handler) {
        long startNanos = System.nanoTime();
        StreamHandler sink = handler == null ? StreamHandler.noop() : handler;
        String body = buildChatBody(request, true, effectiveDialect(request));

        StringBuilder assembled = new StringBuilder();
        String[] finishReason = {null};
        String[] servedModel = {request.model()};
        int[] tokenCounts = {-1, -1};

        return transport.postStreamingLines(baseUrl + "/api/chat", body, request.timeout(), line ->
                        NdJsonLineDecoder.payload(line).ifPresent(json -> {
                            JsonObject frame = parseObject(json);
                            JsonObject message = optObject(frame, "message");
                            if (message != null) {
                                String fragment = optString(message, "content", "");
                                if (!fragment.isEmpty()) {
                                    assembled.append(fragment);
                                    sink.onToken(fragment);
                                }
                            }
                            if (optBoolean(frame, "done", false)) {
                                finishReason[0] = optString(frame, "done_reason", "stop");
                                servedModel[0] = optString(frame, "model", request.model());
                                tokenCounts[0] = optInt(frame, "prompt_eval_count", -1);
                                tokenCounts[1] = optInt(frame, "eval_count", -1);
                            }
                        }))
                .thenApply(ignored -> {
                    ChatResponse response = new ChatResponse(
                            assembled.toString(),
                            servedModel[0],
                            ChatResponse.FinishReason.parse(finishReason[0]),
                            tokenCounts[0],
                            tokenCounts[1],
                            elapsed(startNanos),
                            effectiveDialect(request),
                            false);
                    sink.onComplete(response);
                    return response;
                })
                .whenComplete((response, error) -> {
                    if (error != null) {
                        sink.onError(error);
                    }
                });
    }

    @Override
    public CompletableFuture<List<float[]>> embed(List<String> texts, String model) {
        if (texts.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("model", model);
        JsonArray input = new JsonArray();
        texts.forEach(input::add);
        payload.add("input", input);
        if (keepAliveSeconds >= 0) {
            payload.addProperty("keep_alive", keepAliveSeconds + "s");
        }

        return transport.postJson(baseUrl + "/api/embed", payload.toString(), Duration.ofSeconds(60))
                .thenApply(raw -> {
                    JsonObject root = parseObject(raw);
                    JsonArray embeddings = optArray(root, "embeddings");
                    if (embeddings == null) {
                        throw new ModelException.Protocol(
                                "/api/embed returned no 'embeddings' array. "
                                        + "Is '" + model + "' an embedding model?");
                    }
                    List<float[]> vectors = new ArrayList<>(embeddings.size());
                    for (JsonElement element : embeddings) {
                        JsonArray values = element.getAsJsonArray();
                        float[] vector = new float[values.size()];
                        for (int i = 0; i < values.size(); i++) {
                            vector[i] = values.get(i).getAsFloat();
                        }
                        vectors.add(vector);
                    }
                    return vectors;
                });
    }

    @Override
    public CompletableFuture<BackendHealth> health() {
        long startNanos = System.nanoTime();
        return transport.getJson(baseUrl + "/api/tags", Duration.ofSeconds(5))
                .thenApply(raw -> {
                    List<String> models = parseModelNames(raw);
                    return BackendHealth.healthy(models, elapsed(startNanos), dialect.get());
                })
                .exceptionally(error -> BackendHealth.unreachable(
                        baseUrl, rootMessage(error), elapsed(startNanos)));
    }

    public CompletableFuture<BackendHealth> healthFor(String model) {
        long startNanos = System.nanoTime();
        return transport.getJson(baseUrl + "/api/tags", Duration.ofSeconds(5))
                .thenApply(raw -> {
                    List<String> models = parseModelNames(raw);
                    boolean present = models.stream().anyMatch(name -> matchesModel(name, model));
                    return present
                            ? BackendHealth.healthy(models, elapsed(startNanos), dialect.get())
                            : BackendHealth.modelMissing(model, models, elapsed(startNanos));
                })
                .exceptionally(error -> BackendHealth.unreachable(
                        baseUrl, rootMessage(error), elapsed(startNanos)));
    }

    static boolean matchesModel(String reported, String configured) {
        if (reported.equalsIgnoreCase(configured)) {
            return true;
        }
        String reportedBase = reported.contains(":")
                ? reported.substring(0, reported.indexOf(':')) : reported;
        String configuredBase = configured.contains(":")
                ? configured.substring(0, configured.indexOf(':')) : configured;
        boolean configuredHasTag = configured.contains(":");
        return !configuredHasTag && reportedBase.equalsIgnoreCase(configuredBase);
    }

    @Override
    public CompletableFuture<StructuredOutputDialect> probeDialect() {
        dialect.set(StructuredOutputDialect.OLLAMA_FORMAT_SCHEMA);
        debugLog.accept("ollama: using " + StructuredOutputDialect.OLLAMA_FORMAT_SCHEMA.description());
        return CompletableFuture.completedFuture(StructuredOutputDialect.OLLAMA_FORMAT_SCHEMA);
    }

    public boolean downgradeDialect() {
        StructuredOutputDialect[] ladder = StructuredOutputDialect.ollamaLadder();
        StructuredOutputDialect current = dialect.get();
        for (int i = 0; i < ladder.length - 1; i++) {
            if (ladder[i] == current) {
                dialect.set(ladder[i + 1]);
                debugLog.accept("ollama: downgrading structured output from "
                        + current.description() + " to " + ladder[i + 1].description());
                return true;
            }
        }
        return false;
    }

    private StructuredOutputDialect effectiveDialect(ChatRequest request) {
        if (!request.isStructured()) {
            return null;
        }
        StructuredOutputDialect current = dialect.get();
        return current == null ? StructuredOutputDialect.OLLAMA_FORMAT_SCHEMA : current;
    }

    String buildChatBody(ChatRequest request, boolean stream, StructuredOutputDialect useDialect) {
        JsonObject root = new JsonObject();
        root.addProperty("model", request.model());
        root.addProperty("stream", stream);

        JsonArray messages = new JsonArray();
        for (ChatMessage message : request.messages()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("role", message.role().wire());
            entry.addProperty("content", message.content());
            messages.add(entry);
        }
        root.add("messages", messages);

        JsonObject options = new JsonObject();
        options.addProperty("temperature", request.temperature());
        options.addProperty("top_p", request.topP());
        if (request.contextTokens() > 0) {
            options.addProperty("num_ctx", request.contextTokens());
        }
        if (request.maxOutputTokens() > 0) {
            options.addProperty("num_predict", request.maxOutputTokens());
        }
        if (!request.stopSequences().isEmpty()) {
            JsonArray stops = new JsonArray();
            request.stopSequences().forEach(stops::add);
            options.add("stop", stops);
        }
        root.add("options", options);

        if (request.keepAliveSeconds() >= 0) {
            root.addProperty("keep_alive", request.keepAliveSeconds() + "s");
        } else if (keepAliveSeconds >= 0) {
            root.addProperty("keep_alive", keepAliveSeconds + "s");
        }

        if (useDialect != null && request.schema() != null) {
            applySchema(root, request.schema(), useDialect);
        }
        return root.toString();
    }

    private static void applySchema(JsonObject root, JsonSchema schema,
                                    StructuredOutputDialect useDialect) {
        switch (useDialect) {
            case OLLAMA_FORMAT_SCHEMA ->
                    root.add("format", JsonParser.parseString(schema.json()));
            case OLLAMA_FORMAT_JSON ->
                    root.addProperty("format", "json");
            default -> {
            }
        }
    }

    private ChatResponse parseChatResponse(String raw, long startNanos, ChatRequest request) {
        JsonObject root = parseObject(raw);
        JsonObject message = optObject(root, "message");
        if (message == null) {
            String error = optString(root, "error", "");
            if (!error.isEmpty()) {
                if (error.toLowerCase(java.util.Locale.ROOT).contains("not found")) {
                    throw new ModelException.ModelMissing(request.model(), List.of());
                }
                throw new ModelException.Protocol("Ollama reported: " + error);
            }
            throw new ModelException.Protocol("/api/chat response had no 'message' object");
        }
        return new ChatResponse(
                optString(message, "content", ""),
                optString(root, "model", request.model()),
                ChatResponse.FinishReason.parse(optString(root, "done_reason", "stop")),
                optInt(root, "prompt_eval_count", -1),
                optInt(root, "eval_count", -1),
                elapsed(startNanos),
                effectiveDialect(request),
                false);
    }

    static List<String> parseModelNames(String raw) {
        JsonObject root = parseObject(raw);
        JsonArray models = optArray(root, "models");
        if (models == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>(models.size());
        for (JsonElement element : models) {
            if (element.isJsonObject()) {
                String name = optString(element.getAsJsonObject(), "name", "");
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    @Override
    public void close() {
    }

    static JsonObject parseObject(String raw) {
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                throw new ModelException.Protocol(
                        "expected a JSON object, got " + describe(parsed) + ": " + preview(raw));
            }
            return parsed.getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException e) {
            throw new ModelException.Protocol("could not parse response as JSON: " + preview(raw), e);
        }
    }

    private static String describe(JsonElement element) {
        if (element.isJsonArray()) {
            return "an array";
        }
        if (element.isJsonNull()) {
            return "null";
        }
        return "a primitive";
    }

    private static String preview(String raw) {
        if (raw == null) {
            return "(null)";
        }
        String stripped = raw.strip();
        return stripped.length() > 300 ? stripped.substring(0, 300) + "…" : stripped;
    }

    static JsonObject optObject(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    static JsonArray optArray(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    static String optString(JsonObject parent, String key, String fallback) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : fallback;
    }

    static int optInt(JsonObject parent, String key, int fallback) {
        JsonElement element = parent.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return element.getAsInt();
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static boolean optBoolean(JsonObject parent, String key, boolean fallback) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsBoolean() : fallback;
    }

    static Duration elapsed(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current != current.getCause()) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null ? current.getClass().getSimpleName() : message;
    }
}
