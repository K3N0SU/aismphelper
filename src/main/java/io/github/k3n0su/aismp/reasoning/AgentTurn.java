package io.github.k3n0su.aismp.reasoning;

import com.google.gson.JsonObject;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.tool.Params;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

public record AgentTurn(
        Action action,
        String tool,
        Params parameters,
        String reasoning,
        String answer
) {

    public enum Action {
        CALL_TOOL,
        ANSWER
    }

    public AgentTurn {
        reasoning = reasoning == null ? "" : reasoning;
        answer = answer == null ? "" : answer;
        parameters = parameters == null ? Params.empty() : parameters;
    }

    public static JsonSchema schemaFor(List<String> permittedTools) {
        return JsonSchema.object("agent_turn")
                .describe("Your decision for this step. Either call one tool, or answer the staff member.")
                .enumProperty("action",
                        "Use call_tool to run a tool. Use answer when you have everything you need, "
                                + "or when no tool is required.",
                        List.of("call_tool", "answer"), true)
                .enumProperty("tool",
                        "The exact tool to call. Required when action is call_tool; omit when answering.",
                        permittedTools, false)
                .freeObjectProperty("parameters",
                        "Arguments for the tool, matching its documented parameters. "
                                + "Use {} for a tool that takes none.", false)
                .stringProperty("reasoning",
                        "One short sentence explaining this step. Never more than one sentence.", true)
                .stringProperty("answer",
                        "Your reply to the staff member. Required when action is answer.", false)
                .build();
    }

    public static Optional<AgentTurn> parse(JsonObject json) {
        if (json == null) {
            return Optional.empty();
        }

        String action = optString(json, "action").map(s -> s.toLowerCase(Locale.ROOT)).orElse("");
        Optional<String> tool = optString(json, "tool");
        Optional<String> answer = optString(json, "answer");
        String reasoning = optString(json, "reasoning").orElse("");

        JsonObject parameterObject = json.has("parameters") && json.get("parameters").isJsonObject()
                ? json.getAsJsonObject("parameters")
                : new JsonObject();

        if (parameterObject.isEmpty()) {
            for (String alternative : new String[]{"params", "arguments", "args", "input"}) {
                if (json.has(alternative) && json.get(alternative).isJsonObject()) {
                    parameterObject = json.getAsJsonObject(alternative);
                    break;
                }
            }
        }

        boolean wantsTool = action.equals("call_tool") || action.equals("tool")
                || action.equals("call");
        boolean wantsAnswer = action.equals("answer") || action.equals("respond")
                || action.equals("reply") || action.equals("final");

        if (!wantsTool && !wantsAnswer) {
            wantsTool = tool.isPresent();
            wantsAnswer = !wantsTool && answer.isPresent();
        }

        if (wantsTool && tool.isPresent()) {
            return Optional.of(new AgentTurn(Action.CALL_TOOL, tool.get(),
                    new Params(parameterObject), reasoning, answer.orElse("")));
        }
        if (wantsAnswer && answer.isPresent()) {
            return Optional.of(new AgentTurn(Action.ANSWER, null, Params.empty(),
                    reasoning, answer.get()));
        }

        return Optional.empty();
    }

    private static Optional<String> optString(JsonObject json, String key) {
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return Optional.empty();
        }
        var element = json.get(key);
        if (!element.isJsonPrimitive()) {
            return Optional.empty();
        }
        String value = element.getAsString().strip();
        return value.isEmpty() ? Optional.empty() : Optional.of(value);
    }

    public boolean isToolCall() {
        return action == Action.CALL_TOOL;
    }

    public String describe() {
        return isToolCall()
                ? "call " + tool + " " + parameters
                : "answer";
    }
}
