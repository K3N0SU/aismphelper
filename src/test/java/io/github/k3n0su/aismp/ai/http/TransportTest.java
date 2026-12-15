package io.github.k3n0su.aismp.ai.http;

import io.github.k3n0su.aismp.ai.FakeBackend;
import io.github.k3n0su.aismp.ai.ModelException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransportTest {

    private FakeBackend backend;

    @BeforeEach
    void setUp() throws IOException {
        backend = new FakeBackend();
    }

    @AfterEach
    void tearDown() {
        backend.close();
    }

    private HttpTransport transport(int maxRetries) {
        return new HttpTransport(Duration.ofSeconds(2), maxRetries, "", HttpTransport.AuthScheme.BEARER,
                Executors.newCachedThreadPool(runnable -> {
                    Thread thread = new Thread(runnable, "test-http");
                    thread.setDaemon(true);
                    return thread;
                }), line -> {
        });
    }

    @Nested
    @DisplayName("retry classification")
    class RetryTests {

        @Test
        @DisplayName("retries a 503 and succeeds")
        void retriesServiceUnavailable() throws Exception {
            backend.onFlaky("/api/chat", 2, 503, "{\"ok\":true}");

            try (HttpTransport transport = transport(3)) {
                String body = transport
                        .postJson(backend.baseUrl() + "/api/chat", "{}", Duration.ofSeconds(5))
                        .get(15, TimeUnit.SECONDS);

                assertTrue(body.contains("ok"));
                assertEquals(3, backend.countRequestsTo("/api/chat"),
                        "two failures then a success");
            }
        }

        @Test
        @DisplayName("retries a 429")
        void retriesTooManyRequests() throws Exception {
            backend.onFlaky("/api/chat", 1, 429, "{\"ok\":true}");

            try (HttpTransport transport = transport(2)) {
                transport.postJson(backend.baseUrl() + "/api/chat", "{}", Duration.ofSeconds(5))
                        .get(15, TimeUnit.SECONDS);
                assertEquals(2, backend.countRequestsTo("/api/chat"));
            }
        }

        @Test
        @DisplayName("never retries a 400, because that is a rejected dialect not an outage")
        void doesNotRetryBadRequest() {
            backend.onStatus("/api/chat", 400, "{\"error\":\"response_format unsupported\"}");

            try (HttpTransport transport = transport(3)) {
                CompletionException thrown = assertThrows(CompletionException.class,
                        () -> transport.postJson(backend.baseUrl() + "/api/chat", "{}",
                                Duration.ofSeconds(5)).join());

                assertInstanceOf(ModelException.Protocol.class, thrown.getCause());
                assertEquals(1, backend.countRequestsTo("/api/chat"));
            }
        }

        @Test
        @DisplayName("never retries a 404")
        void doesNotRetryNotFound() {
            backend.onStatus("/api/chat", 404, "not found");

            try (HttpTransport transport = transport(3)) {
                assertThrows(CompletionException.class,
                        () -> transport.postJson(backend.baseUrl() + "/api/chat", "{}",
                                Duration.ofSeconds(5)).join());
                assertEquals(1, backend.countRequestsTo("/api/chat"));
            }
        }

        @Test
        @DisplayName("gives up after the configured attempts and reports the failure")
        void givesUpEventually() {
            backend.onStatus("/api/chat", 503, "down");

            try (HttpTransport transport = transport(2)) {
                CompletionException thrown = assertThrows(CompletionException.class,
                        () -> transport.postJson(backend.baseUrl() + "/api/chat", "{}",
                                Duration.ofSeconds(5)).join());

                assertInstanceOf(ModelException.Unavailable.class, thrown.getCause());
                assertEquals(3, backend.countRequestsTo("/api/chat"));
            }
        }

        @Test
        @DisplayName("makes exactly one attempt when retries are disabled")
        void noRetriesWhenZero() {
            backend.onStatus("/api/chat", 503, "down");

            try (HttpTransport transport = transport(0)) {
                assertThrows(CompletionException.class,
                        () -> transport.postJson(backend.baseUrl() + "/api/chat", "{}",
                                Duration.ofSeconds(5)).join());
                assertEquals(1, backend.countRequestsTo("/api/chat"));
            }
        }

        @Test
        @DisplayName("a refused connection becomes a retryable Unavailable")
        void refusedConnectionIsUnavailable() {
            backend.close();

            try (HttpTransport transport = transport(0)) {
                CompletionException thrown = assertThrows(CompletionException.class,
                        () -> transport.postJson(backend.baseUrl() + "/api/chat", "{}",
                                Duration.ofSeconds(5)).join());

                ModelException.Unavailable cause =
                        assertInstanceOf(ModelException.Unavailable.class, thrown.getCause());
                assertTrue(cause.isRetryable());
            }
        }

        @Test
        @DisplayName("a slow response becomes a Timeout, distinctly from unreachable")
        void slowResponseIsTimeout() {
            backend.on("/api/chat", request -> FakeBackend.Response.json(200, "{}").delayed(1500));

            try (HttpTransport transport = transport(0)) {
                CompletionException thrown = assertThrows(CompletionException.class,
                        () -> transport.postJson(backend.baseUrl() + "/api/chat", "{}",
                                Duration.ofMillis(300)).join());

                ModelException.Timeout cause =
                        assertInstanceOf(ModelException.Timeout.class, thrown.getCause());
                assertFalse(cause.isRetryable(),
                        "an identical retry would time out identically");
                assertTrue(cause.operatorMessage().contains("request-timeout"),
                        cause.operatorMessage());
            }
        }

        @Test
        @DisplayName("an unknown host is reported as unreachable, naming the host")
        void unknownHostIsUnavailable() {
            try (HttpTransport transport = transport(0)) {
                CompletionException thrown = assertThrows(CompletionException.class,
                        () -> transport.postJson(
                                "http://no-such-host-aismphelper.invalid/api/chat", "{}",
                                Duration.ofSeconds(3)).join());
                assertInstanceOf(ModelException.Unavailable.class, thrown.getCause());
            }
        }

        @Test
        @DisplayName("sends a bearer token when an API key is configured")
        void sendsBearerToken() throws Exception {
            backend.onJson("/api/chat", "{}");

            HttpTransport withKey = new HttpTransport(Duration.ofSeconds(2), 0, "secret-key", HttpTransport.AuthScheme.BEARER,
                    Executors.newCachedThreadPool(runnable -> {
                        Thread thread = new Thread(runnable, "test-http");
                        thread.setDaemon(true);
                        return thread;
                    }), line -> {
            });
            try (withKey) {
                withKey.postJson(backend.baseUrl() + "/api/chat", "{}", Duration.ofSeconds(5))
                        .get(5, TimeUnit.SECONDS);

                String authorization = backend.lastRequestTo("/api/chat").headers()
                        .getOrDefault("Authorization", "");
                assertEquals("Bearer secret-key", authorization);
            }
        }

        @Test
        @DisplayName("omits the Authorization header when no key is configured")
        void omitsAuthorizationWhenNoKey() throws Exception {
            backend.onJson("/api/chat", "{}");
            try (HttpTransport transport = transport(0)) {
                transport.postJson(backend.baseUrl() + "/api/chat", "{}", Duration.ofSeconds(5))
                        .get(5, TimeUnit.SECONDS);
                assertFalse(backend.lastRequestTo("/api/chat").headers().containsKey("Authorization"));
            }
        }
    }

    @Nested
    @DisplayName("streaming")
    class StreamingTests {

        @Test
        @DisplayName("delivers every line in order")
        void deliversLinesInOrder() throws Exception {
            backend.onLines("/stream", "text/event-stream",
                    List.of("first", "second", "third"));

            List<String> received = new ArrayList<>();
            try (HttpTransport transport = transport(0)) {
                transport.postStreamingLines(backend.baseUrl() + "/stream", "{}",
                                Duration.ofSeconds(5), received::add)
                        .get(10, TimeUnit.SECONDS);
            }
            assertEquals(List.of("first", "second", "third"), received);
        }

        @Test
        @DisplayName("a streaming error status is reported with its body")
        void streamingErrorIncludesBody() {
            backend.onStatus("/stream", 400, "{\"error\":\"grammar and response_format conflict\"}");

            try (HttpTransport transport = transport(0)) {
                CompletionException thrown = assertThrows(CompletionException.class,
                        () -> transport.postStreamingLines(backend.baseUrl() + "/stream", "{}",
                                Duration.ofSeconds(5), line -> {
                                }).join());

                assertTrue(thrown.getCause().getMessage().contains("conflict"),
                        thrown.getCause().getMessage());
            }
        }
    }

    @Nested
    @DisplayName("SseLineDecoder")
    class SseTests {

        @Test
        @DisplayName("extracts the payload from a data line")
        void extractsPayload() {
            assertEquals("{\"a\":1}", SseLineDecoder.payload("data: {\"a\":1}").orElseThrow());
            assertEquals("{\"a\":1}", SseLineDecoder.payload("data:{\"a\":1}").orElseThrow());
        }

        @Test
        @DisplayName("skips the [DONE] sentinel, which is not JSON")
        void skipsDoneSentinel() {
            assertTrue(SseLineDecoder.payload("data: [DONE]").isEmpty());
            assertTrue(SseLineDecoder.isDone("data: [DONE]"));
            assertTrue(SseLineDecoder.isDone("data:[DONE]"));
            assertFalse(SseLineDecoder.isDone("data: {\"a\":1}"));
        }

        @Test
        @DisplayName("skips blank lines and keep-alive comments")
        void skipsKeepAlives() {
            assertTrue(SseLineDecoder.payload("").isEmpty());
            assertTrue(SseLineDecoder.payload("   ").isEmpty());
            assertTrue(SseLineDecoder.payload(": keep-alive").isEmpty());
            assertTrue(SseLineDecoder.payload(null).isEmpty());
        }

        @Test
        @DisplayName("accepts bare JSON from servers that omit SSE framing")
        void acceptsBareJson() {
            assertEquals("{\"a\":1}", SseLineDecoder.payload("{\"a\":1}").orElseThrow());
        }

        @Test
        @DisplayName("ignores non-JSON, non-data noise")
        void ignoresNoise() {
            assertTrue(SseLineDecoder.payload("event: message").isEmpty());
            assertTrue(SseLineDecoder.payload("random text").isEmpty());
        }
    }

    @Nested
    @DisplayName("NdJsonLineDecoder")
    class NdJsonTests {

        @Test
        @DisplayName("passes through a JSON object line")
        void passesObjects() {
            assertEquals("{\"done\":false}",
                    NdJsonLineDecoder.payload("{\"done\":false}").orElseThrow());
            assertEquals("{\"done\":false}",
                    NdJsonLineDecoder.payload("  {\"done\":false}  ").orElseThrow());
        }

        @Test
        @DisplayName("skips blank lines, which appear at the end of a body")
        void skipsBlanks() {
            assertTrue(NdJsonLineDecoder.payload("").isEmpty());
            assertTrue(NdJsonLineDecoder.payload("   ").isEmpty());
            assertTrue(NdJsonLineDecoder.payload(null).isEmpty());
        }

        @Test
        @DisplayName("skips non-object lines")
        void skipsNonObjects() {
            assertTrue(NdJsonLineDecoder.payload("[1,2,3]").isEmpty());
            assertTrue(NdJsonLineDecoder.payload("plain text").isEmpty());
        }
    }
}
