package io.github.k3n0su.aismp.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class MemoryRecaller {

    private static final double SEMANTIC_WEIGHT = 1.0;

    private static final double KEYWORD_WEIGHT = 0.8;

    private static final double SUBJECT_MATCH_BONUS = 2.0;

    private static final double MINIMUM_SCORE = 0.15;

    private MemoryRecaller() {
    }

    public static List<MemoryRecord> recall(List<MemoryRecord> memories, String request,
                                            float[] requestEmbedding, int limit) {
        if (memories.isEmpty() || limit <= 0) {
            return List.of();
        }
        Set<String> requestTokens = tokenize(request);

        List<Scored> scored = new ArrayList<>(memories.size());
        for (MemoryRecord memory : memories) {
            double score = score(memory, request, requestTokens, requestEmbedding);
            if (score >= MINIMUM_SCORE) {
                scored.add(new Scored(memory, score));
            }
        }

        scored.sort(Comparator.comparingDouble((Scored entry) -> -entry.score));

        List<MemoryRecord> out = new ArrayList<>(Math.min(limit, scored.size()));
        for (int i = 0; i < scored.size() && out.size() < limit; i++) {
            out.add(scored.get(i).memory);
        }
        return out;
    }

    static double score(MemoryRecord memory, String request, Set<String> requestTokens,
                        float[] requestEmbedding) {
        double total = 0;

        if (requestEmbedding != null && memory.hasEmbedding()) {
            double similarity = cosineSimilarity(requestEmbedding, memory.embedding());
            if (similarity > 0) {
                total += similarity * SEMANTIC_WEIGHT;
            }
        }

        Set<String> memoryTokens = tokenize(memory.searchableText());
        int overlap = io.github.k3n0su.aismp.util.TextTokens.overlap(requestTokens, memoryTokens);
        if (overlap > 0) {
            total += (overlap / (double) requestTokens.size()) * KEYWORD_WEIGHT;
        }

        if (!memory.subject().isEmpty()
                && request.toLowerCase(Locale.ROOT).contains(memory.subject().toLowerCase(Locale.ROOT))) {
            total += SUBJECT_MATCH_BONUS;
        }

        return total * memory.kind().weight();
    }

    static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return 0.0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    static Set<String> tokenize(String text) {
        return io.github.k3n0su.aismp.util.TextTokens.tokenize(text);
    }

    public static List<MemoryRecord> selectForPruning(List<MemoryRecord> memories, int maxRecords,
                                                      long nowEpochMs, long consolidateAfterMs) {
        if (memories.size() <= maxRecords) {
            return List.of();
        }
        List<MemoryRecord> byStaleness = new ArrayList<>(memories);
        byStaleness.sort(Comparator.comparingDouble(
                (MemoryRecord memory) -> -memory.stalenessScore(nowEpochMs, consolidateAfterMs)));

        int excess = memories.size() - maxRecords;
        return List.copyOf(byStaleness.subList(0, Math.min(excess, byStaleness.size())));
    }

    public static Map<MemoryRecord.Kind, Integer> countByKind(List<MemoryRecord> memories) {
        Map<MemoryRecord.Kind, Integer> counts = new HashMap<>();
        for (MemoryRecord.Kind kind : MemoryRecord.Kind.values()) {
            counts.put(kind, 0);
        }
        for (MemoryRecord memory : memories) {
            counts.merge(memory.kind(), 1, Integer::sum);
        }
        return counts;
    }

    private record Scored(MemoryRecord memory, double score) {
    }
}
