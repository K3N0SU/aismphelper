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
import io.github.k3n0su.aismp.ai.http.SseLineDecoder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class GeminiConnector implements LocalModelConnector {

    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com";

    public static final String DEFAULT_MODEL = "gemini-2.0-flash";

    public static final String DEFAULT_EMBEDDING_MODEL = "text-embedding-004";

    private final String baseUrl;
    private final HttpTransport transport;
    private final String configuredModel;
    private final Consumer<String> debugLog;
    private final AtomicReference<StructuredOutputDialect> dialect = new AtomicReference<>();

    public GeminiConnector(String baseUrl, HttpTransport transport, String model,
                           Consumer<String> debugLog) {
        this.baseUrl = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : stripSlash(baseUrl);
        this.transport = transport;
        this.configuredModel = model;
        this.debugLog = debugLog == null ? line -> {
        } : debugLog;
    }

    @Override
    public String id() {
        return "gemini";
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
        return chatOnce(request, effectiveDialect(request))
                .handle((response, error) -> {
                    if (error != null && isSchemaRejection(error) && downgradeDialect()) {
                        debugLog.accept("gemini: schema was rejected, retrying with "
                                + dialect.get().description());
                        return chatOnce(request, effectiveDialect(request));
                    }
                    return error != null
                            ? CompletableFuture.<ChatResponse>failedFuture(error)
                            : CompletableFuture.completedFuture(response);
                })
                .thenCompose(stage -> stage);
    }

    private CompletableFuture<ChatResponse> chatOnce(ChatRequest request,
                                                     StructuredOutputDialect useDialect) {
        long startNanos = System.nanoTime();
        String body = buildRequestBody(request, useDialect);

        return transport.postJson(generateUrl(request.model(), false), body, request.timeout())
                .thenApply(raw -> parseResponse(raw, startNanos, request, useDialect))
                .exceptionallyCompose(error -> CompletableFuture.failedFuture(
                        retranslate(error, request.model())));
    }

    private static Throwable retranslate(Throwable error, String model) {
        Throwable unwrapped = error instanceof java.util.concurrent.CompletionException && error.getCause() != null
                ? error.getCause()
                : error;

        String message = unwrapped.getMessage();
        if (message == null) {
            return unwrapped;
        }
        int start = message.indexOf('{');
        int end = message.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return unwrapped;
        }
        try {
            JsonElement parsed = JsonParser.parseString(message.substring(start, end + 1));
            if (!parsed.isJsonObject()) {
                return unwrapped;
            }
            JsonObject apiError = optObject(parsed.getAsJsonObject(), "error");
            return apiError == null ? unwrapped : translateApiError(apiError, model);
        } catch (JsonSyntaxException | IllegalStateException e) {
            return unwrapped;
        }
    }

    private static boolean isSchemaRejection(Throwable error) {
        Throwable cause = error;
        while (cause != null) {
            if (cause instanceof ModelException.Protocol) {
                String message = cause.getMessage() == null
                        ? "" : cause.getMessage().toLowerCase(Locale.ROOT);
                boolean rejected = message.contains("http 400") || message.contains("invalid_argument")
                        || message.contains("http 422");
                if (rejected && (message.contains("schema") || message.contains("responseschema")
                        || message.contains("generationconfig"))) {
                    return true;
                }
            }
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return false;
    }

    @Override
    public CompletableFuture<ChatResponse> chatStreaming(ChatRequest request, StreamHandler handler) {
        long startNanos = System.nanoTime();
        StreamHandler sink = handler == null ? StreamHandler.noop() : handler;
        StructuredOutputDialect useDialect = effectiveDialect(request);
        String body = buildRequestBody(request, useDialect);

        StringBuilder assembled = new StringBuilder();
        String[] finishReason = {null};
        String[] servedModel = {request.model()};
        int[] tokenCounts = {-1, -1};

        return transport.postStreamingLines(generateUrl(request.model(), true), body,
                        request.timeout(), line -> SseLineDecoder.payload(line).ifPresent(json -> {
                            JsonObject frame = parseObject(json);
                            JsonObject candidate = firstCandidate(frame);
                            if (candidate != null) {
                                String fragment = extractText(candidate);
                                if (!fragment.isEmpty()) {
                                    assembled.append(fragment);
                                    sink.onToken(fragment);
                                }
                                String reason = optString(candidate, "finishReason", "");
                                if (!reason.isEmpty()) {
                                    finishReason[0] = reason;
                                }
                            }
                            JsonObject usage = optObject(frame, "usageMetadata");
                            if (usage != null) {
                                tokenCounts[0] = optInt(usage, "promptTokenCount", tokenCounts[0]);
                                tokenCounts[1] = optInt(usage, "candidatesTokenCount", tokenCounts[1]);
                            }
                            servedModel[0] = optString(frame, "modelVersion", servedModel[0]);
                        }))
                .thenApply(ignored -> {
                    ChatResponse response = new ChatResponse(
                            assembled.toString(),
                            servedModel[0],
                            parseFinishReason(finishReason[0]),
                            tokenCounts[0],
                            tokenCounts[1],
                            elapsed(startNanos),
                            useDialect,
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
        String embeddingModel = model == null || model.isBlank() ? DEFAULT_EMBEDDING_MODEL : model;

        JsonObject payload = new JsonObject();
        JsonArray requests = new JsonArray();
        for (String text : texts) {
            JsonObject one = new JsonObject();
            one.addProperty("model", "models/" + embeddingModel);
            JsonObject content = new JsonObject();
            JsonArray parts = new JsonArray();
            JsonObject part = new JsonObject();
            part.addProperty("text", text);
            parts.add(part);
            content.add("parts", parts);
            one.add("content", content);
            requests.add(one);
        }
        payload.add("requests", requests);

        String url = baseUrl + "/v1beta/models/" + encode(embeddingModel) + ":batchEmbedContents";
        return transport.postJson(url, payload.toString(), Duration.ofSeconds(60))
                .thenApply(raw -> {
                    JsonObject root = parseObject(raw);
                    JsonArray embeddings = optArray(root, "embeddings");
                    if (embeddings == null) {
                        throw new ModelException.Protocol(
                                "batchEmbedContents returned no 'embeddings' array. Is '"
                                        + embeddingModel + "' an embedding model? "
                                        + "Google's is 'text-embedding-004'.");
                    }
                    List<float[]> vectors = new ArrayList<>(embeddings.size());
                    for (JsonElement element : embeddings) {
                        JsonArray values = optArray(element.getAsJsonObject(), "values");
                        if (values == null) {
                            continue;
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
        return transport.getJson(baseUrl + "/v1beta/models", Duration.ofSeconds(10))
                .thenApply(raw -> BackendHealth.healthy(
                        parseModelNames(raw), elapsed(startNanos), dialect.get()))
                .exceptionally(error -> BackendHealth.unreachable(
                        baseUrl, describeAuthFailure(error), elapsed(startNanos)));
    }

    public CompletableFuture<BackendHealth> healthFor(String model) {
        long startNanos = System.nanoTime();
        return transport.getJson(baseUrl + "/v1beta/models", Duration.ofSeconds(10))
                .thenApply(raw -> {
                    List<String> models = parseModelNames(raw);
                    boolean present = models.stream().anyMatch(name -> matchesModel(name, model));
                    return present
                            ? BackendHealth.healthy(models, elapsed(startNanos), dialect.get())
                            : BackendHealth.modelMissing(model, models, elapsed(startNanos));
                })
                .exceptionally(error -> BackendHealth.unreachable(
                        baseUrl, describeAuthFailure(error), elapsed(startNanos)));
    }

    static boolean matchesModel(String reported, String configured) {
        if (reported == null || configured == null) {
            return false;
        }
        String bare = reported.startsWith("models/") ? reported.substring("models/".length()) : reported;
        return bare.equalsIgnoreCase(configured) || reported.equalsIgnoreCase(configured);
    }

    @Override
    public CompletableFuture<StructuredOutputDialect> probeDialect() {
        dialect.set(StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA);
        debugLog.accept("gemini: using " + StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA.description());
        return CompletableFuture.completedFuture(StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA);
    }

    public boolean downgradeDialect() {
        StructuredOutputDialect[] ladder = StructuredOutputDialect.geminiLadder();
        StructuredOutputDialect current = dialect.get();
        for (int i = 0; i < ladder.length - 1; i++) {
            if (ladder[i] == current) {
                dialect.set(ladder[i + 1]);
                debugLog.accept("gemini: downgrading structured output from " + current.description()
                        + " to " + ladder[i + 1].description());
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
        return current == null ? StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA : current;
    }

    private String generateUrl(String model, boolean streaming) {
        String method = streaming ? ":streamGenerateContent?alt=sse" : ":generateContent";
        return baseUrl + "/v1beta/models/" + encode(model) + method;
    }

    String buildRequestBody(ChatRequest request, StructuredOutputDialect useDialect) {
        JsonObject root = new JsonObject();

        StringBuilder systemText = new StringBuilder();
        List<ChatMessage> turns = new ArrayList<>();
        for (ChatMessage message : request.messages()) {
            if (message.role() == ChatMessage.Role.SYSTEM) {
                if (systemText.length() > 0) {
                    systemText.append("\n\n");
                }
                systemText.append(message.content());
            } else {
                turns.add(message);
            }
        }
        if (systemText.length() > 0) {
            root.add("systemInstruction", textContent(null, systemText.toString()));
        }

        root.add("contents", buildContents(turns));

        JsonObject generationConfig = new JsonObject();
        generationConfig.addProperty("temperature", request.temperature());
        generationConfig.addProperty("topP", request.topP());
        if (request.maxOutputTokens() > 0) {
            generationConfig.addProperty("maxOutputTokens", request.maxOutputTokens());
        }
        if (!request.stopSequences().isEmpty()) {
            JsonArray stops = new JsonArray();
            request.stopSequences().forEach(stops::add);
            generationConfig.add("stopSequences", stops);
        }

        if (useDialect != null && request.schema() != null) {
            applySchema(generationConfig, request.schema(), useDialect);
        }
        root.add("generationConfig", generationConfig);

        root.add("safetySettings", relaxedSafetySettings());

        return root.toString();
    }

    private static JsonArray buildContents(List<ChatMessage> turns) {
        JsonArray contents = new JsonArray();
        String pendingRole = null;
        StringBuilder pendingText = new StringBuilder();

        for (ChatMessage message : turns) {
            String role = message.role() == ChatMessage.Role.ASSISTANT ? "model" : "user";
            if (pendingRole == null) {
                pendingRole = role;
                pendingText.append(message.content());
            } else if (pendingRole.equals(role)) {
                pendingText.append("\n\n").append(message.content());
            } else {
                contents.add(textContent(pendingRole, pendingText.toString()));
                pendingRole = role;
                pendingText.setLength(0);
                pendingText.append(message.content());
            }
        }
        if (pendingRole != null) {
            contents.add(textContent(pendingRole, pendingText.toString()));
        }

        if (contents.isEmpty()) {
            contents.add(textContent("user", "Proceed."));
        }
        return contents;
    }

    private static JsonObject textContent(String role, String text) {
        JsonObject content = new JsonObject();
        if (role != null) {
            content.addProperty("role", role);
        }
        JsonArray parts = new JsonArray();
        JsonObject part = new JsonObject();
        part.addProperty("text", text);
        parts.add(part);
        content.add("parts", parts);
        return content;
    }

    private void applySchema(JsonObject generationConfig, JsonSchema schema,
                             StructuredOutputDialect useDialect) {
        switch (useDialect) {
            case GEMINI_RESPONSE_SCHEMA -> {
                JsonObject sanitized = GeminiSchema.sanitize(parseObject(schema.json()));
                if (GeminiSchema.isUnusable(sanitized)) {
                    debugLog.accept("gemini: schema '" + schema.name()
                            + "' had no fields Gemini accepts, falling back to JSON mode");
                    generationConfig.addProperty("responseMimeType", "application/json");
                    return;
                }
                GeminiSchema.applyPropertyOrdering(sanitized);
                generationConfig.addProperty("responseMimeType", "application/json");
                generationConfig.add("responseSchema", sanitized);
            }
            case GEMINI_JSON_MIME -> generationConfig.addProperty("responseMimeType", "application/json");
            default -> {
            }
        }
    }

    private static JsonArray relaxedSafetySettings() {
        JsonArray settings = new JsonArray();
        for (String category : List.of("HARM_CATEGORY_HARASSMENT", "HARM_CATEGORY_HATE_SPEECH",
                "HARM_CATEGORY_SEXUALLY_EXPLICIT", "HARM_CATEGORY_DANGEROUS_CONTENT")) {
            JsonObject setting = new JsonObject();
            setting.addProperty("category", category);
            setting.addProperty("threshold", "BLOCK_ONLY_HIGH");
            settings.add(setting);
        }
        return settings;
    }

    private ChatResponse parseResponse(String raw, long startNanos, ChatRequest request,
                                       StructuredOutputDialect useDialect) {
        JsonObject root = parseObject(raw);

        JsonObject error = optObject(root, "error");
        if (error != null) {
            throw translateApiError(error, request.model());
        }

        JsonObject candidate = firstCandidate(root);
        if (candidate == null) {
            JsonObject feedback = optObject(root, "promptFeedback");
            String blockReason = feedback == null ? "" : optString(feedback, "blockReason", "");
            if (!blockReason.isEmpty()) {
                throw new ModelException.Protocol("Gemini blocked the prompt (" + blockReason
                        + "). This usually means a player's chat text quoted in the request tripped a "
                        + "safety filter. The request was not run.");
            }
            throw new ModelException.Protocol("Gemini returned no candidates and no error.");
        }

        String finishReason = optString(candidate, "finishReason", "STOP");
        String text = extractText(candidate);

        if (text.isEmpty() && "SAFETY".equalsIgnoreCase(finishReason)) {
            throw new ModelException.Protocol(
                    "Gemini stopped the response for safety reasons and returned nothing. If this recurs "
                            + "on moderation requests, the behavioural report being quoted is the likeliest "
                            + "trigger.");
        }

        JsonObject usage = optObject(root, "usageMetadata");
        return new ChatResponse(
                text,
                optString(root, "modelVersion", request.model()),
                parseFinishReason(finishReason),
                usage == null ? -1 : optInt(usage, "promptTokenCount", -1),
                usage == null ? -1 : optInt(usage, "candidatesTokenCount", -1),
                elapsed(startNanos),
                useDialect,
                false);
    }

    private static ModelException translateApiError(JsonObject error, String model) {
        int code = optInt(error, "code", 0);
        String message = optString(error, "message", "unknown error");
        String status = optString(error, "status", "");

        boolean keyProblem = code == 401 || code == 403
                || "PERMISSION_DENIED".equals(status) || "UNAUTHENTICATED".equals(status)
                || message.toLowerCase(Locale.ROOT).contains("api key")
                || message.toLowerCase(Locale.ROOT).contains("api_key");
        if (keyProblem) {
            return new ModelException.Protocol("Gemini rejected the API key (" + message.strip()
                    + "). Check ai.api-key in config.yml. A free key is created at "
                    + "https://aistudio.google.com/apikey");
        }
        if (code == 429 || "RESOURCE_EXHAUSTED".equals(status)) {
            return new ModelException.Unavailable("gemini",
                    "rate limit reached on your Gemini quota (" + message
                            + "). The free tier allows a limited number of requests per minute; "
                            + "lower security.requests-per-minute or wait.", null);
        }
        if (code == 404 || "NOT_FOUND".equals(status)) {
            return new ModelException.ModelMissing(model, List.of());
        }
        return new ModelException.Protocol("Gemini reported: " + message
                + (status.isEmpty() ? "" : " (" + status + ")"));
    }

    private static String describeAuthFailure(Throwable error) {
        String message = rootMessage(error);
        String lower = message.toLowerCase(Locale.ROOT);
        if (lower.contains("403") || lower.contains("401") || lower.contains("api key")
                || lower.contains("unauthenticated")) {
            return message + " — this is almost always a missing or wrong ai.api-key. "
                    + "Create a free key at https://aistudio.google.com/apikey";
        }
        return message;
    }

    private static ChatResponse.FinishReason parseFinishReason(String raw) {
        if (raw == null || raw.isBlank()) {
            return ChatResponse.FinishReason.parse("stop");
        }
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "MAX_TOKENS" -> ChatResponse.FinishReason.parse("length");
            case "STOP" -> ChatResponse.FinishReason.parse("stop");
            default -> ChatResponse.FinishReason.parse(raw.toLowerCase(Locale.ROOT));
        };
    }

    private static String extractText(JsonObject candidate) {
        JsonObject content = optObject(candidate, "content");
        if (content == null) {
            return "";
        }
        JsonArray parts = optArray(content, "parts");
        if (parts == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (JsonElement element : parts) {
            if (element.isJsonObject()) {
                out.append(optString(element.getAsJsonObject(), "text", ""));
            }
        }
        return out.toString();
    }

    private static JsonObject firstCandidate(JsonObject root) {
        JsonArray candidates = optArray(root, "candidates");
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        JsonElement first = candidates.get(0);
        return first.isJsonObject() ? first.getAsJsonObject() : null;
    }

    static List<String> parseModelNames(String raw) {
        JsonObject root = parseObject(raw);
        JsonArray models = optArray(root, "models");
        if (models == null) {
            return List.of();
        }
        List<String> names = new ArrayList<>(models.size());
        for (JsonElement element : models) {
            if (!element.isJsonObject()) {
                continue;
            }
            String name = optString(element.getAsJsonObject(), "name", "");
            if (name.startsWith("models/")) {
                name = name.substring("models/".length());
            }
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }

    @Override
    public void close() {
    }

    private static String stripSlash(String url) {
        String trimmed = url.strip();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String encode(String segment) {
        return java.net.URLEncoder.encode(segment, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    private static Duration elapsed(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private static String rootMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }

    private static JsonObject parseObject(String raw) {
        try {
            JsonElement parsed = JsonParser.parseString(raw == null ? "" : raw);
            if (!parsed.isJsonObject()) {
                throw new ModelException.Protocol(
                        "expected a JSON object from Gemini but got " + shortForm(raw));
            }
            return parsed.getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException e) {
            throw new ModelException.Protocol(
                    "could not parse Gemini's response as JSON: " + shortForm(raw));
        }
    }

    private static String shortForm(String raw) {
        if (raw == null || raw.isBlank()) {
            return "an empty body";
        }
        String stripped = raw.strip();
        return stripped.length() <= 200 ? stripped : stripped.substring(0, 200) + "…";
    }

    private static JsonObject optObject(JsonObject root, String key) {
        JsonElement element = root.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static JsonArray optArray(JsonObject root, String key) {
        JsonElement element = root.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static String optString(JsonObject root, String key, String fallback) {
        JsonElement element = root.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : fallback;
    }

    private static int optInt(JsonObject root, String key, int fallback) {
        JsonElement element = root.get(key);
        try {
            return element != null && element.isJsonPrimitive() ? element.getAsInt() : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
