package io.github.k3n0su.aismp.ai.impl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.ai.ChatMessage;
import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.FakeBackend;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.ai.ModelException;
import io.github.k3n0su.aismp.ai.StructuredOutputDialect;
import io.github.k3n0su.aismp.ai.http.HttpTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiConnectorTest {

    private static final String GENERATE = "/v1beta/models/gemini-2.0-flash:generateContent";
    private static final String STREAM = "/v1beta/models/gemini-2.0-flash:streamGenerateContent";
    private static final String MODELS = "/v1beta/models";

    private FakeBackend backend;
    private HttpTransport transport;
    private GeminiConnector connector;

    @BeforeEach
    void setUp() throws IOException {
        backend = new FakeBackend();
        transport = new HttpTransport(Duration.ofSeconds(2), 0, "test-key",
                HttpTransport.AuthScheme.GOOGLE_API_KEY,
                Executors.newCachedThreadPool(runnable -> {
                    Thread thread = new Thread(runnable, "GeminiTest");
                    thread.setDaemon(true);
                    return thread;
                }),
                line -> {
                });
        connector = new GeminiConnector(backend.baseUrl(), transport, "gemini-2.0-flash", line -> {
        });
    }

    @AfterEach
    void tearDown() {
        transport.close();
        backend.close();
    }

    private static String candidate(String text) {
        return "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\""
                + text + "\"}]},\"finishReason\":\"STOP\"}],"
                + "\"usageMetadata\":{\"promptTokenCount\":42,\"candidatesTokenCount\":7},"
                + "\"modelVersion\":\"gemini-2.0-flash-001\"}";
    }

    private static ChatRequest request(ChatMessage... messages) {
        return ChatRequest.builder("gemini-2.0-flash")
                .messages(List.of(messages))
                .timeout(Duration.ofSeconds(3))
                .maxOutputTokens(256)
                .build();
    }

    private ChatResponse chat(ChatRequest request) throws Exception {
        return connector.chat(request).get(5, TimeUnit.SECONDS);
    }

    private JsonObject sentBody(String path) {
        FakeBackend.Request sent = backend.lastRequestTo(path);
        assertNotNull(sent, "no request reached " + path);
        return JsonParser.parseString(sent.body()).getAsJsonObject();
    }

    @Nested
    @DisplayName("request shape")
    class RequestShape {

        @Test
        @DisplayName("the key goes in x-goog-api-key, never in the URL")
        void keyIsAHeader() throws Exception {
            backend.onJson(GENERATE, candidate("hello"));
            chat(request(ChatMessage.user("hi")));

            FakeBackend.Request sent = backend.lastRequestTo(GENERATE);
            assertEquals("test-key", sent.headers().get("X-goog-api-key"));
            assertFalse(sent.path().contains("test-key"));
            assertFalse(sent.headers().containsKey("Authorization"),
                    "Google does not use a bearer token, and sending one is noise");
        }

        @Test
        @DisplayName("a system message becomes systemInstruction, not a conversation turn")
        void systemBecomesInstruction() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(request(ChatMessage.system("Never punish players."), ChatMessage.user("hi")));

            JsonObject body = sentBody(GENERATE);
            assertTrue(body.has("systemInstruction"));
            assertTrue(body.getAsJsonObject("systemInstruction").toString()
                    .contains("Never punish players."));
            assertEquals(1, body.getAsJsonArray("contents").size(),
                    "the system message must not also appear as a turn");
        }

        @Test
        @DisplayName("several system messages are merged into one instruction")
        void systemMessagesMerge() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(request(ChatMessage.system("First."), ChatMessage.system("Second."),
                    ChatMessage.user("hi")));

            String instruction = sentBody(GENERATE).getAsJsonObject("systemInstruction").toString();
            assertTrue(instruction.contains("First."));
            assertTrue(instruction.contains("Second."));
        }

        @Test
        @DisplayName("the assistant role is renamed to model")
        void assistantBecomesModel() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(request(ChatMessage.user("a"), ChatMessage.assistant("b"), ChatMessage.user("c")));

            var contents = sentBody(GENERATE).getAsJsonArray("contents");
            assertEquals(3, contents.size());
            assertEquals("user", contents.get(0).getAsJsonObject().get("role").getAsString());
            assertEquals("model", contents.get(1).getAsJsonObject().get("role").getAsString());
            assertEquals("user", contents.get(2).getAsJsonObject().get("role").getAsString());
        }

        @Test
        @DisplayName("consecutive same-role turns are merged, since Gemini requires alternation")
        void sameRoleTurnsMerge() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(request(ChatMessage.user("tool result"), ChatMessage.user("now decide")));

            var contents = sentBody(GENERATE).getAsJsonArray("contents");
            assertEquals(1, contents.size(), "two user turns must become one");
            String text = contents.get(0).getAsJsonObject().toString();
            assertTrue(text.contains("tool result"));
            assertTrue(text.contains("now decide"));
        }

        @Test
        @DisplayName("a request with only a system message still gets a user turn")
        void emptyContentsGetsPlaceholder() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(request(ChatMessage.system("Do the thing.")));

            assertFalse(sentBody(GENERATE).getAsJsonArray("contents").isEmpty());
        }

        @Test
        @DisplayName("sampling settings go under generationConfig, and contextTokens is not sent")
        void generationConfig() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(ChatRequest.builder("gemini-2.0-flash")
                    .user("hi")
                    .temperature(0.3)
                    .topP(0.8)
                    .maxOutputTokens(128)
                    .contextTokens(8192)
                    .stopSequences(List.of("STOP"))
                    .timeout(Duration.ofSeconds(3))
                    .build());

            JsonObject config = sentBody(GENERATE).getAsJsonObject("generationConfig");
            assertEquals(0.3, config.get("temperature").getAsDouble(), 1e-9);
            assertEquals(0.8, config.get("topP").getAsDouble(), 1e-9);
            assertEquals(128, config.get("maxOutputTokens").getAsInt());
            assertTrue(config.has("stopSequences"));
            assertFalse(config.has("contextTokens"));
            assertFalse(config.has("num_ctx"));
        }

        @Test
        @DisplayName("safety thresholds are relaxed, because moderation traffic trips the defaults")
        void safetySettingsAreRelaxed() throws Exception {
            backend.onJson(GENERATE, candidate("ok"));
            chat(request(ChatMessage.user("hi")));

            var settings = sentBody(GENERATE).getAsJsonArray("safetySettings");
            assertEquals(4, settings.size());
            settings.forEach(element -> assertEquals("BLOCK_ONLY_HIGH",
                    element.getAsJsonObject().get("threshold").getAsString()));
        }
    }

    @Nested
    @DisplayName("schema handling")
    class Schema {

        private ChatRequest structured() {
            return ChatRequest.builder("gemini-2.0-flash")
                    .user("decide")
                    .schema(JsonSchema.object("turn")
                            .stringProperty("tool", "The tool to call.", true)
                            .stringProperty("reason", "Why.", false)
                            .build())
                    .timeout(Duration.ofSeconds(3))
                    .build();
        }

        @Test
        @DisplayName("additionalProperties is stripped, since Gemini rejects a schema containing it")
        void additionalPropertiesIsStripped() throws Exception {
            backend.onJson(GENERATE, candidate("{}"));
            connector.probeDialect().get(2, TimeUnit.SECONDS);
            chat(structured());

            JsonObject config = sentBody(GENERATE).getAsJsonObject("generationConfig");
            assertEquals("application/json", config.get("responseMimeType").getAsString());

            String schema = config.getAsJsonObject("responseSchema").toString();
            assertFalse(schema.contains("additionalProperties"),
                    "Gemini rejects this keyword outright: " + schema);
            assertTrue(schema.contains("\"tool\""), schema);
            assertTrue(schema.contains("\"required\""), schema);
        }

        @Test
        @DisplayName("propertyOrdering is added so the model names the tool before its arguments")
        void propertyOrderingIsAdded() throws Exception {
            backend.onJson(GENERATE, candidate("{}"));
            connector.probeDialect().get(2, TimeUnit.SECONDS);
            chat(structured());

            JsonObject schema = sentBody(GENERATE).getAsJsonObject("generationConfig")
                    .getAsJsonObject("responseSchema");
            assertTrue(schema.has("propertyOrdering"));
            assertEquals("tool", schema.getAsJsonArray("propertyOrdering").get(0).getAsString(),
                    "the decision should be generated before the arguments for it");
        }

        @Test
        @DisplayName("no schema means no responseMimeType, so free text is not forced into JSON")
        void freeTextRequestIsUnconstrained() throws Exception {
            backend.onJson(GENERATE, candidate("prose"));
            connector.probeDialect().get(2, TimeUnit.SECONDS);
            chat(request(ChatMessage.user("explain this")));

            JsonObject config = sentBody(GENERATE).getAsJsonObject("generationConfig");
            assertFalse(config.has("responseMimeType"));
            assertFalse(config.has("responseSchema"));
        }

        @Test
        @DisplayName("a rejected schema downgrades and retries once, rather than failing outright")
        void schemaRejectionDowngrades() throws Exception {
            java.util.concurrent.atomic.AtomicInteger attempts =
                    new java.util.concurrent.atomic.AtomicInteger();
            backend.on(GENERATE, req -> attempts.getAndIncrement() == 0
                    ? FakeBackend.Response.json(400,
                    "{\"error\":{\"code\":400,\"status\":\"INVALID_ARGUMENT\","
                            + "\"message\":\"Invalid JSON payload: unknown name responseSchema\"}}")
                    : FakeBackend.Response.json(200, candidate("{}")));

            connector.probeDialect().get(2, TimeUnit.SECONDS);
            assertEquals(StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA, connector.dialect());

            ChatResponse response = chat(structured());

            assertEquals(2, attempts.get(), "it should have tried again with a weaker dialect");
            assertEquals(StructuredOutputDialect.GEMINI_JSON_MIME, connector.dialect());
            assertEquals("{}", response.content());
        }

        @Test
        @DisplayName("an unrelated failure does not silently abandon schema enforcement")
        void unrelatedFailureDoesNotDowngrade() throws Exception {
            backend.onStatus(GENERATE, 500, "{\"error\":{\"code\":500,\"message\":\"internal\"}}");
            connector.probeDialect().get(2, TimeUnit.SECONDS);

            assertThrows(CompletionException.class,
                    () -> connector.chat(structured()).join());
            assertEquals(StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA, connector.dialect(),
                    "a 500 says nothing about the schema and must not weaken it");
        }
    }

    @Nested
    @DisplayName("response parsing")
    class Responses {

        @Test
        @DisplayName("text, model version and token counts are read")
        void parsesASuccess() throws Exception {
            backend.onJson(GENERATE, candidate("the answer"));

            ChatResponse response = chat(request(ChatMessage.user("hi")));

            assertEquals("the answer", response.content());
            assertEquals("gemini-2.0-flash-001", response.model());
            assertEquals(42, response.promptTokens());
            assertEquals(7, response.outputTokens());
            assertFalse(response.wasTruncated());
        }

        @Test
        @DisplayName("several text parts are concatenated")
        void concatenatesParts() throws Exception {
            backend.onJson(GENERATE, "{\"candidates\":[{\"content\":{\"parts\":"
                    + "[{\"text\":\"one \"},{\"text\":\"two\"}]},\"finishReason\":\"STOP\"}]}");

            assertEquals("one two", chat(request(ChatMessage.user("hi"))).content());
        }

        @Test
        @DisplayName("MAX_TOKENS is reported as truncation, so the caller shrinks the next request")
        void maxTokensIsTruncation() throws Exception {
            backend.onJson(GENERATE, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"cut\"}]},"
                    + "\"finishReason\":\"MAX_TOKENS\"}]}");

            assertTrue(chat(request(ChatMessage.user("hi"))).wasTruncated());
        }

        @Test
        @DisplayName("a blocked prompt is named as such rather than as a broken backend")
        void blockedPromptIsExplained() {
            backend.onJson(GENERATE,
                    "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.chat(request(ChatMessage.user("hi"))).join());
            String message = thrown.getCause().getMessage();
            assertTrue(message.contains("blocked the prompt"), message);
            assertTrue(message.contains("SAFETY"), message);
        }

        @Test
        @DisplayName("a bad key is reported as a key problem, with where to get one")
        void badKeyIsExplained() {
            backend.onJson(GENERATE, "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\","
                    + "\"message\":\"API key not valid\"}}");

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.chat(request(ChatMessage.user("hi"))).join());
            String message = thrown.getCause().getMessage();
            assertTrue(message.contains("api-key"), message);
            assertTrue(message.contains("aistudio.google.com"),
                    "an operator needs to know where to get a key: " + message);
        }

        @Test
        @DisplayName("an invalid key sent as HTTP 400 is still recognised as a key problem")
        void badKeyAsHttp400IsExplained() {
            backend.onStatus(GENERATE, 400, "{\"error\":{\"code\":400,"
                    + "\"message\":\"API key not valid. Please pass a valid API key.\","
                    + "\"status\":\"INVALID_ARGUMENT\"}}");

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.chat(request(ChatMessage.user("hi"))).join());
            String message = thrown.getCause().getMessage();
            assertTrue(message.contains("rejected the API key"), message);
            assertTrue(message.contains("aistudio.google.com"), message);
        }

        @Test
        @DisplayName("an invalid-key 400 does not weaken the schema, since it says nothing about it")
        void badKeyDoesNotDowngradeSchema() {
            backend.onStatus(GENERATE, 400, "{\"error\":{\"code\":400,"
                    + "\"message\":\"API key not valid.\",\"status\":\"INVALID_ARGUMENT\"}}");
            connector.probeDialect().join();

            assertThrows(CompletionException.class,
                    () -> connector.chat(ChatRequest.builder("gemini-2.0-flash")
                            .user("x")
                            .schema(JsonSchema.object("t").stringProperty("a", "b", true).build())
                            .timeout(Duration.ofSeconds(3))
                            .build()).join());

            assertEquals(StructuredOutputDialect.GEMINI_RESPONSE_SCHEMA, connector.dialect());
        }

        @Test
        @DisplayName("a 429 sent as a transport error is still reported as a rate limit")
        void rateLimitAsTransportError() {
            backend.onStatus(GENERATE, 429, "{\"error\":{\"code\":429,"
                    + "\"status\":\"RESOURCE_EXHAUSTED\",\"message\":\"Quota exceeded\"}}");

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.chat(request(ChatMessage.user("hi"))).join());
            assertTrue(thrown.getCause().getMessage().toLowerCase().contains("rate limit"),
                    thrown.getCause().getMessage());
        }

        @Test
        @DisplayName("a rate limit is reported as temporary, not as a broken configuration")
        void rateLimitIsExplained() {
            backend.onJson(GENERATE, "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\","
                    + "\"message\":\"Quota exceeded\"}}");

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.chat(request(ChatMessage.user("hi"))).join());
            assertTrue(thrown.getCause() instanceof ModelException.Unavailable,
                    "a quota limit is a temporary outage, not a protocol error");
            assertTrue(thrown.getCause().getMessage().contains("rate limit"),
                    thrown.getCause().getMessage());
        }

        @Test
        @DisplayName("a non-JSON body is a protocol error naming the misconfiguration")
        void nonJsonBody() {
            backend.on(GENERATE, req -> FakeBackend.Response.json(200, "<html>not an API</html>"));

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.chat(request(ChatMessage.user("hi"))).join());
            assertTrue(thrown.getCause() instanceof ModelException.Protocol);
        }
    }

    @Nested
    @DisplayName("streaming")
    class Streaming {

        @Test
        @DisplayName("SSE frames are assembled and tokens delivered as they arrive")
        void assemblesStream() throws Exception {
            backend.onLines(STREAM, "text/event-stream", List.of(
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hel\"}]}}]}",
                    "",
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"lo\"}]},"
                            + "\"finishReason\":\"STOP\"}],"
                            + "\"usageMetadata\":{\"promptTokenCount\":5,\"candidatesTokenCount\":2}}",
                    ""));

            StringBuilder tokens = new StringBuilder();
            ChatResponse response = connector.chatStreaming(
                            request(ChatMessage.user("hi")), tokens::append)
                    .get(5, TimeUnit.SECONDS);

            assertEquals("Hello", response.content());
            assertEquals("Hello", tokens.toString(), "tokens should stream, not arrive all at once");
            assertEquals(5, response.promptTokens());
        }
    }

    @Nested
    @DisplayName("health and models")
    class Health {

        @Test
        @DisplayName("model names are reported without Google's models/ prefix")
        void stripsModelPrefix() throws Exception {
            backend.onJson(MODELS, "{\"models\":[{\"name\":\"models/gemini-2.0-flash\"},"
                    + "{\"name\":\"models/text-embedding-004\"}]}");

            var health = connector.health().get(5, TimeUnit.SECONDS);

            assertTrue(health.reachable());
            assertTrue(health.availableModels().contains("gemini-2.0-flash"),
                    health.availableModels().toString());
        }

        @Test
        @DisplayName("a configured model present on the account is matched despite the prefix")
        void matchesConfiguredModel() throws Exception {
            backend.onJson(MODELS, "{\"models\":[{\"name\":\"models/gemini-2.0-flash\"}]}");

            var health = connector.healthFor("gemini-2.0-flash").get(5, TimeUnit.SECONDS);
            assertTrue(health.modelPresent());
            assertTrue(health.isUsable());
        }

        @Test
        @DisplayName("a model the key cannot reach is reported as missing, with the available list")
        void missingModelListsAlternatives() throws Exception {
            backend.onJson(MODELS, "{\"models\":[{\"name\":\"models/gemini-1.5-flash\"}]}");

            var health = connector.healthFor("gemini-9.9-ultra").get(5, TimeUnit.SECONDS);
            assertTrue(health.reachable());
            assertFalse(health.modelPresent());
            assertTrue(health.availableModels().contains("gemini-1.5-flash"));
        }

        @Test
        @DisplayName("an auth failure on the health check points at the key")
        void healthExplainsAuthFailure() throws Exception {
            backend.onStatus(MODELS, 403, "{\"error\":{\"code\":403,\"message\":\"API key not valid\"}}");

            var health = connector.health().get(5, TimeUnit.SECONDS);

            assertFalse(health.reachable());
            assertTrue(health.detail().contains("aistudio.google.com"), health.detail());
        }
    }

    @Nested
    @DisplayName("embeddings")
    class Embeddings {

        @Test
        @DisplayName("a batch is embedded in one request rather than one per text")
        void batchesEmbeddings() throws Exception {
            backend.onJson("/v1beta/models/text-embedding-004:batchEmbedContents",
                    "{\"embeddings\":[{\"values\":[0.1,0.2]},{\"values\":[0.3,0.4]}]}");

            List<float[]> vectors = connector.embed(List.of("one", "two"), "text-embedding-004")
                    .get(5, TimeUnit.SECONDS);

            assertEquals(2, vectors.size());
            assertEquals(0.1f, vectors.get(0)[0], 1e-6);
            assertEquals(1, backend.countRequestsTo(
                            "/v1beta/models/text-embedding-004:batchEmbedContents"),
                    "two texts must not become two HTTP requests");
        }

        @Test
        @DisplayName("an empty input list makes no request at all")
        void emptyInputSkipsTheNetwork() throws Exception {
            assertTrue(connector.embed(List.of(), "text-embedding-004")
                    .get(2, TimeUnit.SECONDS).isEmpty());
            assertEquals(0, backend.totalRequests());
        }

        @Test
        @DisplayName("a wrong embedding model is reported with the right one named")
        void wrongEmbeddingModelIsExplained() {
            backend.onJson("/v1beta/models/gemini-2.0-flash:batchEmbedContents", "{\"candidates\":[]}");

            CompletionException thrown = assertThrows(CompletionException.class,
                    () -> connector.embed(List.of("x"), "gemini-2.0-flash").join());
            assertTrue(thrown.getCause().getMessage().contains("text-embedding-004"),
                    thrown.getCause().getMessage());
        }
    }
}
