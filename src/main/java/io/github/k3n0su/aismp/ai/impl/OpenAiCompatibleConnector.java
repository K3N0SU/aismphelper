package io.github.k3n0su.aismp.ai.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import io.github.k3n0su.aismp.ai.http.SseLineDecoder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.elapsed;
import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.optArray;
import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.optInt;
import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.optObject;
import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.optString;
import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.parseObject;
import static io.github.k3n0su.aismp.ai.impl.OllamaConnector.rootMessage;

public final class OpenAiCompatibleConnector implements LocalModelConnector {

    private static final JsonSchema PROBE_SCHEMA = JsonSchema.object("probe")
            .integerProperty("answer", "The number 7, exactly.", 0, 100, true)
            .build();

    private static final String PROBE_PROMPT =
            "Reply with JSON only: an object with a single key \"answer\" whose value is the number 7.";

    private final String baseUrl;
    private final HttpTransport transport;
    private final String probeModel;
    private final Consumer<String> debugLog;
    private final AtomicReference<StructuredOutputDialect> dialect = new AtomicReference<>();

    public OpenAiCompatibleConnector(String baseUrl, HttpTransport transport, String probeModel,
                                     Consumer<String> debugLog) {
        this.baseUrl = baseUrl;
        this.transport = transport;
        this.probeModel = probeModel;
        this.debugLog = debugLog == null ? line -> {
        } : debugLog;
    }

    @Override
    public String id() {
        return "openai-compatible";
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
        StructuredOutputDialect useDialect = effectiveDialect(request);
        String body = buildChatBody(request, false, useDialect);
        return transport.postJson(chatUrl(), body, request.timeout())
                .thenApply(raw -> parseChatResponse(raw, startNanos, request, useDialect));
    }

