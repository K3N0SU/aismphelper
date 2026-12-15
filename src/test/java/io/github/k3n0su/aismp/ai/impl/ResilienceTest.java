package io.github.k3n0su.aismp.ai.impl;

import io.github.k3n0su.aismp.ai.ChatMessage;
import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.ai.ModelException;
import io.github.k3n0su.aismp.util.Clock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResilienceTest {

    @Nested
    @DisplayName("CircuitBreaker")
    class CircuitBreakerTests {

        @Test
        @DisplayName("stays closed while requests succeed")
        void closedWhileHealthy() {
            CircuitBreaker breaker = new CircuitBreaker(3, 30_000L, Clock.fixed());
            for (int i = 0; i < 20; i++) {
                assertTrue(breaker.allowRequest());
                breaker.recordSuccess();
            }
            assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
            assertEquals(0, breaker.totalTrips());
        }

        @Test
        @DisplayName("opens only after the threshold of consecutive failures")
        void opensAtThreshold() {
            CircuitBreaker breaker = new CircuitBreaker(3, 30_000L, Clock.fixed());

            breaker.allowRequest();
            breaker.recordFailure();
            assertEquals(CircuitBreaker.State.CLOSED, breaker.state(), "one failure is not enough");

            breaker.allowRequest();
            breaker.recordFailure();
            assertEquals(CircuitBreaker.State.CLOSED, breaker.state());

            breaker.allowRequest();
            breaker.recordFailure();
            assertEquals(CircuitBreaker.State.OPEN, breaker.state());
            assertTrue(breaker.isOpen());
            assertEquals(1, breaker.totalTrips());
        }

        @Test
        @DisplayName("a success resets the failure count, so intermittent errors do not accumulate")
        void successResetsCount() {
            CircuitBreaker breaker = new CircuitBreaker(3, 30_000L, Clock.fixed());
            breaker.allowRequest();
            breaker.recordFailure();
            breaker.allowRequest();
            breaker.recordFailure();
            breaker.allowRequest();
            breaker.recordSuccess();

            assertEquals(0, breaker.consecutiveFailures());
            breaker.allowRequest();
            breaker.recordFailure();
            assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
        }

        @Test
        @DisplayName("refuses requests immediately while open, without waiting for a timeout")
        void refusesWhileOpen() {
            Clock.Fixed clock = Clock.fixed();
            CircuitBreaker breaker = new CircuitBreaker(1, 30_000L, clock);
            breaker.allowRequest();
            breaker.recordFailure();

            assertFalse(breaker.allowRequest());
            assertFalse(breaker.allowRequest());
            assertEquals(2, breaker.totalRejected());
            assertTrue(breaker.retryInMillis() > 0);
        }

        @Test
        @DisplayName("permits exactly one probe once the open period elapses")
        void halfOpenPermitsOneProbe() {
            Clock.Fixed clock = Clock.fixed();
            CircuitBreaker breaker = new CircuitBreaker(1, 1_000L, clock);
            breaker.allowRequest();
            breaker.recordFailure();

            clock.advance(1_001L);

            assertTrue(breaker.allowRequest(), "the first caller should get the probe");
            assertFalse(breaker.allowRequest(), "a second concurrent caller must be refused");
            assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.state());
        }

        @Test
        @DisplayName("a successful probe closes the circuit")
        void successfulProbeCloses() {
            Clock.Fixed clock = Clock.fixed();
            CircuitBreaker breaker = new CircuitBreaker(1, 1_000L, clock);
            breaker.allowRequest();
            breaker.recordFailure();
            clock.advance(1_001L);

            assertTrue(breaker.allowRequest());
            breaker.recordSuccess();

            assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
            assertTrue(breaker.allowRequest());
        }

        @Test
        @DisplayName("a failed probe reopens immediately, regardless of the failure count")
        void failedProbeReopens() {
            Clock.Fixed clock = Clock.fixed();
            CircuitBreaker breaker = new CircuitBreaker(5, 1_000L, clock);
            for (int i = 0; i < 5; i++) {
                breaker.allowRequest();
                breaker.recordFailure();
            }
            assertEquals(CircuitBreaker.State.OPEN, breaker.state());

            clock.advance(1_001L);
            assertTrue(breaker.allowRequest());
            breaker.recordFailure();

            assertEquals(CircuitBreaker.State.OPEN, breaker.state());
            assertFalse(breaker.allowRequest());
        }

        @Test
        @DisplayName("reset forces the circuit closed")
        void resetCloses() {
            CircuitBreaker breaker = new CircuitBreaker(1, 60_000L, Clock.fixed());
            breaker.allowRequest();
            breaker.recordFailure();
            assertTrue(breaker.isOpen());

            breaker.reset();

            assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
            assertTrue(breaker.allowRequest());
        }

        @Test
        @DisplayName("rejects a nonsensical threshold rather than never opening")
        void rejectsBadThreshold() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> new CircuitBreaker(0, 1000L, Clock.fixed()));
        }
    }

    @Nested
    @DisplayName("ResponseCache")
    class ResponseCacheTests {

        private static ChatRequest deterministic(String prompt) {
            return ChatRequest.builder("m").user(prompt).temperature(0.0).build();
        }

        private static ChatResponse response(String content) {
            return new ChatResponse(content, "m", ChatResponse.FinishReason.STOP,
                    10, 5, Duration.ofMillis(100), null, false);
        }

        @Test
        @DisplayName("returns a stored response and marks it as cached")
        void storesAndReturns() {
            ResponseCache cache = new ResponseCache(8, 60_000L, Clock.fixed());
            ChatRequest request = deterministic("why is tps low");

            assertNull(cache.get(request));
            cache.put(request, response("Because of entity count."));

            ChatResponse hit = cache.get(request);
            assertNotNull(hit);
            assertEquals("Because of entity count.", hit.content());
            assertTrue(hit.fromCache());
            assertEquals(1, cache.hits());
        }

        @Test
        @DisplayName("expires entries after the TTL")
        void expiresAfterTtl() {
            Clock.Fixed clock = Clock.fixed();
            ResponseCache cache = new ResponseCache(8, 1_000L, clock);
            ChatRequest request = deterministic("q");
            cache.put(request, response("a"));

            clock.advance(999L);
            assertNotNull(cache.get(request));

            clock.advance(2L);
            assertNull(cache.get(request), "should have expired");
        }

        @Test
        @DisplayName("never caches a sampled request, which is supposed to vary")
        void doesNotCacheSampledRequests() {
            ResponseCache cache = new ResponseCache(8, 60_000L, Clock.fixed());
            ChatRequest sampled = ChatRequest.builder("m").user("q").temperature(0.7).build();

            cache.put(sampled, response("a"));
            assertNull(cache.get(sampled));
            assertFalse(ResponseCache.isCacheable(sampled));
        }

        @Test
        @DisplayName("never caches a streaming request")
        void doesNotCacheStreaming() {
            ChatRequest streaming = ChatRequest.builder("m")
                    .user("q").temperature(0.0).stream(true).build();
            assertFalse(ResponseCache.isCacheable(streaming));
        }

        @Test
        @DisplayName("never caches a truncated response")
        void doesNotCacheTruncated() {
            ResponseCache cache = new ResponseCache(8, 60_000L, Clock.fixed());
            ChatRequest request = deterministic("q");
            ChatResponse truncated = new ChatResponse("{\"partial", "m",
                    ChatResponse.FinishReason.LENGTH, 10, 5, Duration.ofMillis(10), null, false);

            cache.put(request, truncated);

            assertNull(cache.get(request));
        }

        @Test
        @DisplayName("the schema is part of the key, since it changes the valid response")
        void schemaIsPartOfKey() {
            JsonSchema first = JsonSchema.object("a").stringProperty("x", "X.", true).build();
            JsonSchema second = JsonSchema.object("b").stringProperty("y", "Y.", true).build();

            ChatRequest withFirst = ChatRequest.builder("m")
                    .user("same prompt").temperature(0.0).schema(first).build();
            ChatRequest withSecond = ChatRequest.builder("m")
                    .user("same prompt").temperature(0.0).schema(second).build();

            assertNotEquals(ResponseCache.keyFor(withFirst), ResponseCache.keyFor(withSecond));
        }

        @Test
        @DisplayName("differing messages, models and roles all produce different keys")
        void keysDiscriminate() {
            ChatRequest base = deterministic("hello");
            assertNotEquals(ResponseCache.keyFor(base),
                    ResponseCache.keyFor(deterministic("hello there")));
            assertNotEquals(ResponseCache.keyFor(base),
                    ResponseCache.keyFor(ChatRequest.builder("other-model")
                            .user("hello").temperature(0.0).build()));
            assertNotEquals(ResponseCache.keyFor(base),
                    ResponseCache.keyFor(ChatRequest.builder("m")
                            .message(ChatMessage.system("hello")).temperature(0.0).build()));
        }

        @Test
        @DisplayName("identical requests share a key")
        void identicalRequestsShareKey() {
            assertEquals(ResponseCache.keyFor(deterministic("same")),
                    ResponseCache.keyFor(deterministic("same")));
        }

        @Test
        @DisplayName("evicts the least recently used entry past capacity")
        void evictsLeastRecentlyUsed() {
            ResponseCache cache = new ResponseCache(2, 60_000L, Clock.fixed());
            ChatRequest first = deterministic("one");
            ChatRequest second = deterministic("two");
            ChatRequest third = deterministic("three");

            cache.put(first, response("1"));
            cache.put(second, response("2"));
            assertNotNull(cache.get(first));
            cache.put(third, response("3"));

            assertEquals(2, cache.size());
            assertNotNull(cache.get(first), "recently used entry should survive");
            assertNull(cache.get(second), "least recently used should have been evicted");
        }

        @Test
        @DisplayName("a size of zero disables caching entirely")
        void zeroSizeDisables() {
            ResponseCache cache = new ResponseCache(0, 60_000L, Clock.fixed());
            ChatRequest request = deterministic("q");
            cache.put(request, response("a"));
            assertNull(cache.get(request));
            assertEquals(0, cache.size());
        }

        @Test
        @DisplayName("clear empties the cache")
        void clearEmpties() {
            ResponseCache cache = new ResponseCache(4, 60_000L, Clock.fixed());
            cache.put(deterministic("q"), response("a"));
            cache.clear();
            assertEquals(0, cache.size());
        }
    }

    @Nested
    @DisplayName("TokenEstimator")
    class TokenEstimatorTests {

        @Test
        @DisplayName("estimates zero for empty input")
        void emptyIsZero() {
            assertEquals(0, TokenEstimator.estimate(null));
            assertEquals(0, TokenEstimator.estimate(""));
        }

        @Test
        @DisplayName("over-estimates rather than under-estimates prose")
        void biasedUpward() {
            String prose = "The server is running at twenty ticks per second with no lag.";
            int estimate = TokenEstimator.estimate(prose);
            int naiveDivideByFour = prose.length() / 4;
            assertTrue(estimate > naiveDivideByFour,
                    "estimate " + estimate + " should exceed the naive " + naiveDivideByFour);
        }

        @Test
        @DisplayName("counts structured text more densely than prose")
        void jsonCountsMoreDensely() {
            String json = "{\"tool\":\"world_time\",\"params\":{\"value\":\"day\"},\"reason\":\"asked\"}";
            String prose = "x".repeat(json.length());
            assertTrue(TokenEstimator.estimate(json) > TokenEstimator.estimate(prose),
                    "structured text should estimate higher for the same length");
        }

        @Test
        @DisplayName("grows monotonically with length")
        void monotonic() {
            int shorter = TokenEstimator.estimate("hello");
            int longer = TokenEstimator.estimate("hello world, this is a longer sentence");
            assertTrue(longer > shorter);
        }

        @Test
        @DisplayName("includes per-message framing and the schema in a prompt estimate")
        void promptEstimateIncludesOverheads() {
            ChatRequest bare = ChatRequest.builder("m").user("hi").build();
            ChatRequest withSchema = ChatRequest.builder("m").user("hi")
                    .schema(JsonSchema.object("s")
                            .stringProperty("field", "A reasonably long description here.", true)
                            .build())
                    .build();

            assertTrue(TokenEstimator.estimatePrompt(bare) > 0,
                    "even a tiny message costs template framing");
            assertTrue(TokenEstimator.estimatePrompt(withSchema)
                            > TokenEstimator.estimatePrompt(bare),
                    "a schema sent as a constraint is not free");
        }

        @Test
        @DisplayName("more messages cost more than the same text in one message")
        void perMessageOverheadCounts() {
            ChatRequest single = ChatRequest.builder("m").user("aaaa bbbb cccc").build();
            ChatRequest split = ChatRequest.builder("m")
                    .user("aaaa").user("bbbb").user("cccc").build();
            assertTrue(TokenEstimator.estimatePrompt(split) > TokenEstimator.estimatePrompt(single));
        }

        @Test
        @DisplayName("truncation marks what it removed")
        void truncationIsMarked() {
            String long_ = "line one\nline two\nline three\n".repeat(200);
            String truncated = TokenEstimator.truncateToTokens(long_, 50);

            assertTrue(truncated.length() < long_.length());
            assertTrue(truncated.contains("truncated"), truncated);
        }

        @Test
        @DisplayName("truncation leaves short text untouched")
        void shortTextUntouched() {
            String text = "short enough";
            assertEquals(text, TokenEstimator.truncateToTokens(text, 1000));
        }

        @Test
        @DisplayName("truncation handles degenerate budgets")
        void degenerateBudgets() {
            assertEquals("", TokenEstimator.truncateToTokens("anything", 0));
            assertEquals("", TokenEstimator.truncateToTokens("anything", -5));
            assertEquals("", TokenEstimator.truncateToTokens(null, 100));
        }

        @Test
        @DisplayName("charsForTokens round-trips consistently with estimate")
        void charsForTokensIsConsistent() {
            int budget = 100;
            int chars = TokenEstimator.charsForTokens(budget);
            assertTrue(TokenEstimator.estimate("a".repeat(chars)) <= budget + 1,
                    "text sized for " + budget + " tokens should fit in that budget");
        }
    }

    @Nested
    @DisplayName("ResilientConnector failure classification")
    class FailureClassificationTests {

        @Test
        @DisplayName("transport failures count against backend health")
        void transportFailuresCount() {
            assertTrue(ResilientConnector.countsAgainstHealth(
                    new ModelException.Unavailable("http://x", "refused", null)));
            assertTrue(ResilientConnector.countsAgainstHealth(
                    new ModelException.Timeout(5000, null)));
        }

        @Test
        @DisplayName("a rejected dialect does not count against backend health")
        void schemaRejectionDoesNotCount() {
            assertFalse(ResilientConnector.countsAgainstHealth(new ModelException.SchemaRejected(
                    io.github.k3n0su.aismp.ai.StructuredOutputDialect.OPENAI_JSON_SCHEMA, "no")));
            assertFalse(ResilientConnector.countsAgainstHealth(
                    new ModelException.Protocol("odd body")));
        }

        @Test
        @DisplayName("being busy does not count against backend health")
        void rateLimitDoesNotCount() {
            assertFalse(ResilientConnector.countsAgainstHealth(
                    new ModelException.RateLimited("all slots busy")));
            assertFalse(ResilientConnector.countsAgainstHealth(
                    new ModelException.CircuitOpen(1000)));
        }

        @Test
        @DisplayName("classification unwraps CompletionException")
        void unwrapsWrappers() {
            assertFalse(ResilientConnector.countsAgainstHealth(
                    new java.util.concurrent.CompletionException(
                            new ModelException.RateLimited("busy"))));
            assertTrue(ResilientConnector.countsAgainstHealth(
                    new java.util.concurrent.CompletionException(
                            new ModelException.Timeout(1000, null))));
        }
    }

    @Nested
    @DisplayName("JsonSchema")
    class JsonSchemaTests {

        @Test
        @DisplayName("closes the object so models cannot pad it with invented fields")
        void objectIsClosed() {
            String json = JsonSchema.object("t").stringProperty("a", "A.", true).build().json();
            assertTrue(json.contains("\"additionalProperties\":false"), json);
        }

        @Test
        @DisplayName("records required properties")
        void requiredIsRecorded() {
            String json = JsonSchema.object("t")
                    .stringProperty("needed", "Required.", true)
                    .stringProperty("optional", "Not required.", false)
                    .build().json();
            assertTrue(json.contains("\"required\":[\"needed\"]"), json);
        }

        @Test
        @DisplayName("renders an enum, which is what makes an unauthorised tool unrepresentable")
        void enumIsRendered() {
            String json = JsonSchema.object("turn")
                    .enumProperty("tool", "Which tool.", List.of("a_tool", "b_tool"), true)
                    .build().json();
            assertTrue(json.contains("\"enum\":[\"a_tool\",\"b_tool\"]"), json);
        }

        @Test
        @DisplayName("refuses an empty enum, which no output could satisfy")
        void emptyEnumRejected() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> JsonSchema.object("t").enumProperty("x", "X.", List.of(), true));
        }

        @Test
        @DisplayName("refuses a schema with no properties")
        void emptySchemaRejected() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> JsonSchema.object("empty").build());
        }

        @Test
        @DisplayName("escapes quotes, newlines and control characters in descriptions")
        void escapesDescriptions() {
            String json = JsonSchema.object("t")
                    .stringProperty("a", "He said \"hi\"\nand left\ttabbed", true)
                    .build().json();

            assertFalse(json.contains("\n"), "a raw newline would break the JSON");
            assertTrue(json.contains("\\n"));
            assertTrue(json.contains("\\\""));
            assertTrue(json.contains("\\t"));
            assertNotNull(com.google.gson.JsonParser.parseString(json).getAsJsonObject());
        }

        @Test
        @DisplayName("renders bounded numeric properties")
        void boundedNumbers() {
            String json = JsonSchema.object("t")
                    .integerProperty("count", "How many.", 1, 64, true)
                    .numberProperty("ratio", "A fraction.", 0.0, 1.0, false)
                    .build().json();
            assertTrue(json.contains("\"minimum\":1"), json);
            assertTrue(json.contains("\"maximum\":64"), json);
        }

        @Test
        @DisplayName("every generated schema is valid JSON")
        void generatedSchemaIsValidJson() {
            String json = JsonSchema.object("kitchen_sink")
                    .describe("Everything at once.")
                    .stringProperty("s", "A string.", true)
                    .enumProperty("e", "An enum.", List.of("x", "y"), true)
                    .integerProperty("i", "An integer.", 0, 10, false)
                    .numberProperty("n", "A number.", null, null, false)
                    .booleanProperty("b", "A boolean.", false)
                    .stringArrayProperty("arr", "Strings.", false)
                    .freeObjectProperty("params", "Tool parameters.", true)
                    .build().json();

            var parsed = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            assertEquals("object", parsed.get("type").getAsString());
            assertEquals(7, parsed.getAsJsonObject("properties").size());
        }
    }

    @Nested
    @DisplayName("GbnfGrammar")
    class GbnfGrammarTests {

        @Test
        @DisplayName("produces a root rule and the shared primitives")
        void producesRootAndPrimitives() {
            String grammar = GbnfGrammar.fromJsonSchema(JsonSchema.object("t")
                    .stringProperty("a", "A.", true).build());

            assertTrue(grammar.startsWith("root ::= object"), grammar);
            assertTrue(grammar.contains("string ::="));
            assertTrue(grammar.contains("integer ::="));
        }

        @Test
        @DisplayName("turns an enum into a literal alternation")
        void enumBecomesAlternation() {
            String grammar = GbnfGrammar.fromJsonSchema(JsonSchema.object("turn")
                    .enumProperty("tool", "Which.", List.of("world_time", "player_kick"), true)
                    .build());

            assertTrue(grammar.contains("\\\"world_time\\\""), grammar);
            assertTrue(grammar.contains("\\\"player_kick\\\""), grammar);
            assertTrue(grammar.contains(" | "), "alternation expected");
        }

        @Test
        @DisplayName("marks optional properties optional")
        void optionalPropertiesAreOptional() {
            String grammar = GbnfGrammar.fromJsonSchema(JsonSchema.object("t")
                    .stringProperty("required", "R.", true)
                    .stringProperty("maybe", "M.", false)
                    .build());
            assertTrue(grammar.contains("?"), "an optional property should yield an optional group");
        }

        @Test
        @DisplayName("maps each supported type to its rule")
        void mapsTypes() {
            String grammar = GbnfGrammar.fromJsonSchema(JsonSchema.object("t")
                    .integerProperty("i", "I.", null, null, true)
                    .booleanProperty("b", "B.", true)
                    .stringArrayProperty("arr", "A.", true)
                    .freeObjectProperty("params", "P.", true)
                    .build());

            assertTrue(grammar.contains("integer"), grammar);
            assertTrue(grammar.contains("boolean"), grammar);
            assertTrue(grammar.contains("stringarray"), grammar);
            assertTrue(grammar.contains("anyobject"), grammar);
        }

        @Test
        @DisplayName("emits no duplicate rule names, which GBNF rejects")
        void noDuplicateRules() {
            String grammar = GbnfGrammar.fromJsonSchema(JsonSchema.object("t")
                    .stringProperty("a", "A.", true)
                    .stringProperty("b", "B.", true)
                    .stringArrayProperty("c", "C.", true)
                    .stringArrayProperty("d", "D.", true)
                    .build());

            java.util.Set<String> names = new java.util.HashSet<>();
            for (String line : grammar.split("\n")) {
                if (line.isBlank()) {
                    continue;
                }
                String name = line.substring(0, line.indexOf("::=")).strip();
                assertTrue(names.add(name), "duplicate rule '" + name + "' in:\n" + grammar);
            }
        }

        @Test
        @DisplayName("rejects a construct outside the supported subset")
        void rejectsUnsupportedConstructs() {
            JsonSchema arrayOfNumbers = JsonSchema.raw("bad",
                    "{\"type\":\"object\",\"properties\":{\"xs\":{\"type\":\"array\","
                            + "\"items\":{\"type\":\"number\"}}},\"required\":[\"xs\"],"
                            + "\"additionalProperties\":false}");

            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> GbnfGrammar.fromJsonSchema(arrayOfNumbers));
        }
    }
}
