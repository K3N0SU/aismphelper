package io.github.k3n0su.aismp.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.ai.http.HttpTransport;
import io.github.k3n0su.aismp.ai.impl.OllamaConnector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaConnectorTest {

    private FakeBackend backend;
    private HttpTransport transport;
    private OllamaConnector connector;

    @BeforeEach
    void setUp() throws IOException {
        backend = new FakeBackend();
        transport = new HttpTransport(Duration.ofSeconds(2), 0, "", HttpTransport.AuthScheme.BEARER,
                Executors.newCachedThreadPool(runnable -> {
                    Thread thread = new Thread(runnable, "test-http");
                    thread.setDaemon(true);
                    return thread;
                }), line -> {
        });
        connector = new OllamaConnector(backend.baseUrl(), transport, 300, line -> {
        });
    }

    @AfterEach
    void tearDown() {
        transport.close();
        backend.close();
    }

    private static final String CHAT_OK = """
            {
              "model": "qwen2.5:14b-instruct",
              "message": {"role": "assistant", "content": "TPS is fine."},
              "done": true,
              "done_reason": "stop",
              "prompt_eval_count": 120,
              "eval_count": 8
            }
            """;

    private ChatRequest simpleRequest() {
        return ChatRequest.builder("qwen2.5:14b-instruct")
                .system("You are a server admin.")
                .user("How is TPS?")
                .temperature(0.2)
                .contextTokens(8192)
                .maxOutputTokens(256)
                .timeout(Duration.ofSeconds(5))
                .build();
    }

    @Test
    @DisplayName("parses a non-streaming chat response including token counts")
    void parsesChatResponse() throws Exception {
        backend.onJson("/api/chat", CHAT_OK);

        ChatResponse response = connector.chat(simpleRequest()).get(5, TimeUnit.SECONDS);

        assertEquals("TPS is fine.", response.content());
        assertEquals("qwen2.5:14b-instruct", response.model());
        assertEquals(ChatResponse.FinishReason.STOP, response.finishReason());
        assertEquals(120, response.promptTokens());
        assertEquals(8, response.outputTokens());
        assertEquals(128, response.totalTokens());
        assertFalse(response.fromCache());
    }

    @Test
    @DisplayName("sends messages, roles and sampling options in Ollama's expected shape")
    void sendsCorrectRequestShape() throws Exception {
        backend.onJson("/api/chat", CHAT_OK);
        connector.chat(simpleRequest()).get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/api/chat").body()).getAsJsonObject();

        assertEquals("qwen2.5:14b-instruct", sent.get("model").getAsString());
        assertFalse(sent.get("stream").getAsBoolean());

        var messages = sent.getAsJsonArray("messages");
        assertEquals(2, messages.size());
        assertEquals("system", messages.get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());

        JsonObject options = sent.getAsJsonObject("options");
        assertEquals(0.2, options.get("temperature").getAsDouble());
        assertEquals(8192, options.get("num_ctx").getAsInt());
        assertEquals(256, options.get("num_predict").getAsInt());

        assertEquals("300s", sent.get("keep_alive").getAsString());
    }

    @Test
    @DisplayName("sends the schema in the native format field, which is what enforces it")
    void sendsSchemaInFormatField() throws Exception {
        backend.onJson("/api/chat", CHAT_OK);
        connector.probeDialect().get(5, TimeUnit.SECONDS);

        JsonSchema schema = JsonSchema.object("agent_turn")
                .enumProperty("tool", "Which tool to call.", List.of("world_time", "player_teleport"), true)
                .stringProperty("reason", "Why.", true)
                .build();

        connector.chat(ChatRequest.builder("m").user("make it day").schema(schema).build())
                .get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/api/chat").body()).getAsJsonObject();

        assertTrue(sent.has("format"), "expected a 'format' field carrying the schema");
        JsonObject format = sent.getAsJsonObject("format");
        assertEquals("object", format.get("type").getAsString());
        assertTrue(format.getAsJsonObject("properties").has("tool"));

        assertFalse(format.get("additionalProperties").getAsBoolean());

        var toolEnum = format.getAsJsonObject("properties").getAsJsonObject("tool").getAsJsonArray("enum");
        assertEquals(2, toolEnum.size());
    }

    @Test
    @DisplayName("omits the format field entirely for unstructured requests")
    void omitsFormatWhenUnstructured() throws Exception {
        backend.onJson("/api/chat", CHAT_OK);
        connector.chat(simpleRequest()).get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/api/chat").body()).getAsJsonObject();
        assertFalse(sent.has("format"),
                "an unconstrained request must not carry a format field");
    }

    @Test
    @DisplayName("assembles a streamed response from newline-delimited frames")
    void assemblesStreamedResponse() throws Exception {
        backend.onLines("/api/chat", "application/x-ndjson", List.of(
                "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":\"TPS \"},\"done\":false}",
                "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":\"is \"},\"done\":false}",
                "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":\"fine.\"},\"done\":false}",
                "{\"model\":\"m\",\"message\":{\"role\":\"assistant\",\"content\":\"\"},"
                        + "\"done\":true,\"done_reason\":\"stop\","
                        + "\"prompt_eval_count\":50,\"eval_count\":3}"));

        StreamHandler.Accumulating handler = new StreamHandler.Accumulating();
        ChatResponse response = connector
                .chatStreaming(simpleRequest(), handler)
                .get(5, TimeUnit.SECONDS);

        assertEquals("TPS is fine.", response.content());
        assertEquals("TPS is fine.", handler.text(),
                "the handler should have seen every fragment");
        assertEquals(ChatResponse.FinishReason.STOP, response.finishReason());
        assertEquals(50, response.promptTokens());
        assertEquals(3, response.outputTokens());
    }

    @Test
    @DisplayName("sets stream true when streaming")
    void setsStreamFlag() throws Exception {
        backend.onLines("/api/chat", "application/x-ndjson", List.of(
                "{\"message\":{\"content\":\"hi\"},\"done\":true,\"done_reason\":\"stop\"}"));
        connector.chatStreaming(simpleRequest(), StreamHandler.noop()).get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/api/chat").body()).getAsJsonObject();
        assertTrue(sent.get("stream").getAsBoolean());
    }

    @Test
    @DisplayName("reports truncation so callers shrink the prompt instead of retrying it")
    void reportsTruncation() throws Exception {
        backend.onJson("/api/chat", """
                {"message":{"content":"{\\"tool\\":\\"wor"},"done":true,"done_reason":"length"}
                """);

        ChatResponse response = connector.chat(simpleRequest()).get(5, TimeUnit.SECONDS);

        assertEquals(ChatResponse.FinishReason.LENGTH, response.finishReason());
        assertTrue(response.wasTruncated());
    }

    @Test
    @DisplayName("lists available models from /api/tags")
    void listsModels() throws Exception {
        backend.onJson("/api/tags", """
                {"models":[{"name":"qwen2.5:14b-instruct"},{"name":"llama3.1:8b"}]}
                """);

        BackendHealth health = connector.health().get(5, TimeUnit.SECONDS);

        assertTrue(health.reachable());
        assertEquals(List.of("qwen2.5:14b-instruct", "llama3.1:8b"), health.availableModels());
    }

    @Test
    @DisplayName("reports a missing model with the list of what is installed")
    void reportsMissingModel() throws Exception {
        backend.onJson("/api/tags", "{\"models\":[{\"name\":\"llama3.1:8b\"}]}");

        BackendHealth health = connector.healthFor("qwen2.5:14b").get(5, TimeUnit.SECONDS);

        assertTrue(health.reachable());
        assertFalse(health.modelPresent());
        assertFalse(health.isUsable());
        assertTrue(health.detail().contains("llama3.1:8b"), health.detail());
    }

    @Test
    @DisplayName("an untagged configured model matches Ollama's :latest normalisation")
    void untaggedModelMatchesLatest() throws Exception {
        backend.onJson("/api/tags", "{\"models\":[{\"name\":\"llama3.1:latest\"}]}");

        BackendHealth health = connector.healthFor("llama3.1").get(5, TimeUnit.SECONDS);
        assertTrue(health.modelPresent(), "bare name should match the :latest tag");
    }

    @Test
    @DisplayName("a specific tag is never satisfied by a different tag")
    void specificTagNotSatisfiedByOther() throws Exception {
        backend.onJson("/api/tags", "{\"models\":[{\"name\":\"llama3.1:8b\"}]}");

        BackendHealth health = connector.healthFor("llama3.1:70b").get(5, TimeUnit.SECONDS);
        assertFalse(health.modelPresent(), "a specific tag must not be satisfied by a different one");
    }

    @Test
    @DisplayName("an unreachable backend is reported, not thrown")
    void unreachableIsReportedNotThrown() throws Exception {
        backend.close();

        BackendHealth health = connector.health().get(10, TimeUnit.SECONDS);

        assertFalse(health.reachable());
        assertFalse(health.isUsable());
        assertTrue(health.summary().startsWith("offline"), health.summary());
    }

    @Test
    @DisplayName("a refused connection surfaces as Unavailable and is retryable")
    void refusedConnectionIsUnavailable() {
        backend.close();

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(simpleRequest()).join());

        ModelException.Unavailable cause =
                assertInstanceOf(ModelException.Unavailable.class, thrown.getCause());
        assertTrue(cause.isRetryable());
        assertTrue(cause.operatorMessage().contains("ollama serve"), cause.operatorMessage());
    }

    @Test
    @DisplayName("an Ollama error reported with HTTP 200 is still surfaced")
    void errorFieldWithHttp200() {
        backend.onJson("/api/chat", "{\"error\":\"model 'ghost' not found, try pulling it first\"}");

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(simpleRequest()).join());
        assertInstanceOf(ModelException.ModelMissing.class, thrown.getCause());
    }

    @Test
    @DisplayName("a non-JSON body becomes a Protocol error naming the misconfiguration")
    void nonJsonBodyIsProtocolError() {
        backend.on("/api/chat", request -> FakeBackend.Response.json(200, "<html>not ollama</html>"));

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(simpleRequest()).join());

        ModelException.Protocol cause =
                assertInstanceOf(ModelException.Protocol.class, thrown.getCause());
        assertTrue(cause.operatorMessage().contains("ai.backend"),
                "should point at the likely misconfiguration: " + cause.operatorMessage());
    }

    @Test
    @DisplayName("a 404 suggests checking the backend type rather than reporting an outage")
    void notFoundSuggestsBackendMismatch() {
        backend.onStatus("/api/chat", 404, "not found");

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(simpleRequest()).join());
        assertInstanceOf(ModelException.Protocol.class, thrown.getCause());
    }

    @Test
    @DisplayName("embeddings are parsed into float vectors")
    void parsesEmbeddings() throws Exception {
        backend.onJson("/api/embed", "{\"embeddings\":[[0.1,0.2,0.3],[0.4,0.5,0.6]]}");

        List<float[]> vectors = connector
                .embed(List.of("first", "second"), "nomic-embed-text")
                .get(5, TimeUnit.SECONDS);

        assertEquals(2, vectors.size());
        assertEquals(3, vectors.get(0).length);
        assertEquals(0.1f, vectors.get(0)[0], 1e-6);
        assertEquals(0.6f, vectors.get(1)[2], 1e-6);
    }

    @Test
    @DisplayName("an embedding response without vectors names the likely cause")
    void embeddingsMissingArray() {
        backend.onJson("/api/embed", "{\"unexpected\":true}");

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.embed(List.of("x"), "qwen2.5:14b").join());

        ModelException.Protocol cause =
                assertInstanceOf(ModelException.Protocol.class, thrown.getCause());
        assertTrue(cause.getMessage().contains("embedding model"), cause.getMessage());
    }

    @Test
    @DisplayName("embedding an empty list makes no HTTP call at all")
    void emptyEmbedIsFree() throws Exception {
        List<float[]> vectors = connector.embed(List.of(), "any").get(2, TimeUnit.SECONDS);
        assertTrue(vectors.isEmpty());
        assertEquals(0, backend.totalRequests());
    }

    @Test
    @DisplayName("the dialect is the native schema-enforcing format")
    void dialectIsNativeFormat() throws Exception {
        StructuredOutputDialect dialect = connector.probeDialect().get(5, TimeUnit.SECONDS);

        assertEquals(StructuredOutputDialect.OLLAMA_FORMAT_SCHEMA, dialect);
        assertTrue(dialect.enforcesSchema(),
                "this is the whole reason Ollama is the recommended backend");
        assertEquals(0, backend.totalRequests());
    }

    @Test
    @DisplayName("downgrading walks the ladder and then stops")
    void downgradeWalksLadder() throws Exception {
        connector.probeDialect().get(5, TimeUnit.SECONDS);
        assertEquals(StructuredOutputDialect.OLLAMA_FORMAT_SCHEMA, connector.dialect());

        assertTrue(connector.downgradeDialect());
        assertEquals(StructuredOutputDialect.OLLAMA_FORMAT_JSON, connector.dialect());

        assertTrue(connector.downgradeDialect());
        assertEquals(StructuredOutputDialect.NONE, connector.dialect());

        assertFalse(connector.downgradeDialect());
    }

    @Test
    @DisplayName("after downgrading to json mode the schema object is no longer sent")
    void downgradedDialectSendsFormatJson() throws Exception {
        backend.onJson("/api/chat", CHAT_OK);
        connector.probeDialect().get(5, TimeUnit.SECONDS);
        connector.downgradeDialect();

        JsonSchema schema = JsonSchema.object("t")
                .stringProperty("a", "A value.", true)
                .build();
        connector.chat(ChatRequest.builder("m").user("hi").schema(schema).build())
                .get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/api/chat").body()).getAsJsonObject();
        assertTrue(sent.get("format").isJsonPrimitive(),
                "format should be the string \"json\", not a schema object");
        assertEquals("json", sent.get("format").getAsString());
    }
}