    @Override
    public CompletableFuture<ChatResponse> chatStreaming(ChatRequest request, StreamHandler handler) {
        long startNanos = System.nanoTime();
        StreamHandler sink = handler == null ? StreamHandler.noop() : handler;
        StructuredOutputDialect useDialect = effectiveDialect(request);
        String body = buildChatBody(request, true, useDialect);

        StringBuilder assembled = new StringBuilder();
        String[] finishReason = {null};
        String[] servedModel = {request.model()};
        int[] tokenCounts = {-1, -1};

        return transport.postStreamingLines(chatUrl(), body, request.timeout(), line ->
                        SseLineDecoder.payload(line).ifPresent(json -> {
                            JsonObject frame = parseObject(json);
                            JsonArray choices = optArray(frame, "choices");
                            if (choices != null && !choices.isEmpty()) {
                                JsonObject choice = choices.get(0).getAsJsonObject();
                                JsonObject delta = optObject(choice, "delta");
                                if (delta != null) {
                                    String fragment = optString(delta, "content", "");
                                    if (!fragment.isEmpty()) {
                                        assembled.append(fragment);
                                        sink.onToken(fragment);
                                    }
                                }
                                String reason = optString(choice, "finish_reason", "");
                                if (!reason.isEmpty()) {
                                    finishReason[0] = reason;
                                }
                            }
                            servedModel[0] = optString(frame, "model", servedModel[0]);
                            JsonObject usage = optObject(frame, "usage");
                            if (usage != null) {
                                tokenCounts[0] = optInt(usage, "prompt_tokens", tokenCounts[0]);
                                tokenCounts[1] = optInt(usage, "completion_tokens", tokenCounts[1]);
                            }
                        }))
                .thenApply(ignored -> {
                    ChatResponse response = new ChatResponse(
                            assembled.toString(), servedModel[0],
                            ChatResponse.FinishReason.parse(finishReason[0]),
                            tokenCounts[0], tokenCounts[1],
                            elapsed(startNanos), useDialect, false);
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

        return transport.postJson(baseUrl + "/embeddings", payload.toString(), Duration.ofSeconds(60))
                .thenApply(raw -> {
                    JsonObject root = parseObject(raw);
                    JsonArray data = optArray(root, "data");
                    if (data == null) {
                        throw new ModelException.Protocol(
                                "/embeddings returned no 'data' array. Is '" + model
                                        + "' an embedding model?");
                    }
                    List<float[]> vectors = new ArrayList<>(data.size());
                    for (JsonElement element : data) {
                        JsonArray values = optArray(element.getAsJsonObject(), "embedding");
                        if (values == null) {
                            throw new ModelException.Protocol("an embeddings entry had no 'embedding'");
                        }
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
        return transport.getJson(baseUrl + "/models", Duration.ofSeconds(5))
                .thenApply(raw -> BackendHealth.healthy(parseModelIds(raw), elapsed(startNanos),
                        dialect.get()))
                .exceptionally(error -> BackendHealth.unreachable(
                        baseUrl, rootMessage(error), elapsed(startNanos)));
    }

    public CompletableFuture<BackendHealth> healthFor(String model) {
        long startNanos = System.nanoTime();
        return transport.getJson(baseUrl + "/models", Duration.ofSeconds(5))
                .thenApply(raw -> {
                    List<String> models = parseModelIds(raw);
                    if (models.isEmpty()) {
                        return BackendHealth.healthy(models, elapsed(startNanos), dialect.get());
                    }
                    boolean present = models.stream().anyMatch(name -> name.equalsIgnoreCase(model))
                            || models.stream().anyMatch(name -> name.contains(model));
                    return present
                            ? BackendHealth.healthy(models, elapsed(startNanos), dialect.get())
                            : BackendHealth.modelMissing(model, models, elapsed(startNanos));
                })
                .exceptionally(error -> BackendHealth.unreachable(
                        baseUrl, rootMessage(error), elapsed(startNanos)));
    }

    @Override
    public CompletableFuture<StructuredOutputDialect> probeDialect() {
        StructuredOutputDialect[] ladder = StructuredOutputDialect.openAiLadder();
        return tryLadder(ladder, 0).thenApply(chosen -> {
            dialect.set(chosen);
            debugLog.accept("openai-compatible: structured output via " + chosen.description());
            return chosen;
        });
    }

    private CompletableFuture<StructuredOutputDialect> tryLadder(StructuredOutputDialect[] ladder,
                                                                 int index) {
        if (index >= ladder.length) {
            return CompletableFuture.completedFuture(StructuredOutputDialect.NONE);
        }
        StructuredOutputDialect candidate = ladder[index];
        if (candidate == StructuredOutputDialect.NONE) {
            return CompletableFuture.completedFuture(StructuredOutputDialect.NONE);
        }

        ChatRequest probe = ChatRequest.builder(probeModel)
                .user(PROBE_PROMPT)
                .schema(PROBE_SCHEMA)
                .temperature(0.0)
                .maxOutputTokens(64)
                .timeout(Duration.ofSeconds(45))
                .build();

        String body = buildChatBody(probe, false, candidate);
        return transport.postJson(chatUrl(), body, probe.timeout())
                .thenApply(raw -> {
                    String content = extractContent(raw);
                    if (conformsToProbe(content)) {
                        return candidate;
                    }
                    debugLog.accept("openai-compatible: " + candidate.description()
                            + " was accepted but not enforced; trying the next dialect");
                    throw new ModelException.SchemaRejected(candidate, "response did not conform");
                })
                .handle((result, error) -> error == null
                        ? CompletableFuture.completedFuture(result)
                        : logAndAdvance(ladder, index, candidate, error))
                .thenCompose(future -> future);
    }

    private CompletableFuture<StructuredOutputDialect> logAndAdvance(
            StructuredOutputDialect[] ladder, int index, StructuredOutputDialect candidate,
            Throwable error) {
        String reason = rootMessage(error);
        debugLog.accept("openai-compatible: dialect " + candidate.description()
                + " unavailable (" + reason + ")");
        return tryLadder(ladder, index + 1);
    }

    static boolean conformsToProbe(String content) {
        if (content == null || content.isBlank()) {
            return false;
        }
        String candidate = content.strip();
        int start = candidate.indexOf('{');
        int end = candidate.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return false;
        }
        try {
            JsonElement parsed = JsonParser.parseString(candidate.substring(start, end + 1));
            if (!parsed.isJsonObject()) {
                return false;
            }
            JsonElement answer = parsed.getAsJsonObject().get("answer");
            return answer != null && answer.isJsonPrimitive() && answer.getAsInt() == 7;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String extractContent(String raw) {
        JsonObject root = parseObject(raw);
        JsonArray choices = optArray(root, "choices");
        if (choices == null || choices.isEmpty()) {
            return "";
        }
        JsonObject message = optObject(choices.get(0).getAsJsonObject(), "message");
        return message == null ? "" : optString(message, "content", "");
    }

    private StructuredOutputDialect effectiveDialect(ChatRequest request) {
        if (!request.isStructured()) {
            return null;
        }
        StructuredOutputDialect current = dialect.get();
        return current == null ? StructuredOutputDialect.OPENAI_JSON_SCHEMA : current;
    }

    private String chatUrl() {
        return baseUrl + "/chat/completions";
    }

    String buildChatBody(ChatRequest request, boolean stream, StructuredOutputDialect useDialect) {
        JsonObject root = new JsonObject();
        root.addProperty("model", request.model());
        root.addProperty("stream", stream);
        root.addProperty("temperature", request.temperature());
        root.addProperty("top_p", request.topP());
        if (request.maxOutputTokens() > 0) {
            root.addProperty("max_tokens", request.maxOutputTokens());
        }

        JsonArray messages = new JsonArray();
        for (ChatMessage message : request.messages()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("role", message.role().wire());
            entry.addProperty("content", message.content());
            messages.add(entry);
        }
        root.add("messages", messages);

        if (!request.stopSequences().isEmpty()) {
            JsonArray stops = new JsonArray();
            request.stopSequences().forEach(stops::add);
            root.add("stop", stops);
        }

        if (useDialect != null && request.schema() != null) {
            applySchema(root, request.schema(), useDialect);
        }
        return root.toString();
    }

    private static void applySchema(JsonObject root, JsonSchema schema,
                                    StructuredOutputDialect useDialect) {
        switch (useDialect) {
            case OPENAI_JSON_SCHEMA -> {
                JsonObject inner = new JsonObject();
                inner.addProperty("name", schema.name());
                inner.addProperty("strict", true);
                inner.add("schema", JsonParser.parseString(schema.json()));
                JsonObject format = new JsonObject();
                format.addProperty("type", "json_schema");
                format.add("json_schema", inner);
                root.add("response_format", format);
            }
            case OPENAI_JSON_OBJECT_WITH_SCHEMA -> {
                JsonObject format = new JsonObject();
                format.addProperty("type", "json_object");
                format.add("schema", JsonParser.parseString(schema.json()));
                root.add("response_format", format);
            }
            case OPENAI_JSON_OBJECT -> {
                JsonObject format = new JsonObject();
                format.addProperty("type", "json_object");
                root.add("response_format", format);
            }
            case LLAMACPP_GRAMMAR ->
                    root.addProperty("grammar", GbnfGrammar.fromJsonSchema(schema));
            default -> {
            }
        }
    }

    private ChatResponse parseChatResponse(String raw, long startNanos, ChatRequest request,
                                           StructuredOutputDialect useDialect) {
        JsonObject root = parseObject(raw);

        JsonObject error = optObject(root, "error");
        if (error != null) {
            String message = optString(error, "message", "unspecified error");
            if (message.toLowerCase(java.util.Locale.ROOT).contains("model")
                    && message.toLowerCase(java.util.Locale.ROOT).contains("not found")) {
                throw new ModelException.ModelMissing(request.model(), List.of());
            }
            throw new ModelException.Protocol("backend reported: " + message);
        }

        JsonArray choices = optArray(root, "choices");
        if (choices == null || choices.isEmpty()) {
            throw new ModelException.Protocol("/chat/completions response had no choices");
        }
        JsonObject choice = choices.get(0).getAsJsonObject();
        JsonObject message = optObject(choice, "message");
        if (message == null) {
            throw new ModelException.Protocol("a choice had no 'message' object");
        }

        JsonObject usage = optObject(root, "usage");
        int promptTokens = usage == null ? -1 : optInt(usage, "prompt_tokens", -1);
        int outputTokens = usage == null ? -1 : optInt(usage, "completion_tokens", -1);

        return new ChatResponse(
                optString(message, "content", ""),
                optString(root, "model", request.model()),
                ChatResponse.FinishReason.parse(optString(choice, "finish_reason", "stop")),
                promptTokens, outputTokens,
                elapsed(startNanos), useDialect, false);
    }

    static List<String> parseModelIds(String raw) {
        JsonObject root = parseObject(raw);
        JsonArray data = optArray(root, "data");
        if (data == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>(data.size());
        for (JsonElement element : data) {
            if (element.isJsonObject()) {
                String id = optString(element.getAsJsonObject(), "id", "");
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        }
        return ids;
    }

    @Override
    public void close() {
    }
}
