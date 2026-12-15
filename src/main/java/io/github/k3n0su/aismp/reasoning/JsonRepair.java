package io.github.k3n0su.aismp.reasoning;

import com.google.gson.JsonObject;

import java.util.Optional;

public final class JsonRepair {

    private JsonRepair() {
    }

    public static Optional<JsonObject> repair(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }

        String candidate = isolateObject(raw);
        if (candidate == null) {
            return Optional.empty();
        }

        String working = candidate;

        working = normaliseQuotes(working);
        Optional<JsonObject> afterQuotes = JsonExtractor.tryParse(working);
        if (afterQuotes.isPresent()) {
            return afterQuotes;
        }

        working = normaliseLiterals(working);
        Optional<JsonObject> afterLiterals = JsonExtractor.tryParse(working);
        if (afterLiterals.isPresent()) {
            return afterLiterals;
        }

        working = removeTrailingCommas(working);
        Optional<JsonObject> afterCommas = JsonExtractor.tryParse(working);
        if (afterCommas.isPresent()) {
            return afterCommas;
        }

        working = removeComments(working);
        Optional<JsonObject> afterComments = JsonExtractor.tryParse(working);
        if (afterComments.isPresent()) {
            return afterComments;
        }

        working = quoteBareKeys(working);
        Optional<JsonObject> afterKeys = JsonExtractor.tryParse(working);
        if (afterKeys.isPresent()) {
            return afterKeys;
        }

        return closeUnterminated(working).flatMap(JsonExtractor::tryParse);
    }

    static String isolateObject(String raw) {
        int open = raw.indexOf('{');
        if (open < 0) {
            return null;
        }
        int close = raw.lastIndexOf('}');
        return close > open ? raw.substring(open, close + 1) : raw.substring(open);
    }

    static String normaliseQuotes(String text) {
        return text
                .replace('“', '"')
                .replace('”', '"')
                .replace('„', '"')
                .replace('‘', '\'')
                .replace('’', '\'')
                .replace('«', '"')
                .replace('»', '"');
    }

    private static final java.util.Map<String, String> FOREIGN_LITERALS = java.util.Map.of(
            "True", "true",
            "False", "false",
            "None", "null",
            "NULL", "null",
            "Null", "null",
            "undefined", "null",
            "NaN", "null");

    static String normaliseLiterals(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inString = false;
        boolean escaped = false;

        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);

            if (inString) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                i++;
                continue;
            }
            if (c == '"') {
                inString = true;
                out.append(c);
                i++;
                continue;
            }

            String matched = matchLiteralAt(text, i);
            if (matched != null) {
                out.append(FOREIGN_LITERALS.get(matched));
                i += matched.length();
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String matchLiteralAt(String text, int index) {
        if (index > 0 && isWordChar(text.charAt(index - 1))) {
            return null;
        }
        for (String literal : FOREIGN_LITERALS.keySet()) {
            if (text.startsWith(literal, index)) {
                int after = index + literal.length();
                if (after >= text.length() || !isWordChar(text.charAt(after))) {
                    return literal;
                }
            }
        }
        return null;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    static String removeTrailingCommas(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inString = false;
        boolean escaped = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            if (inString) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                out.append(c);
                continue;
            }
            if (c == ',') {
                int next = i + 1;
                while (next < text.length() && Character.isWhitespace(text.charAt(next))) {
                    next++;
                }
                if (next < text.length() && (text.charAt(next) == '}' || text.charAt(next) == ']')) {
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    static String removeComments(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inString = false;
        boolean escaped = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            if (inString) {
                out.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                out.append(c);
                continue;
            }
            if (c == '/' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                if (next == '/') {
                    while (i < text.length() && text.charAt(i) != '\n') {
                        i++;
                    }
                    out.append('\n');
                    continue;
                }
                if (next == '*') {
                    int end = text.indexOf("*/", i + 2);
                    i = end < 0 ? text.length() : end + 1;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    static String quoteBareKeys(String text) {
        return text.replaceAll("([{,]\\s*)([A-Za-z_][A-Za-z0-9_]*)(\\s*:)", "$1\"$2\"$3");
    }

    static Optional<String> closeUnterminated(String text) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        int lastCompleteKeyValue = -1;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> inString = true;
                case '{', '[' -> depth++;
                case '}', ']' -> depth--;
                case ',' -> {
                    if (depth == 1) {
                        lastCompleteKeyValue = i;
                    }
                }
                default -> {
                }
            }
        }

        if (depth <= 0) {
            return Optional.empty();
        }
        if (depth > 2) {
            return Optional.empty();
        }
        if (inString) {
            if (lastCompleteKeyValue < 0) {
                return Optional.empty();
            }
            String truncated = text.substring(0, lastCompleteKeyValue);
            return Optional.of(truncated + "}".repeat(depth));
        }
        return Optional.of(text + "}".repeat(depth));
    }
}
