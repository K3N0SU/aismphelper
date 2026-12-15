package io.github.k3n0su.aismp.config;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record AiConfig(
        Backend backend,
        Reasoning reasoning,
        Directives directives,
        Security security,
        Context context,
        Memory memory,
        Behavior behavior,
        Alerts alerts,
        Metrics metrics,
        Logging logging,
        Integrations integrations
) {

    public enum BackendType {
        OLLAMA,
        OPENAI_COMPATIBLE,
        GEMINI;

        public static BackendType parse(String path, String raw) {
            if (raw == null || raw.isBlank()) {
                return OLLAMA;
            }
            String normalised = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
            return switch (normalised) {
                case "ollama" -> OLLAMA;
                case "openai_compatible", "openai", "llamacpp", "llama_cpp", "lmstudio",
                     "lm_studio", "vllm", "generic" -> OPENAI_COMPATIBLE;
                case "gemini", "google", "google_ai", "googleai", "generative_language" -> GEMINI;
                default -> throw new ConfigException(path,
                        "unknown backend type '" + raw
                                + "'; expected 'ollama', 'openai-compatible' or 'gemini'");
            };
        }

        public boolean isRemoteService() {
            return this == GEMINI;
        }
    }

    public enum SystemPromptMode {
        REPLACE,
        PREPEND,
        APPEND;

        public static SystemPromptMode parse(String path, String raw) {
            if (raw == null || raw.isBlank()) {
                return APPEND;
            }
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new ConfigException(path,
                        "unknown mode '" + raw + "'; expected replace, prepend or append");
            }
        }
    }

    public record Backend(
            BackendType type,
            String baseUrl,
            String model,
            String embeddingModel,
            String apiKey,
            double temperature,
            double topP,
            int contextTokens,
            int maxOutputTokens,
            Duration requestTimeout,
            Duration connectTimeout,
            int maxRetries,
            boolean streaming,
            int keepAliveSeconds
    ) {
        public boolean embeddingsEnabled() {
            return embeddingModel != null && !embeddingModel.isBlank();
        }
    }

    public record Reasoning(
            int maxSteps,
            Duration maxWallClock,
            int jsonRepairAttempts,
            boolean deterministicFallback,
            boolean intentClassifier,
            int toolCatalogueTokens,
            int responseCacheSize,
            Duration responseCacheTtl
    ) {
    }

    public record Directives(
            String persona,
            String systemPrompt,
            SystemPromptMode systemPromptMode,
            List<String> rules,
            List<String> serverInfo,
            HardConstraints hardConstraints
    ) {
        public Directives {
            rules = List.copyOf(rules);
            serverInfo = List.copyOf(serverInfo);
        }
    }

    public record HardConstraints(
            Set<String> forbiddenTools,
            List<String> forbiddenCommands,
            Set<String> protectedPlayers,
            Set<String> protectedWorlds,
            int maxAffectedPlayers,
            Set<String> alwaysConfirm
    ) {
        public HardConstraints {
            forbiddenTools = Set.copyOf(forbiddenTools);
            forbiddenCommands = List.copyOf(forbiddenCommands);
            protectedPlayers = Set.copyOf(protectedPlayers);
            protectedWorlds = Set.copyOf(protectedWorlds);
            alwaysConfirm = Set.copyOf(alwaysConfirm);
        }

        public boolean hasPlayerCap() {
            return maxAffectedPlayers >= 0;
        }
    }

    public record Security(
            Duration confirmationTimeout,
            int requestsPerMinute,
            int burst,
            boolean allowRawCommands,
            List<String> commandBlacklist,
            double minTpsForHeavyOps,
            int maxConcurrentRequests
    ) {
        public Security {
            commandBlacklist = List.copyOf(commandBlacklist);
        }
    }

    public record Context(
            int maxTokens,
            Duration cacheTtl,
            boolean includeLogTail,
            int logTailLines,
            boolean includeInventories,
            int maxPlayersListed
    ) {
    }

    public record Memory(
            boolean enabled,
            int maxRecords,
            int recallLimit,
            int conversationTurns,
            Duration consolidateAfter
    ) {
    }

    public record Behavior(
            boolean enabled,
            Duration analysisInterval,
            Duration watchInterval,
            int minSamplesPerMetric,
            int minSessionMinutes,
            Duration baselineFlushInterval,
            Duration evictAfter,
            boolean usePacketEvents,
            int workerThreads,
            Set<String> exemptGameModes
    ) {
        public Behavior {
            exemptGameModes = Set.copyOf(exemptGameModes);
        }
    }

    public record Alerts(
            boolean enabled,
            double minConfidence,
            Duration cooldown,
            int maxOpen,
            boolean notifyStaff,
            Duration retainFor
    ) {
    }

    public record Metrics(
            Duration sampleInterval,
            int historySamples,
            boolean trackChunkCounts
    ) {
    }

    public record Logging(
            boolean logToConsole,
            boolean logToFile,
            String fileName,
            int maxFileSizeMb,
            int keepFiles,
            boolean redactIps,
            boolean logPrompts
    ) {
    }

    public record Integrations(
            boolean enabled,
            Set<String> disabled,
            String mapUrl
    ) {
        public Integrations {
            disabled = Set.copyOf(disabled);
            mapUrl = mapUrl == null ? "" : mapUrl.strip().replaceAll("/+$", "");
        }

        public boolean mapLinksAvailable() {
            return enabled && !mapUrl.isEmpty();
        }

        public boolean allows(String adapterName) {
            return enabled && !disabled.contains(adapterName.toLowerCase(Locale.ROOT));
        }
    }
}
