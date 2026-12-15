package io.github.k3n0su.aismp.config;

import org.bukkit.configuration.ConfigurationSection;

import java.time.Duration;
import java.util.List;
import java.util.Set;

public final class ConfigLoader {

    private ConfigLoader() {
    }

    public static AiConfig load(ConfigurationSection root) {
        ConfigReader r = new ConfigReader(root, "");

        AiConfig.Backend backend = backend(r.section("ai"));
        AiConfig.Reasoning reasoning = reasoning(r.section("reasoning"));
        AiConfig.Directives directives = directives(r.section("directives"));
        AiConfig.Security security = security(r.section("security"));
        AiConfig.Context context = context(r.section("context"));
        AiConfig.Memory memory = memory(r.section("memory"));
        AiConfig.Behavior behavior = behavior(r.section("behavior"));
        AiConfig.Alerts alerts = alerts(r.section("alerts"));
        AiConfig.Metrics metrics = metrics(r.section("metrics"));
        AiConfig.Logging logging = logging(r.section("logging"));
        AiConfig.Integrations integrations = integrations(r.section("integrations"));

        AiConfig config = new AiConfig(backend, reasoning, directives, security, context,
                memory, behavior, alerts, metrics, logging, integrations);
        validateCrossField(config);
        return config;
    }

    private static AiConfig.Backend backend(ConfigReader r) {
        AiConfig.BackendType type = AiConfig.BackendType.parse(
                "ai.backend", r.string("backend", "ollama"));

        String defaultUrl = switch (type) {
            case OLLAMA -> "http://localhost:11434";
            case OPENAI_COMPATIBLE -> "http://localhost:1234/v1";
            case GEMINI -> io.github.k3n0su.aismp.ai.impl.GeminiConnector.DEFAULT_BASE_URL;
        };

        String model = type == AiConfig.BackendType.GEMINI
                ? r.string("model", io.github.k3n0su.aismp.ai.impl.GeminiConnector.DEFAULT_MODEL)
                : r.requiredString("model");

        return new AiConfig.Backend(
                type,
                r.url("base-url", defaultUrl),
                model,
                r.string("embedding-model", ""),
                apiKey(r.string("api-key", "")),
                r.decimal("temperature", 0.2, 0.0, 1.0),
                r.decimal("top-p", 0.9, 0.0, 1.0),
                r.integer("context-tokens", 8192, 512, 1_048_576),
                r.integer("max-output-tokens", 1024, 64, 131_072),
                r.duration("request-timeout", Duration.ofSeconds(120)),
                r.duration("connect-timeout", Duration.ofSeconds(5)),
                r.integer("max-retries", 2, 0, 10),
                r.bool("streaming", true),
                r.integer("keep-alive-seconds", 300, 0, 86_400)
        );
    }

    static final String API_KEY_ENV = "AISMP_API_KEY";

    static String apiKey(String configured) {
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        String fromEnv = System.getenv(API_KEY_ENV);
        return fromEnv == null ? "" : fromEnv.trim();
    }

    private static AiConfig.Reasoning reasoning(ConfigReader r) {
        return new AiConfig.Reasoning(
                r.integer("max-steps", 8, 1, 64),
                r.duration("max-wall-clock", Duration.ofMinutes(5)),
                r.integer("json-repair-attempts", 2, 0, 10),
                r.bool("deterministic-fallback", true),
                r.bool("intent-classifier", true),
                r.integer("tool-catalogue-tokens", 1800, 200, 100_000),
                r.integer("response-cache-size", 64, 0, 4096),
                r.duration("response-cache-ttl", Duration.ofMinutes(2))
        );
    }

    private static AiConfig.Directives directives(ConfigReader r) {
        ConfigReader hard = r.section("hard-constraints");
        AiConfig.HardConstraints constraints = new AiConfig.HardConstraints(
                hard.lowerCaseSet("forbidden-tools"),
                hard.regexList("forbidden-commands"),
                hard.stringSet("protected-players"),
                hard.stringSet("protected-worlds"),
                hard.integer("max-affected-players", -1, -1, 100_000),
                hard.lowerCaseSet("always-confirm")
        );

        return new AiConfig.Directives(
                r.string("persona", "AiSMPHelper"),
                r.textBlock("system-prompt", ""),
                AiConfig.SystemPromptMode.parse(
                        "directives.system-prompt-mode", r.string("system-prompt-mode", "append")),
                r.stringList("rules"),
                r.stringList("server-info"),
                constraints
        );
    }

    private static AiConfig.Security security(ConfigReader r) {
        return new AiConfig.Security(
                r.duration("confirmation-timeout", Duration.ofSeconds(60)),
                r.integer("requests-per-minute", 20, 1, 10_000),
                r.integer("burst", 5, 1, 1_000),
                r.bool("allow-raw-commands", false),
                r.regexList("command-blacklist"),
                r.decimal("min-tps-for-heavy-ops", 17.0, 0.0, 20.0),
                r.integer("max-concurrent-requests", 3, 1, 64)
        );
    }

    private static AiConfig.Context context(ConfigReader r) {
        return new AiConfig.Context(
                r.integer("max-tokens", 3000, 256, 500_000),
                r.duration("cache-ttl", Duration.ofSeconds(5)),
                r.bool("include-log-tail", true),
                r.integer("log-tail-lines", 40, 0, 1000),
                r.bool("include-inventories", false),
                r.integer("max-players-listed", 30, 0, 1000)
        );
    }

