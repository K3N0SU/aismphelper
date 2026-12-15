package io.github.k3n0su.aismp.tool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class ToolRelevanceScorer {

    private static final int KEYWORD_WEIGHT = 10;

    private static final int NAME_WEIGHT = 8;

    private static final int DESCRIPTION_WEIGHT = 3;

    private static final int READ_ONLY_BONUS = 1;

    private static final Set<String> DOMAIN_GENERIC = Set.of(
            "server", "player", "players", "minecraft", "thing", "something");

    public List<Tool> rank(List<Tool> tools, String request) {
        if (request == null || request.isBlank()) {
            return List.copyOf(tools);
        }
        Set<String> tokens = tokenize(request);
        if (tokens.isEmpty()) {
            return List.copyOf(tools);
        }

        List<Scored> scored = new ArrayList<>(tools.size());
        for (int i = 0; i < tools.size(); i++) {
            Tool tool = tools.get(i);
            scored.add(new Scored(tool, score(tool, tokens), i));
        }

        scored.sort(Comparator.comparingInt((Scored s) -> -s.score)
                .thenComparingInt(s -> s.originalIndex));

        List<Tool> out = new ArrayList<>(scored.size());
        scored.forEach(entry -> out.add(entry.tool));
        return out;
    }

    int score(Tool tool, Set<String> requestTokens) {
        int total = 0;

        Set<String> keywordTokens = new HashSet<>();
        for (String keyword : tool.keywords()) {
            keywordTokens.addAll(tokenize(keyword));
        }
        for (String token : requestTokens) {
            if (keywordTokens.contains(token)) {
                total += KEYWORD_WEIGHT;
            }
        }

        Set<String> nameTokens = new HashSet<>(List.of(tool.name().split("_")));
        for (String token : requestTokens) {
            if (nameTokens.contains(token)) {
                total += NAME_WEIGHT;
            }
        }

        Set<String> descriptionTokens = tokenize(tool.description());
        for (String token : requestTokens) {
            if (descriptionTokens.contains(token)) {
                total += DESCRIPTION_WEIGHT;
            }
        }

        if (total > 0 && tool.risk() == RiskLevel.READ_ONLY) {
            total += READ_ONLY_BONUS;
        }
        return total;
    }

    static Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>(io.github.k3n0su.aismp.util.TextTokens.tokenize(text));
        tokens.removeAll(DOMAIN_GENERIC);
        return tokens;
    }

    static String stem(String word) {
        return io.github.k3n0su.aismp.util.TextTokens.stem(word);
    }

    private record Scored(Tool tool, int score, int originalIndex) {
    }
}
