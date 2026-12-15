package io.github.k3n0su.aismp.reasoning;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonRecoveryTest {

    private static Optional<JsonObject> recover(String raw) {
        Optional<JsonObject> extracted = JsonExtractor.extract(raw);
        return extracted.isPresent() ? extracted : JsonRepair.repair(raw);
    }

    private static void assertToolCall(String raw, String expectedTool) {
        Optional<JsonObject> recovered = recover(raw);
        assertTrue(recovered.isPresent(), "nothing recovered from:\n" + raw);
        Optional<AgentTurn> turn = AgentTurn.parse(recovered.get());
        assertTrue(turn.isPresent(), "not parseable as a turn:\n" + recovered.get());
        assertTrue(turn.get().isToolCall(), "expected a tool call:\n" + recovered.get());
        assertEquals(expectedTool, turn.get().tool());
    }

    private static void assertAnswer(String raw, String expectedAnswer) {
        Optional<JsonObject> recovered = recover(raw);
        assertTrue(recovered.isPresent(), "nothing recovered from:\n" + raw);
        Optional<AgentTurn> turn = AgentTurn.parse(recovered.get());
        assertTrue(turn.isPresent(), "not parseable as a turn:\n" + recovered.get());
        assertFalse(turn.get().isToolCall(), "expected an answer:\n" + recovered.get());
        assertEquals(expectedAnswer, turn.get().answer());
    }

    private static final char LEFT_DOUBLE = '\u201C';
    private static final char RIGHT_DOUBLE = '\u201D';

    private static String withSmartQuotes(String json) {
        StringBuilder out = new StringBuilder(json.length());
        boolean opening = true;
        for (char c : json.toCharArray()) {
            if (c == '"') {
                out.append(opening ? LEFT_DOUBLE : RIGHT_DOUBLE);
                opening = !opening;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    @Nested
    @DisplayName("extraction")
    class ExtractionTests {

        @Test
        @DisplayName("reads a clean object, the case when a schema was enforced")
        void readsCleanObject() {
            assertToolCall("{\"action\":\"call_tool\",\"tool\":\"world_time\","
                    + "\"parameters\":{\"value\":\"day\"},\"reasoning\":\"asked\"}", "world_time");
        }

        @Test
        @DisplayName("reads an object inside a fenced code block")
        void readsFencedObject() {
            assertToolCall("""
                    Here is what I'll do:
                    ```json
                    {"action":"call_tool","tool":"world_time","parameters":{"value":"day"},
                     "reasoning":"They want daytime."}
                    ```
                    """, "world_time");
        }

        @Test
        @DisplayName("reads an object in an untagged fence")
        void readsUntaggedFence() {
            assertAnswer("```\n{\"action\":\"answer\",\"answer\":\"Done.\","
                    + "\"reasoning\":\"finished\"}\n```", "Done.");
        }

        @Test
        @DisplayName("reads an object preceded by narration")
        void readsAfterNarration() {
            assertToolCall("I need to check the time first. Let me call the tool.\n"
                    + "{\"action\":\"call_tool\",\"tool\":\"world_info\",\"parameters\":{},"
                    + "\"reasoning\":\"check\"}", "world_info");
        }

        @Test
        @DisplayName("ignores example JSON inside a reasoning block")
        void ignoresReasoningBlockExamples() {
            assertToolCall("""
                    <think>
                    The user wants the time changed. I could call
                    {"action":"call_tool","tool":"world_weather","parameters":{"value":"clear"}}
                    but that is the wrong tool. The right one is world_time.
                    </think>
                    {"action":"call_tool","tool":"world_time","parameters":{"value":"day"},
                     "reasoning":"They asked for daytime."}
                    """, "world_time");
        }

        @Test
        @DisplayName("handles an unterminated reasoning block")
        void handlesUnclosedReasoningBlock() {
            assertToolCall("""
                    {"action":"call_tool","tool":"server_performance","parameters":{},
                     "reasoning":"check load"}
                    <think>Now I should also consider whether
                    """, "server_performance");
        }

        @Test
        @DisplayName("prefers the last object when several are present")
        void prefersLastObject() {
            assertToolCall("First I considered {\"tool\":\"player_kick\"} but instead: "
                    + "{\"action\":\"call_tool\",\"tool\":\"player_info\",\"parameters\":"
                    + "{\"player\":\"Steve\"},\"reasoning\":\"look first\"}", "player_info");
        }

        @Test
        @DisplayName("is not confused by braces inside string values")
        void handlesBracesInStrings() {
            assertAnswer("{\"action\":\"answer\",\"answer\":\"The rule is {mobGriefing} = false\","
                    + "\"reasoning\":\"explained\"}", "The rule is {mobGriefing} = false");
        }

        @Test
        @DisplayName("returns the top-level object, not a nested one")
        void prefersTopLevelObject() {
            Optional<JsonObject> recovered = recover(
                    "Let me check.\n{\"action\":\"call_tool\",\"tool\":\"world_info\","
                            + "\"parameters\":{},\"reasoning\":\"look\"}");
            assertTrue(recovered.isPresent());
            assertTrue(recovered.get().has("action"),
                    "recovered a nested object instead of the top-level one: " + recovered.get());
        }

        @Test
        @DisplayName("recovers nothing from output containing no object")
        void recoversNothingFromProse() {
            assertTrue(recover("I'm not sure how to help with that.").isEmpty());
            assertTrue(recover("").isEmpty());
            assertTrue(recover(null).isEmpty());
        }

        @Test
        @DisplayName("detects truncation, which needs a smaller prompt rather than a retry")
        void detectsTruncation() {
            assertTrue(JsonExtractor.looksTruncated(
                    "{\"action\":\"call_tool\",\"tool\":\"world_time\",\"parameters\":{\"val"));
            assertFalse(JsonExtractor.looksTruncated("{\"action\":\"answer\",\"answer\":\"ok\"}"));
            assertFalse(JsonExtractor.looksTruncated("no braces at all"));
        }
    }

    @Nested
    @DisplayName("repair")
    class RepairTests {

        @Test
        @DisplayName("removes a trailing comma, the most common malformation")
        void removesTrailingComma() {
            assertToolCall("{\"action\":\"call_tool\",\"tool\":\"world_time\","
                    + "\"parameters\":{\"value\":\"day\",},\"reasoning\":\"asked\",}", "world_time");
        }

        @Test
        @DisplayName("leaves a comma inside a string value alone")
        void preservesCommasInStrings() {
            Optional<JsonObject> recovered = recover(
                    "{\"action\":\"answer\",\"answer\":\"Set time, weather, and difficulty.\","
                            + "\"reasoning\":\"done\",}");
            assertTrue(recovered.isPresent());
            assertEquals("Set time, weather, and difficulty.",
                    recovered.get().get("answer").getAsString());
        }

        @Test
        @DisplayName("normalises typographic quotes")
        void normalisesSmartQuotes() {
            assertToolCall(withSmartQuotes(
                    "{\"action\":\"call_tool\",\"tool\":\"world_time\","
                            + "\"parameters\":{\"value\":\"day\"},\"reasoning\":\"asked\"}"),
                    "world_time");
        }

        @Test
        @DisplayName("normaliseLiterals rewrites each foreign literal exactly")
        void normaliseLiteralsIsExact() {
            assertEquals("{\"a\":true,\"b\":false,\"c\":null}",
                    JsonRepair.normaliseLiterals("{\"a\":True,\"b\":False,\"c\":None}"));
            assertEquals("{\"a\":null,\"b\":null}",
                    JsonRepair.normaliseLiterals("{\"a\":undefined,\"b\":NaN}"));
        }

        @Test
        @DisplayName("normaliseLiterals handles the exact real-world object")
        void normaliseLiteralsOnRealObject() {
            String input = "{\"action\":\"call_tool\",\"tool\":\"world_weather\","
                    + "\"parameters\":{\"storm\":True,\"thunder\":False,\"duration\":None},"
                    + "\"reasoning\":\"rain\"}";
            String repaired = JsonRepair.normaliseLiterals(input);
            assertTrue(repaired.contains("\"duration\":null"),
                    "None before a closing brace should become null: " + repaired);
            assertTrue(JsonExtractor.tryParse(repaired).isPresent(),
                    "the repaired object should parse: " + repaired);
        }

        @Test
        @DisplayName("normaliseQuotes actually converts typographic quotes")
        void normaliseQuotesConverts() {
            String smart = withSmartQuotes("{\"a\":\"b\"}");
            assertEquals("{\"a\":\"b\"}", JsonRepair.normaliseQuotes(smart),
                    "quote normalisation did nothing; check for literal curly quotes in JsonRepair");
        }

        @Test
        @DisplayName("normaliseLiterals leaves those words alone inside strings")
        void normaliseLiteralsRespectsStrings() {
            String withinString = "{\"answer\":\"The value was None before\"}";
            assertEquals(withinString, JsonRepair.normaliseLiterals(withinString));
        }

        @Test
        @DisplayName("rewrites Python and JavaScript literals")
        void rewritesForeignLiterals() {
            Optional<JsonObject> recovered = recover(
                    "{\"action\":\"call_tool\",\"tool\":\"world_weather\","
                            + "\"parameters\":{\"storm\":True,\"thunder\":False,\"duration\":None},"
                            + "\"reasoning\":\"rain\"}");
            assertTrue(recovered.isPresent(), "nothing recovered");
            JsonObject parameters = recovered.get().getAsJsonObject("parameters");
            assertTrue(parameters.get("storm").getAsBoolean());
            assertFalse(parameters.get("thunder").getAsBoolean());
            assertTrue(parameters.get("duration").isJsonNull(),
                    "duration should be JSON null, was: " + parameters.get("duration"));
        }

        @Test
        @DisplayName("strips comments a model added to explain its own fields")
        void stripsComments() {
            assertToolCall("""
                    {
                      "action": "call_tool", // running a tool
                      "tool": "world_time",
                      /* the value the user wanted */
                      "parameters": {"value": "day"},
                      "reasoning": "asked"
                    }
                    """, "world_time");
        }

        @Test
        @DisplayName("quotes bare keys from a JavaScript-style object literal")
        void quotesBareKeys() {
            assertToolCall("{action: \"call_tool\", tool: \"world_time\", "
                    + "parameters: {value: \"day\"}, reasoning: \"asked\"}", "world_time");
        }

        @Test
        @DisplayName("closes a shallow unterminated object")
        void closesShallowTruncation() {
            Optional<JsonObject> recovered = recover(
                    "{\"action\":\"answer\",\"answer\":\"All done.\",\"reasoning\":\"finished\"");
            assertTrue(recovered.isPresent(), "a single missing brace should be recoverable");
            assertEquals("All done.", recovered.get().get("answer").getAsString());
        }

        @Test
        @DisplayName("refuses to invent the remainder of a deeply truncated object")
        void refusesDeepTruncation() {
            assertTrue(JsonRepair.closeUnterminated(
                    "{\"a\":{\"b\":{\"c\":{\"d\":1").isEmpty());
        }

        @Test
        @DisplayName("truncates back to the last complete pair when cut off mid-string")
        void truncatesToLastCompletePair() {
            Optional<String> closed = JsonRepair.closeUnterminated(
                    "{\"action\":\"call_tool\",\"tool\":\"world_time\",\"reasoning\":\"I was explaining");
            assertTrue(closed.isPresent());
            assertFalse(closed.get().contains("I was explaining"),
                    "an incomplete value must be dropped, not guessed at");
            assertTrue(JsonExtractor.tryParse(closed.get()).isPresent());
        }

        @Test
        @DisplayName("recovers a response combining several malformations")
        void recoversLayeredMalformation() {
            String malformed = "<think>I should check the player first.</think>\n"
                    + "Sure, here you go:\n"
                    + "```json\n"
                    + "{\n"
                    + "  action: " + LEFT_DOUBLE + "call_tool" + RIGHT_DOUBLE + ",   // the action\n"
                    + "  tool: " + LEFT_DOUBLE + "player_info" + RIGHT_DOUBLE + ",\n"
                    + "  parameters: {player: " + LEFT_DOUBLE + "Steve" + RIGHT_DOUBLE + ",},\n"
                    + "  reasoning: " + LEFT_DOUBLE + "Checking them." + RIGHT_DOUBLE + ",\n"
                    + "}\n"
                    + "```\n";
            assertToolCall(malformed, "player_info");
        }
    }

    @Nested
    @DisplayName("AgentTurn parsing")
    class AgentTurnTests {

        @Test
        @DisplayName("infers a tool call when the action field is missing")
        void infersToolCall() {
            assertToolCall("{\"tool\":\"world_time\",\"parameters\":{\"value\":\"day\"},"
                    + "\"reasoning\":\"asked\"}", "world_time");
        }

        @Test
        @DisplayName("infers an answer when only answer text is present")
        void infersAnswer() {
            Optional<JsonObject> recovered = recover(
                    "{\"answer\":\"The server is healthy.\",\"reasoning\":\"checked\"}");
            assertTrue(recovered.isPresent());
            Optional<AgentTurn> turn = AgentTurn.parse(recovered.get());
            assertTrue(turn.isPresent());
            assertFalse(turn.get().isToolCall());
            assertEquals("The server is healthy.", turn.get().answer());
        }

        @Test
        @DisplayName("accepts alternative names for the parameters field")
        void acceptsParameterAliases() {
            for (String key : new String[]{"parameters", "params", "arguments", "args", "input"}) {
                Optional<JsonObject> recovered = recover(
                        "{\"action\":\"call_tool\",\"tool\":\"player_info\",\"" + key
                                + "\":{\"player\":\"Steve\"},\"reasoning\":\"look\"}");
                assertTrue(recovered.isPresent());
                AgentTurn turn = AgentTurn.parse(recovered.get()).orElseThrow();
                assertEquals("Steve", turn.parameters().requireString("player"),
                        "parameters under '" + key + "' should be read");
            }
        }

        @Test
        @DisplayName("accepts synonyms for the action values")
        void acceptsActionSynonyms() {
            for (String action : new String[]{"call_tool", "tool", "call"}) {
                assertToolCall("{\"action\":\"" + action + "\",\"tool\":\"world_time\","
                        + "\"parameters\":{},\"reasoning\":\"x\"}", "world_time");
            }
            for (String action : new String[]{"answer", "respond", "reply", "final"}) {
                JsonObject json = recover("{\"action\":\"" + action
                        + "\",\"answer\":\"ok\",\"reasoning\":\"x\"}").orElseThrow();
                assertFalse(AgentTurn.parse(json).orElseThrow().isToolCall());
            }
        }

        @Test
        @DisplayName("rejects a turn claiming to call a tool without naming one")
        void rejectsToolCallWithoutTool() {
            JsonObject json = recover("{\"action\":\"call_tool\",\"reasoning\":\"doing it\"}")
                    .orElseThrow();
            assertTrue(AgentTurn.parse(json).isEmpty());
        }

        @Test
        @DisplayName("rejects a turn claiming to answer with nothing to say")
        void rejectsEmptyAnswer() {
            JsonObject json = recover("{\"action\":\"answer\",\"reasoning\":\"done\"}").orElseThrow();
            assertTrue(AgentTurn.parse(json).isEmpty());
        }

        @Test
        @DisplayName("the schema restricts tool to exactly the permitted names")
        void schemaRestrictsToolNames() {
            String json = AgentTurn.schemaFor(java.util.List.of("world_time", "player_info")).json();
            assertTrue(json.contains("\"enum\":[\"world_time\",\"player_info\"]"), json);
            assertFalse(json.contains("world_delete"));
            assertTrue(json.contains("\"additionalProperties\":false"));
        }
    }
}
