package io.github.k3n0su.aismp.ai.impl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.ai.BackendHealth;
import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.FakeBackend;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.ai.ModelException;
import io.github.k3n0su.aismp.ai.StreamHandler;
import io.github.k3n0su.aismp.ai.StructuredOutputDialect;
import io.github.k3n0su.aismp.ai.http.HttpTransport;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleConnectorTest {

    private FakeBackend backend;
    private HttpTransport transport;
    private OpenAiCompatibleConnector connector;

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
        connector = new OpenAiCompatibleConnector(backend.baseUrl(), transport, "test-model", line -> {
        });
    }

    @AfterEach
    void tearDown() {
        transport.close();
        backend.close();
    }

    private static String completion(String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", "assistant");
        message.addProperty("content", content);
        JsonObject choice = new JsonObject();
        choice.add("message", message);
        choice.addProperty("finish_reason", "stop");
        var choices = new com.google.gson.JsonArray();
        choices.add(choice);
        JsonObject usage = new JsonObject();
        usage.addProperty("prompt_tokens", 42);
        usage.addProperty("completion_tokens", 7);
        JsonObject root = new JsonObject();
        root.addProperty("model", "test-model");
        root.add("choices", choices);
        root.add("usage", usage);
        return root.toString();
    }

    private static final String CONFORMING_PROBE = "{\"answer\": 7}";

    @Test
    @DisplayName("parses a chat response with usage counts")
    void parsesChatResponse() throws Exception {
        backend.onJson("/chat/completions", completion("All good."));

        ChatResponse response = connector
                .chat(ChatRequest.builder("test-model").user("hi").build())
                .get(5, TimeUnit.SECONDS);

        assertEquals("All good.", response.content());
        assertEquals(ChatResponse.FinishReason.STOP, response.finishReason());
        assertEquals(42, response.promptTokens());
        assertEquals(7, response.outputTokens());
    }

    @Test
    @DisplayName("sends sampling parameters at the top level, not nested")
    void sendsFlatSamplingParameters() throws Exception {
        backend.onJson("/chat/completions", completion("ok"));
        connector.chat(ChatRequest.builder("test-model")
                .user("hi").temperature(0.3).topP(0.8).maxOutputTokens(128).build())
                .get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/chat/completions").body()).getAsJsonObject();

        assertEquals(0.3, sent.get("temperature").getAsDouble());
        assertEquals(0.8, sent.get("top_p").getAsDouble());
        assertEquals(128, sent.get("max_tokens").getAsInt());
    }

    @Test
    @DisplayName("picks json_schema when the backend genuinely enforces it")
    void probePicksJsonSchemaWhenEnforced() throws Exception {
        backend.onJson("/chat/completions", completion(CONFORMING_PROBE));

        StructuredOutputDialect dialect = connector.probeDialect().get(10, TimeUnit.SECONDS);

        assertEquals(StructuredOutputDialect.OPENAI_JSON_SCHEMA, dialect);
        assertTrue(dialect.enforcesSchema());
        assertEquals(1, backend.countRequestsTo("/chat/completions"),
                "the first rung succeeded, so no further probing should have happened");
    }

    @Test
    @DisplayName("rejects a dialect that is accepted but not enforced, and moves down the ladder")
    void probeRejectsAcceptedButUnenforcedDialect() throws Exception {
        AtomicInteger attempt = new AtomicInteger();
        backend.on("/chat/completions", request -> {
            JsonObject sent = JsonParser.parseString(request.body()).getAsJsonObject();
            attempt.incrementAndGet();
            JsonObject format = sent.getAsJsonObject("response_format");
            boolean flattenedWithSchema = format != null
                    && "json_object".equals(format.get("type").getAsString())
                    && format.has("schema");
            return FakeBackend.Response.json(200,
                    completion(flattenedWithSchema ? CONFORMING_PROBE : "Sure! Here you go: seven."));
        });

        StructuredOutputDialect dialect = connector.probeDialect().get(15, TimeUnit.SECONDS);

        assertEquals(StructuredOutputDialect.OPENAI_JSON_OBJECT_WITH_SCHEMA, dialect);
        assertTrue(attempt.get() >= 2,
                "should have tried json_schema first and rejected its unenforced reply");
    }

    @Test
    @DisplayName("moves past a dialect the backend rejects with HTTP 400")
    void probeSkipsRejectedDialect() throws Exception {
        backend.on("/chat/completions", request -> {
            JsonObject sent = JsonParser.parseString(request.body()).getAsJsonObject();
            if (sent.has("response_format")) {
                JsonObject format = sent.getAsJsonObject("response_format");
                if ("json_schema".equals(format.get("type").getAsString())) {
                    return FakeBackend.Response.json(400,
                            "{\"error\":{\"message\":\"response_format.json_schema is unsupported\"}}");
                }
            }
            return FakeBackend.Response.json(200, completion(CONFORMING_PROBE));
        });

        StructuredOutputDialect dialect = connector.probeDialect().get(15, TimeUnit.SECONDS);

        assertFalse(dialect == StructuredOutputDialect.OPENAI_JSON_SCHEMA,
                "the rejected dialect must not be selected");
        assertTrue(dialect.guaranteesValidJson());
    }

    @Test
    @DisplayName("falls back to grammar when only that is honoured")
    void probeFallsBackToGrammar() throws Exception {
        backend.on("/chat/completions", request -> {
            JsonObject sent = JsonParser.parseString(request.body()).getAsJsonObject();
            if (sent.has("grammar")) {
                return FakeBackend.Response.json(200, completion(CONFORMING_PROBE));
            }
            return FakeBackend.Response.json(400, "{\"error\":{\"message\":\"unsupported\"}}");
        });

        StructuredOutputDialect dialect = connector.probeDialect().get(15, TimeUnit.SECONDS);

        assertEquals(StructuredOutputDialect.LLAMACPP_GRAMMAR, dialect);
        assertTrue(dialect.enforcesSchema());
    }

    @Test
    @DisplayName("grammar is never sent alongside response_format")
    void grammarSentAlone() throws Exception {
        backend.on("/chat/completions", request -> {
            JsonObject sent = JsonParser.parseString(request.body()).getAsJsonObject();
            if (sent.has("grammar")) {
                assertFalse(sent.has("response_format"),
                        "grammar and response_format must not be sent together");
                return FakeBackend.Response.json(200, completion(CONFORMING_PROBE));
            }
            return FakeBackend.Response.json(400, "{\"error\":{\"message\":\"nope\"}}");
        });

        connector.probeDialect().get(15, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("settles on NONE when nothing works, rather than failing startup")
    void probeSettlesOnNone() throws Exception {
        backend.onStatus("/chat/completions", 400, "{\"error\":{\"message\":\"unsupported\"}}");

        StructuredOutputDialect dialect = connector.probeDialect().get(20, TimeUnit.SECONDS);

        assertEquals(StructuredOutputDialect.NONE, dialect);
        assertFalse(dialect.enforcesSchema());
        assertFalse(dialect.guaranteesValidJson());
    }

    @Test
    @DisplayName("settles on NONE when the backend is unreachable, without throwing")
    void probeSurvivesUnreachableBackend() throws Exception {
        backend.close();
        StructuredOutputDialect dialect = connector.probeDialect().get(20, TimeUnit.SECONDS);
        assertEquals(StructuredOutputDialect.NONE, dialect);
    }

    @Test
    @DisplayName("the json_schema payload is nested exactly as the specification requires")
    void jsonSchemaPayloadShape() throws Exception {
        backend.onJson("/chat/completions", completion(CONFORMING_PROBE));
        connector.probeDialect().get(10, TimeUnit.SECONDS);
        backend.clearHistory();

        JsonSchema schema = JsonSchema.object("agent_turn")
                .stringProperty("reason", "Why.", true)
                .build();
        connector.chat(ChatRequest.builder("test-model").user("hi").schema(schema).build())
                .get(5, TimeUnit.SECONDS);

        JsonObject sent = JsonParser.parseString(
                backend.lastRequestTo("/chat/completions").body()).getAsJsonObject();
        JsonObject format = sent.getAsJsonObject("response_format");

        assertEquals("json_schema", format.get("type").getAsString());
        JsonObject inner = format.getAsJsonObject("json_schema");
        assertEquals("agent_turn", inner.get("name").getAsString());
        assertTrue(inner.get("strict").getAsBoolean());
        assertNotNull(inner.getAsJsonObject("schema"));
        assertTrue(inner.getAsJsonObject("schema").getAsJsonObject("properties").has("reason"));
    }

    @Test
    @DisplayName("assembles a streamed response from SSE frames")
    void assemblesSseStream() throws Exception {
        backend.onLines("/chat/completions", "text/event-stream", List.of(
                "data: {\"model\":\"m\",\"choices\":[{\"delta\":{\"content\":\"All \"}}]}",
                "",
                ": keep-alive",
                "data: {\"model\":\"m\",\"choices\":[{\"delta\":{\"content\":\"good\"}}]}",
                "",
                "data: {\"model\":\"m\",\"choices\":[{\"delta\":{\"content\":\".\"},"
                        + "\"finish_reason\":\"stop\"}]}",
                "data: [DONE]"));

        StreamHandler.Accumulating handler = new StreamHandler.Accumulating();
        ChatResponse response = connector
                .chatStreaming(ChatRequest.builder("m").user("hi").stream(true).build(), handler)
                .get(5, TimeUnit.SECONDS);

        assertEquals("All good.", response.content());
        assertEquals("All good.", handler.text());
        assertEquals(ChatResponse.FinishReason.STOP, response.finishReason());
    }

    @Test
    @DisplayName("lists models from /models")
    void listsModels() throws Exception {
        backend.onJson("/models", "{\"data\":[{\"id\":\"llama-3.1-8b\"},{\"id\":\"qwen2.5\"}]}");

        BackendHealth health = connector.health().get(5, TimeUnit.SECONDS);

        assertTrue(health.reachable());
        assertEquals(List.of("llama-3.1-8b", "qwen2.5"), health.availableModels());
    }

    @Test
    @DisplayName("an empty model list is treated as healthy, not as a missing model")
    void emptyModelListIsHealthy() throws Exception {
        backend.onJson("/models", "{\"data\":[]}");

        BackendHealth health = connector.healthFor("whatever").get(5, TimeUnit.SECONDS);
        assertTrue(health.isUsable());
    }

    @Test
    @DisplayName("a structured error body is surfaced with its message")
    void surfacesErrorBody() {
        backend.onJson("/chat/completions",
                "{\"error\":{\"message\":\"context length exceeded\",\"type\":\"invalid_request\"}}");

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(ChatRequest.builder("m").user("hi").build()).join());

        ModelException.Protocol cause =
                assertInstanceOf(ModelException.Protocol.class, thrown.getCause());
        assertTrue(cause.getMessage().contains("context length exceeded"), cause.getMessage());
    }

    @Test
    @DisplayName("a response with no choices is a protocol error")
    void noChoicesIsProtocolError() {
        backend.onJson("/chat/completions", "{\"model\":\"m\",\"choices\":[]}");

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(ChatRequest.builder("m").user("hi").build()).join());
        assertInstanceOf(ModelException.Protocol.class, thrown.getCause());
    }

    @Test
    @DisplayName("a 401 tells the operator to set an API key")
    void unauthorizedMentionsApiKey() {
        backend.onStatus("/chat/completions", 401, "unauthorized");

        CompletionException thrown = assertThrows(CompletionException.class,
                () -> connector.chat(ChatRequest.builder("m").user("hi").build()).join());

        ModelException cause = assertInstanceOf(ModelException.class, thrown.getCause());
        assertTrue(cause.getMessage().contains("ai.api-key"), cause.getMessage());
    }

    @Test
    @DisplayName("embeddings are parsed from the data array")
    void parsesEmbeddings() throws Exception {
        backend.onJson("/embeddings",
                "{\"data\":[{\"embedding\":[0.5,0.25]},{\"embedding\":[0.75,1.0]}]}");

        List<float[]> vectors = connector.embed(List.of("a", "b"), "embed-model")
                .get(5, TimeUnit.SECONDS);

        assertEquals(2, vectors.size());
        assertEquals(0.5f, vectors.get(0)[0], 1e-6);
        assertEquals(1.0f, vectors.get(1)[1], 1e-6);
    }

    @Test
    @DisplayName("probe conformance accepts a conforming object wrapped in prose")
    void conformanceToleratesSurroundingProse() {
        assertTrue(OpenAiCompatibleConnector.conformsToProbe("Sure: {\"answer\": 7} — done!"));
        assertTrue(OpenAiCompatibleConnector.conformsToProbe("{\"answer\":7}"));
        assertTrue(OpenAiCompatibleConnector.conformsToProbe("  {\n \"answer\" : 7 \n}  "));
    }

    @Test
    @DisplayName("probe conformance rejects a wrong or absent value")
    void conformanceRejectsWrongAnswers() {
        assertFalse(OpenAiCompatibleConnector.conformsToProbe("seven"));
        assertFalse(OpenAiCompatibleConnector.conformsToProbe("{\"answer\": 8}"));
        assertFalse(OpenAiCompatibleConnector.conformsToProbe("{\"other\": 7}"));
        assertFalse(OpenAiCompatibleConnector.conformsToProbe("{broken"));
        assertFalse(OpenAiCompatibleConnector.conformsToProbe(""));
        assertFalse(OpenAiCompatibleConnector.conformsToProbe(null));
    }
}
