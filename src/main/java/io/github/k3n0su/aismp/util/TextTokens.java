package io.github.k3n0su.aismp.util;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class TextTokens {

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "was", "were", "be", "been", "being",
            "to", "of", "in", "on", "at", "for", "with", "by", "from", "as",
            "and", "or", "but", "if", "then", "than", "that", "this", "these", "those",
            "it", "its", "my", "your", "our", "their", "me", "you", "we", "they",
            "do", "does", "did", "can", "could", "would", "should", "will", "shall",
            "have", "has", "had", "please", "just", "now", "get", "make", "why", "what",
            "how", "when", "where", "who", "all", "any", "some", "about", "there", "here");

    private TextTokens() {
    }

    public static Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new HashSet<>();
        for (String raw : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (raw.length() < 2 || STOP_WORDS.contains(raw)) {
                continue;
            }
            tokens.add(raw);
            String stem = stem(raw);
            if (!stem.equals(raw) && stem.length() >= 3) {
                tokens.add(stem);
            }
        }
        return tokens;
    }

    public static Set<String> tokenizeKeepingStopWords(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new HashSet<>();
        for (String raw : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (raw.isEmpty()) {
                continue;
            }
            tokens.add(raw);
            String stem = stem(raw);
            if (!stem.equals(raw) && stem.length() >= 3) {
                tokens.add(stem);
            }
        }
        return tokens;
    }

    public static String stem(String word) {
        if (word == null || word.length() < 4) {
            return word == null ? "" : word;
        }
        if (word.endsWith("ing") && word.length() > 5) {
            String base = word.substring(0, word.length() - 3);
            if (base.length() > 2 && base.charAt(base.length() - 1) == base.charAt(base.length() - 2)) {
                base = base.substring(0, base.length() - 1);
            }
            return base;
        }
        if (word.endsWith("ed") && word.length() > 4) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("es") && word.length() > 4) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    public static int overlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        Set<String> smaller = a.size() <= b.size() ? a : b;
        Set<String> larger = smaller == a ? b : a;
        int count = 0;
        for (String token : smaller) {
            if (larger.contains(token)) {
                count++;
            }
        }
        return count;
    }

    public static boolean isStopWord(String word) {
        return word != null && STOP_WORDS.contains(word.toLowerCase(Locale.ROOT));
    }
}
