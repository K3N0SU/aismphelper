package io.github.k3n0su.aismp.memory;

import java.util.List;
import java.util.Locale;

public record MemoryRecord(
        String id,
        Kind kind,
        String subject,
        String content,
        String author,
        long createdAtEpochMs,
        long lastUsedEpochMs,
        int useCount,
        float[] embedding
) {

    public enum Kind {
        PLAYER_NOTE,
        PREFERENCE,
        SERVER_FACT,
        DECISION,
        INVESTIGATION;

        public double weight() {
            return switch (this) {
                case PREFERENCE -> 1.5;
                case PLAYER_NOTE -> 1.2;
                case INVESTIGATION -> 1.1;
                case DECISION -> 1.0;
                case SERVER_FACT -> 0.9;
            };
        }

        public static Kind parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return SERVER_FACT;
            }
            try {
                return valueOf(raw.strip().toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException e) {
                return SERVER_FACT;
            }
        }
    }

    public MemoryRecord {
        subject = subject == null ? "" : subject;
        content = content == null ? "" : content;
        author = author == null ? "unknown" : author;
    }

    public MemoryRecord recalled(long nowEpochMs) {
        return new MemoryRecord(id, kind, subject, content, author,
                createdAtEpochMs, nowEpochMs, useCount + 1, embedding);
    }

    public MemoryRecord withEmbedding(float[] vector) {
        return new MemoryRecord(id, kind, subject, content, author,
                createdAtEpochMs, lastUsedEpochMs, useCount, vector);
    }

    public boolean hasEmbedding() {
        return embedding != null && embedding.length > 0;
    }

    public String searchableText() {
        return subject.isEmpty() ? content : subject + " " + content;
    }

    public String toPromptLine() {
        String label = switch (kind) {
            case PLAYER_NOTE -> "About " + subject;
            case PREFERENCE -> "Operator preference";
            case SERVER_FACT -> "Server fact";
            case DECISION -> "Earlier decision";
            case INVESTIGATION -> "Investigation of " + subject;
        };
        return label + ": " + content;
    }

    public double stalenessScore(long nowEpochMs, long consolidateAfterMs) {
        long ageMs = Math.max(0, nowEpochMs - lastUsedEpochMs);
        double ageFactor = Math.min(1.0, ageMs / (double) Math.max(1, consolidateAfterMs));
        double usefulness = 1.0 / (1.0 + useCount);
        return ageFactor * usefulness / kind.weight();
    }

    public static List<String> jsonFields() {
        return List.of("id", "kind", "subject", "content", "author",
                "createdAt", "lastUsed", "useCount", "embedding");
    }
}
