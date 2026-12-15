package io.github.k3n0su.aismp.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {

    private static AiConfig load(String yaml) {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new StringReader(yaml));
        return ConfigLoader.load(config);
    }

    private static final String MINIMAL = "ai:\n  model: qwen2.5:14b-instruct\n";

    @Test
    @DisplayName("a minimal config loads and every default is populated")
    void minimalConfigLoads() {
        AiConfig c = load(MINIMAL);

        assertEquals(AiConfig.BackendType.OLLAMA, c.backend().type());
        assertEquals("http://localhost:11434", c.backend().baseUrl());
        assertEquals("qwen2.5:14b-instruct", c.backend().model());
        assertEquals(0.2, c.backend().temperature());
        assertEquals(8192, c.backend().contextTokens());
        assertTrue(c.behavior().enabled());
        assertTrue(c.memory().enabled());
        assertFalse(c.security().allowRawCommands(), "raw command dispatch must be opt-in");
        assertEquals(Set.of("CREATIVE", "SPECTATOR"), c.behavior().exemptGameModes());
    }

    @Test
    @DisplayName("defaults() matches a minimal file, so deleting a key changes nothing")
    void defaultsMatchMinimalFile() {
        AiConfig fromFile = load(MINIMAL);
        AiConfig fromDefaults = ConfigLoader.defaults();

        assertEquals(fromDefaults, fromFile);
    }

    @Test
    @DisplayName("the model name is required, since there is no sane default for it")
    void modelIsRequired() {
        ConfigException e = assertThrows(ConfigException.class, () -> load("ai:\n  backend: ollama\n"));
        assertEquals("ai.model", e.path());
        assertTrue(e.getMessage().contains("required"));
    }

    @Test
    @DisplayName("the default base URL follows the backend type")
    void defaultUrlFollowsBackend() {
        AiConfig ollama = load("ai:\n  backend: ollama\n  model: m\n");
        assertEquals("http://localhost:11434", ollama.backend().baseUrl());

        AiConfig openai = load("ai:\n  backend: openai-compatible\n  model: m\n");
        assertEquals("http://localhost:1234/v1", openai.backend().baseUrl());
    }

    @Test
    @DisplayName("backend aliases map to the right wire protocol")
    void backendAliases() {
        for (String alias : new String[]{"openai-compatible", "openai", "llamacpp", "lm_studio", "vllm"}) {
            AiConfig c = load("ai:\n  backend: " + alias + "\n  model: m\n");
            assertEquals(AiConfig.BackendType.OPENAI_COMPATIBLE, c.backend().type(),
                    "alias should map to OpenAI-compatible: " + alias);
        }
    }

    @Test
    @DisplayName("an unknown backend names the offending path instead of silently defaulting")
    void unknownBackendRejected() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> load("ai:\n  backend: gpt4\n  model: m\n"));
        assertEquals("ai.backend", e.path());
        assertTrue(e.getMessage().contains("gpt4"));
    }

    @Test
    @DisplayName("trailing slashes are stripped so URL concatenation cannot double them")
    void trailingSlashStripped() {
        AiConfig c = load("ai:\n  model: m\n  base-url: 'http://localhost:11434///'\n");
        assertEquals("http://localhost:11434", c.backend().baseUrl());
    }

    @Test
    @DisplayName("a non-HTTP base URL is rejected")
    void nonHttpUrlRejected() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> load("ai:\n  model: m\n  base-url: 'localhost:11434'\n"));
        assertEquals("ai.base-url", e.path());
    }

    @Test
    @DisplayName("out-of-range numbers are rejected with their bounds, not clamped")
    void outOfRangeRejected() {
        ConfigException temp = assertThrows(ConfigException.class,
                () -> load(aiSection("temperature", "5.0")));
        assertEquals("ai.temperature", temp.path());
        assertTrue(temp.getMessage().contains("between 0.0 and 1.0"));

        ConfigException steps = assertThrows(ConfigException.class,
                () -> load(MINIMAL + "reasoning:\n  max-steps: 0\n"));
        assertEquals("reasoning.max-steps", steps.path());
    }

    private static String aiSection(String key, String value) {
        return "ai:\n  model: m\n  " + key + ": " + value + "\n";
    }

    @Test
    @DisplayName("durations accept bare seconds, compact forms and English")
    void durationForms() {
        assertEquals(Duration.ofSeconds(45),
                load(aiSection("request-timeout", "45")).backend().requestTimeout());
        assertEquals(Duration.ofSeconds(90),
                load(aiSection("request-timeout", "90s")).backend().requestTimeout());
        assertEquals(Duration.ofMinutes(2),
                load(aiSection("request-timeout", "2m")).backend().requestTimeout());
        assertEquals(Duration.ofMinutes(10),
                load(aiSection("request-timeout", "ten minutes")).backend().requestTimeout());
    }

    @Test
    @DisplayName("an unparseable duration is rejected with a hint, not coerced to zero")
    void badDurationRejected() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> load(aiSection("request-timeout", "whenever")));
        assertEquals("ai.request-timeout", e.path());
        assertTrue(e.getMessage().contains("Try"), "message should suggest valid forms");
    }

    @Test
    @DisplayName("operator directives load in order, including the hard constraints")
    void directivesLoad() {
        AiConfig c = load(MINIMAL + """
                directives:
                  persona: Warden
                  system-prompt: |-
                    You are the warden of this server.
                    Be terse.
                  system-prompt-mode: prepend
                  rules:
                    - Never ban a player without staff approval.
                    - Always announce restarts twice.
                  server-info:
                    - This is a lifesteal SMP.
                  hard-constraints:
                    forbidden-tools:
                      - World_Delete
                      - server_shutdown
                    forbidden-commands:
                      - '^op\\s'
                      - '^deop\\s'
                    protected-players:
                      - Notch
                    protected-worlds:
                      - world_the_end
                    max-affected-players: 25
                    always-confirm:
                      - player_ban
                """);

        AiConfig.Directives d = c.directives();
        assertEquals("Warden", d.persona());
        assertEquals(AiConfig.SystemPromptMode.PREPEND, d.systemPromptMode());
        assertTrue(d.systemPrompt().contains("warden of this server"));
        assertTrue(d.systemPrompt().contains("Be terse."), "block scalar should keep both lines");
        assertEquals(2, d.rules().size());
        assertEquals("Never ban a player without staff approval.", d.rules().get(0));
        assertEquals(1, d.serverInfo().size());

        AiConfig.HardConstraints h = d.hardConstraints();
        assertTrue(h.forbiddenTools().contains("world_delete"));
        assertTrue(h.forbiddenTools().contains("server_shutdown"));
        assertEquals(2, h.forbiddenCommands().size());
        assertTrue(h.protectedPlayers().contains("Notch"));
        assertTrue(h.protectedWorlds().contains("world_the_end"));
        assertEquals(25, h.maxAffectedPlayers());
        assertTrue(h.hasPlayerCap());
        assertTrue(h.alwaysConfirm().contains("player_ban"));
    }

    @Test
    @DisplayName("directive lists default to empty and the player cap defaults to disabled")
    void directiveDefaults() {
        AiConfig.HardConstraints h = load(MINIMAL).directives().hardConstraints();
        assertTrue(h.forbiddenTools().isEmpty());
        assertTrue(h.forbiddenCommands().isEmpty());
        assertEquals(-1, h.maxAffectedPlayers());
        assertFalse(h.hasPlayerCap());
    }

    @Test
    @DisplayName("an invalid regex in forbidden-commands fails at startup, not at block time")
    void invalidRegexRejected() {
        ConfigException e = assertThrows(ConfigException.class, () -> load(MINIMAL + """
                directives:
                  hard-constraints:
                    forbidden-commands:
                      - '^op[unclosed'
                """));
        assertEquals("directives.hard-constraints.forbidden-commands", e.path());
        assertTrue(e.getMessage().contains("^op[unclosed"));
    }

    @Test
    @DisplayName("an unknown system-prompt mode is rejected")
    void unknownPromptModeRejected() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> load(MINIMAL + "directives:\n  system-prompt-mode: merge\n"));
        assertEquals("directives.system-prompt-mode", e.path());
    }

    @Test
    @DisplayName("a token budget that cannot fit the model's window is rejected with the arithmetic")
    void tokenBudgetOverflowRejected() {
        ConfigException e = assertThrows(ConfigException.class, () -> load("""
                ai:
                  model: m
                  context-tokens: 4096
                  max-output-tokens: 1024
                context:
                  max-tokens: 3000
                reasoning:
                  tool-catalogue-tokens: 1800
                """));
        assertEquals("context.max-tokens", e.path());
        assertTrue(e.getMessage().contains("4096"));
    }

    @Test
    @DisplayName("a connect timeout longer than the request timeout is rejected")
    void connectTimeoutMustFit() {
        ConfigException e = assertThrows(ConfigException.class, () -> load("""
                ai:
                  model: m
                  request-timeout: 10s
                  connect-timeout: 30s
                """));
        assertEquals("ai.connect-timeout", e.path());
    }

    @Test
    @DisplayName("burst above the sustained rate is rejected as unreachable")
    void burstMustNotExceedRate() {
        ConfigException e = assertThrows(ConfigException.class, () -> load(MINIMAL + """
                security:
                  requests-per-minute: 10
                  burst: 50
                """));
        assertEquals("security.burst", e.path());
    }

    @Test
    @DisplayName("a watch interval slower than routine analysis is rejected as self-defeating")
    void watchMustBeFasterThanAnalysis() {
        ConfigException e = assertThrows(ConfigException.class, () -> load(MINIMAL + """
                behavior:
                  analysis-interval: 30s
                  watch-interval: 60s
                """));
        assertEquals("behavior.watch-interval", e.path());
    }

    @Test
    @DisplayName("configuring embeddings without memory is rejected as pointless")
    void embeddingsRequireMemory() {
        ConfigException e = assertThrows(ConfigException.class, () -> load("""
                ai:
                  model: m
                  embedding-model: nomic-embed-text
                memory:
                  enabled: false
                """));
        assertEquals("memory.enabled", e.path());
    }

    @Test
    @DisplayName("a tool both forbidden and force-confirmed is rejected as contradictory")
    void contradictoryToolListsRejected() {
        ConfigException e = assertThrows(ConfigException.class, () -> load(MINIMAL + """
                directives:
                  hard-constraints:
                    forbidden-tools:
                      - world_delete
                    always-confirm:
                      - world_delete
                """));
        assertEquals("directives.hard-constraints.always-confirm", e.path());
        assertTrue(e.getMessage().contains("world_delete"));
    }

    @Test
    @DisplayName("embeddings are reported as enabled only when a model is named")
    void embeddingsEnabledFlag() {
        assertFalse(load(MINIMAL).backend().embeddingsEnabled());
        assertTrue(load("ai:\n  model: m\n  embedding-model: nomic-embed-text\n")
                .backend().embeddingsEnabled());
    }

    @Test
    @DisplayName("integrations can be disabled individually, case-insensitively")
    void integrationToggles() {
        AiConfig c = load(MINIMAL + """
                integrations:
                  enabled: true
                  disabled:
                    - LuckPerms
                    - DiscordSRV
                """);
        assertFalse(c.integrations().allows("luckperms"));
        assertFalse(c.integrations().allows("LuckPerms"));
        assertFalse(c.integrations().allows("DISCORDSRV"));
        assertTrue(c.integrations().allows("worldguard"));
    }

    @Test
    @DisplayName("the master integration switch overrides individual entries")
    void integrationMasterSwitch() {
        AiConfig c = load(MINIMAL + "integrations:\n  enabled: false\n");
        assertFalse(c.integrations().allows("worldguard"));
    }

    @Test
    @DisplayName("the config tree is deeply immutable, so a reload cannot be seen half-applied")
    void configIsImmutable() {
        AiConfig c = load(MINIMAL + """
                directives:
                  rules:
                    - One rule.
                  hard-constraints:
                    forbidden-tools:
                      - world_delete
                """);
        assertThrows(UnsupportedOperationException.class,
                () -> c.directives().rules().add("injected"));
        assertThrows(UnsupportedOperationException.class,
                () -> c.directives().hardConstraints().forbiddenTools().add("injected"));
        assertThrows(UnsupportedOperationException.class,
                () -> c.security().commandBlacklist().add("injected"));
    }

    @Test
    @DisplayName("an empty file loads entirely from defaults except the required model")
    void emptySectionsFallThrough() {
        AiConfig c = load("""
                ai:
                  model: m
                reasoning:
                directives:
                security:
                behavior:
                """);
        assertEquals(8, c.reasoning().maxSteps());
        assertTrue(c.directives().rules().isEmpty());
        assertEquals("AiSMPHelper", c.directives().persona());
        assertTrue(c.behavior().enabled());
    }
}
