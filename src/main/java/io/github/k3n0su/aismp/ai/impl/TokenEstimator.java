package io.github.k3n0su.aismp.ai.impl;

import io.github.k3n0su.aismp.ai.ChatRequest;

public final class TokenEstimator {

    private static final double CHARS_PER_TOKEN = 3.5;

    private static final int PER_MESSAGE_OVERHEAD = 8;

    private static final double SAFETY_MARGIN = 1.15;

    private TokenEstimator() {
    }

    public static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        double charsPerToken = looksStructured(text) ? 2.8 : CHARS_PER_TOKEN;
        return (int) Math.ceil(text.length() / charsPerToken * SAFETY_MARGIN);
    }

    public static int estimatePrompt(ChatRequest request) {
        int total = 0;
        for (var message : request.messages()) {
            total += estimate(message.content()) + PER_MESSAGE_OVERHEAD;
        }
        if (request.schema() != null) {
            total += estimate(request.schema().json());
        }
        return (int) Math.ceil(total * SAFETY_MARGIN);
    }

    public static int charsForTokens(int tokens) {
        if (tokens <= 0) {
            return 0;
        }
        return (int) Math.floor(tokens * CHARS_PER_TOKEN / SAFETY_MARGIN);
    }

    public static String truncateToTokens(String text, int tokenBudget) {
        if (text == null || text.isEmpty() || tokenBudget <= 0) {
            return "";
        }
        int maxChars = charsForTokens(tokenBudget);
        if (text.length() <= maxChars) {
            return text;
        }
        String marker = "\n… [truncated to fit the context window]";
        int keep = Math.max(0, maxChars - marker.length());

        int lastNewline = text.lastIndexOf('\n', keep);
        if (lastNewline > keep / 2) {
            keep = lastNewline;
        }
        return text.substring(0, keep) + marker;
    }

    private static boolean looksStructured(String text) {
        int sampleLength = Math.min(text.length(), 512);
        int structuralChars = 0;
        for (int i = 0; i < sampleLength; i++) {
            char c = text.charAt(i);
            if (c == '{' || c == '}' || c == '[' || c == ']' || c == '"' || c == ':' || c == ',') {
                structuralChars++;
            }
        }
        return structuralChars > sampleLength / 12;
    }
}