    private static AiConfig.Memory memory(ConfigReader r) {
        return new AiConfig.Memory(
                r.bool("enabled", true),
                r.integer("max-records", 5000, 0, 1_000_000),
                r.integer("recall-limit", 6, 0, 100),
                r.integer("conversation-turns", 8, 0, 200),
                r.duration("consolidate-after", Duration.ofDays(30))
        );
    }

    private static AiConfig.Behavior behavior(ConfigReader r) {
        return new AiConfig.Behavior(
                r.bool("enabled", true),
                r.duration("analysis-interval", Duration.ofSeconds(30)),
                r.duration("watch-interval", Duration.ofSeconds(5)),
                r.integer("min-samples-per-metric", 40, 5, 100_000),
                r.integer("min-session-minutes", 20, 0, 10_000),
                r.duration("baseline-flush-interval", Duration.ofSeconds(120)),
                r.duration("evict-after", Duration.ofMinutes(10)),
                r.bool("use-packetevents", true),
                r.integer("worker-threads", 2, 1, 32),
                r.stringSet("exempt-game-modes").isEmpty()
                        ? Set.of("CREATIVE", "SPECTATOR")
                        : r.stringSet("exempt-game-modes")
        );
    }

    private static AiConfig.Alerts alerts(ConfigReader r) {
        return new AiConfig.Alerts(
                r.bool("enabled", true),
                r.decimal("min-confidence", 0.7, 0.0, 1.0),
                r.duration("cooldown", Duration.ofMinutes(10)),
                r.integer("max-open", 50, 1, 10_000),
                r.bool("notify-staff", true),
                r.duration("retain-for", Duration.ofDays(30))
        );
    }

    private static AiConfig.Metrics metrics(ConfigReader r) {
        return new AiConfig.Metrics(
                r.duration("sample-interval", Duration.ofSeconds(1)),
                r.integer("history-samples", 300, 10, 100_000),
                r.bool("track-chunk-counts", true)
        );
    }

    private static AiConfig.Logging logging(ConfigReader r) {
        return new AiConfig.Logging(
                r.bool("log-to-console", true),
                r.bool("log-to-file", true),
                r.string("file-name", "audit.log"),
                r.integer("max-file-size-mb", 16, 1, 4096),
                r.integer("keep-files", 5, 0, 100),
                r.bool("redact-ips", true),
                r.bool("log-prompts", false)
        );
    }

    private static AiConfig.Integrations integrations(ConfigReader r) {
        return new AiConfig.Integrations(
                r.bool("enabled", true),
                r.lowerCaseSet("disabled"),
                r.string("map-url", "")
        );
    }

    private static void validateCrossField(AiConfig c) {
        int reserved = c.context().maxTokens() + c.reasoning().toolCatalogueTokens()
                + c.backend().maxOutputTokens();
        if (reserved >= c.backend().contextTokens()) {
            throw new ConfigException("context.max-tokens",
                    "context.max-tokens (" + c.context().maxTokens()
                            + ") + reasoning.tool-catalogue-tokens (" + c.reasoning().toolCatalogueTokens()
                            + ") + ai.max-output-tokens (" + c.backend().maxOutputTokens()
                            + ") = " + reserved + ", which does not fit in ai.context-tokens ("
                            + c.backend().contextTokens() + "). Reduce one, or raise ai.context-tokens.");
        }

        if (c.backend().type() == AiConfig.BackendType.GEMINI && c.backend().apiKey().isBlank()) {
            throw new ConfigException("ai.api-key",
                    "is required when ai.backend is 'gemini'. Create a free key at "
                            + "https://aistudio.google.com/apikey and put it here, or set the "
                            + API_KEY_ENV + " environment variable. "
                            + "Without it every AI request will be rejected with HTTP 403.");
        }

        if (c.backend().connectTimeout().compareTo(c.backend().requestTimeout()) > 0) {
            throw new ConfigException("ai.connect-timeout",
                    "must not exceed ai.request-timeout ("
                            + c.backend().requestTimeout().toSeconds() + "s)");
        }

        if (c.security().burst() > c.security().requestsPerMinute()) {
            throw new ConfigException("security.burst",
                    "must not exceed security.requests-per-minute ("
                            + c.security().requestsPerMinute() + ")");
        }

        if (c.behavior().watchInterval().compareTo(c.behavior().analysisInterval()) > 0) {
            throw new ConfigException("behavior.watch-interval",
                    "must not exceed behavior.analysis-interval ("
                            + c.behavior().analysisInterval().toSeconds()
                            + "s), since watching is supposed to sample more often, not less");
        }

        if (c.backend().embeddingsEnabled() && !c.memory().enabled()) {
            throw new ConfigException("memory.enabled",
                    "must be true to use ai.embedding-model ('" + c.backend().embeddingModel()
                            + "'), which exists only to power semantic memory recall");
        }

        Set<String> both = new java.util.LinkedHashSet<>(c.directives().hardConstraints().forbiddenTools());
        both.retainAll(c.directives().hardConstraints().alwaysConfirm());
        if (!both.isEmpty()) {
            throw new ConfigException("directives.hard-constraints.always-confirm",
                    "lists tool(s) " + both + " that are also in forbidden-tools. A forbidden tool can "
                            + "never run, so confirming it is meaningless. Remove it from one list.");
        }
    }

    public static AiConfig defaults() {
        return load(new org.bukkit.configuration.MemoryConfiguration() {{
            set("ai.model", "qwen2.5:14b-instruct");
        }});
    }

    public static List<String> knownSections() {
        return List.of("ai", "reasoning", "directives", "security", "context", "memory",
                "behavior", "alerts", "metrics", "logging", "integrations");
    }
}
