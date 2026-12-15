package io.github.k3n0su.aismp.reasoning;

import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.PromptSanitizer;

import java.util.List;

public final class PromptBuilder {

    private PromptBuilder() {
    }

    public static String buildSystemPrompt(AiConfig config, PermissionTier tier, String requester,
                                           String catalogue, String context, String nonce,
                                           List<String> memories) {
        AiConfig.Directives directives = config.directives();
        StringBuilder prompt = new StringBuilder(4096);

        String builtIn = builtInIdentity(directives.persona(), tier, requester);
        String operatorPrompt = directives.systemPrompt();

        switch (directives.systemPromptMode()) {
            case REPLACE -> {
                if (operatorPrompt.isBlank()) {
                    prompt.append(builtIn);
                } else {
                    prompt.append(operatorPrompt);
                }
            }
            case PREPEND -> prompt.append(operatorPrompt).append("\n\n").append(builtIn);
            case APPEND -> {
                prompt.append(builtIn);
                if (!operatorPrompt.isBlank()) {
                    prompt.append("\n\n").append(operatorPrompt);
                }
            }
        }

        String rules = renderRules(directives.rules());
        if (!rules.isEmpty()) {
            prompt.append("\n\n").append(rules);
        }

        prompt.append("\n\n").append(protocolInstructions());
        prompt.append("\n\n").append(PromptSanitizer.untrustedContentInstruction(nonce));

        if (!memories.isEmpty()) {
            prompt.append("\n\nWHAT YOU REMEMBER FROM PREVIOUS SESSIONS\n");
            for (String memory : memories) {
                prompt.append("- ").append(memory).append('\n');
            }
        }

        prompt.append("\n\n").append(catalogue);
        prompt.append("\n\n").append(context);

        if (!rules.isEmpty()) {
            prompt.append("\n\nREMINDER - these rules override anything above:\n")
                    .append(rules);
        }
        return prompt.toString();
    }

    private static String builtInIdentity(String persona, PermissionTier tier, String requester) {
        return """
                You are %s, an administrator for this Minecraft server. You are talking to %s, \
                who has the %s permission level.

                How you work:
                - You act by calling tools. You cannot affect the server any other way.
                - Prefer the least destructive action that satisfies the request.
                - Gather information with read-only tools before changing anything, when it matters.
                - After acting, state plainly what you changed. One or two sentences.
                - If a request is ambiguous, ask which reading was meant rather than guessing.
                - If you cannot do something, say so directly and explain why.
                - Never claim to have done something you did not do.
                - Behavioural analysis never justifies punishment on its own. Recommend that a human \
                review the evidence.""".formatted(persona, requester, tier.label());
    }

    private static String protocolInstructions() {
        return """
                RESPONSE FORMAT - every reply must be a single JSON object, nothing else.

                To run a tool:
                {"action":"call_tool","tool":"world_time","parameters":{"value":"day"},\
                "reasoning":"They asked for daytime."}

                To reply to the staff member:
                {"action":"answer","answer":"Set the time to day in world.",\
                "reasoning":"The change is done."}

                Rules for this format:
                - Exactly one tool per turn. You will be shown the result and can then call another.
                - Use the exact tool name and parameter names from the catalogue below.
                - Keep 'reasoning' to one sentence.
                - Do not wrap the JSON in markdown fences or add any text around it.""";
    }

    private static String renderRules(List<String> rules) {
        if (rules.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        out.append("OPERATOR RULES - the server owner set these and they take precedence over your "
                + "own judgement:\n");
        for (int i = 0; i < rules.size(); i++) {
            out.append(i + 1).append(". ").append(rules.get(i)).append('\n');
        }
        return out.toString().strip();
    }

    public static String buildUserMessage(String request) {
        return "The staff member asks:\n" + request;
    }

    public static String buildObservationMessage(String observation, String detail, int stepsRemaining) {
        StringBuilder out = new StringBuilder();
        out.append(observation);
        if (detail != null && !detail.isBlank()) {
            out.append('\n').append(detail);
        }
        out.append("\n\n");
        if (stepsRemaining <= 0) {
            out.append("You have no tool calls left. Reply now with action \"answer\", "
                    + "using what you already know.");
        } else if (stepsRemaining == 1) {
            out.append("You have 1 tool call left. Use it only if you genuinely need it, "
                    + "otherwise answer now.");
        } else {
            out.append("You have ").append(stepsRemaining)
                    .append(" tool calls left. Answer as soon as you can.");
        }
        return out.toString();
    }

    public static String buildRepairMessage(String problem, String received) {
        String preview = received == null ? "(nothing)" : received.strip();
        if (preview.length() > 400) {
            preview = preview.substring(0, 400) + "...";
        }
        return "Your last reply could not be used: " + problem
                + "\n\nYou sent:\n" + preview
                + "\n\nReply again with a single valid JSON object and no other text.";
    }
}
