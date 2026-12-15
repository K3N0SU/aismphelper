package io.github.k3n0su.aismp.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShippedConfigTest {

    private static YamlConfiguration loadShipped() {
        InputStream in = ShippedConfigTest.class.getClassLoader().getResourceAsStream("config.yml");
        assertNotNull(in, "config.yml is missing from the jar resources");
        try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (Exception e) {
            throw new AssertionError("shipped config.yml is not loadable: " + e.getMessage(), e);
        }
    }

    @Test
    @DisplayName("the shipped config.yml is valid YAML and passes every validation rule")
    void shippedConfigLoads() {
        YamlConfiguration yaml = loadShipped();
        AiConfig config = assertDoesNotThrow(() -> ConfigLoader.load(yaml),
                "the shipped config.yml must load cleanly, or the plugin fails on first run for "
                        + "every operator");

        assertEquals(AiConfig.BackendType.OLLAMA, config.backend().type());
        assertFalse(config.backend().model().isBlank(), "a model must be pre-filled");
        assertTrue(config.behavior().enabled());
    }

    @Test
    @DisplayName("the shipped file contains no tab characters")
    void noTabsInShippedConfig() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in);
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int tab = text.indexOf('\t');
            if (tab >= 0) {
                long line = text.substring(0, tab).chars().filter(c -> c == '\n').count() + 1;
                throw new AssertionError("config.yml contains a tab character on line " + line);
            }
        }
    }

    @Test
    @DisplayName("every top-level section in the shipped file is one the loader recognises")
    void noUnknownSections() {
        YamlConfiguration yaml = loadShipped();
        List<String> known = ConfigLoader.knownSections();
        for (String key : yaml.getKeys(false)) {
            assertTrue(known.contains(key),
                    "shipped config.yml has section '" + key + "' which ConfigLoader does not read. "
                            + "Known: " + known);
        }
    }

    @Test
    @DisplayName("every section the loader reads is present in the shipped file")
    void allSectionsDocumented() {
        YamlConfiguration yaml = loadShipped();
        for (String section : ConfigLoader.knownSections()) {
            assertTrue(yaml.contains(section),
                    "ConfigLoader reads section '" + section
                            + "' but the shipped config.yml never mentions it");
        }
    }

    @Test
    @DisplayName("the shipped defaults match the code defaults exactly")
    void shippedMatchesCodeDefaults() {
        AiConfig shipped = ConfigLoader.load(loadShipped());
        AiConfig code = ConfigLoader.defaults();

        assertEquals(code.backend().temperature(), shipped.backend().temperature());
        assertEquals(code.backend().contextTokens(), shipped.backend().contextTokens());
        assertEquals(code.backend().requestTimeout(), shipped.backend().requestTimeout());
        assertEquals(code.reasoning().maxSteps(), shipped.reasoning().maxSteps());
        assertEquals(code.reasoning().toolCatalogueTokens(), shipped.reasoning().toolCatalogueTokens());
        assertEquals(code.context().maxTokens(), shipped.context().maxTokens());
        assertEquals(code.security().confirmationTimeout(), shipped.security().confirmationTimeout());
        assertEquals(code.security().requestsPerMinute(), shipped.security().requestsPerMinute());
        assertEquals(code.security().minTpsForHeavyOps(), shipped.security().minTpsForHeavyOps());
        assertEquals(code.behavior().minSamplesPerMetric(), shipped.behavior().minSamplesPerMetric());
        assertEquals(code.behavior().analysisInterval(), shipped.behavior().analysisInterval());
        assertEquals(code.alerts().minConfidence(), shipped.alerts().minConfidence());
        assertEquals(code.metrics().historySamples(), shipped.metrics().historySamples());
        assertEquals(code.logging().maxFileSizeMb(), shipped.logging().maxFileSizeMb());
        assertEquals(code.behavior().exemptGameModes(), shipped.behavior().exemptGameModes());
    }

    @Test
    @DisplayName("the shipped file ships safe security defaults")
    void shippedDefaultsAreSafe() {
        AiConfig config = ConfigLoader.load(loadShipped());

        assertFalse(config.security().allowRawCommands(),
                "raw command dispatch must ship disabled");

        List<String> blacklist = config.security().commandBlacklist();
        assertTrue(blacklist.stream().anyMatch(p -> p.contains("stop")),
                "the shipped command blacklist should cover /stop");

        List<String> forbidden = config.directives().hardConstraints().forbiddenCommands();
        assertTrue(forbidden.stream().anyMatch(p -> p.contains("op")),
                "the shipped hard constraints should cover /op");

        assertTrue(config.logging().redactIps(), "IP redaction should ship enabled");
    }

    @Test
    @DisplayName("the shipped rules encode the never-auto-punish requirement")
    void shippedRulesForbidAutoPunishment() {
        AiConfig config = ConfigLoader.load(loadShipped());
        List<String> rules = config.directives().rules();
        assertFalse(rules.isEmpty(), "the shipped file should demonstrate the rules feature");
        assertTrue(rules.stream().anyMatch(r -> r.toLowerCase().contains("punish")),
                "a shipped rule should state that behavioural analysis never justifies punishment: "
                        + rules);
    }

    @Test
    @DisplayName("selecting gemini without a key fails at load, not on the first request")
    void geminiRequiresAnApiKey() {
        YamlConfiguration yaml = loadShipped();
        yaml.set("ai.backend", "gemini");
        yaml.set("ai.api-key", "");

        ConfigException thrown = assertThrows(ConfigException.class, () -> ConfigLoader.load(yaml));
        assertEquals("ai.api-key", thrown.path());
        assertTrue(thrown.getMessage().contains("aistudio.google.com"),
                "the error must say where to get a key: " + thrown.getMessage());
    }

    @Test
    @DisplayName("gemini defaults its model and endpoint, since both are fixed and discoverable")
    void geminiHasWorkingDefaults() {
        YamlConfiguration yaml = loadShipped();
        yaml.set("ai.backend", "gemini");
        yaml.set("ai.api-key", "AIzaTestKey");
        yaml.set("ai.model", null);
        yaml.set("ai.base-url", null);

        AiConfig config = assertDoesNotThrow(() -> ConfigLoader.load(yaml));

        assertEquals(AiConfig.BackendType.GEMINI, config.backend().type());
        assertTrue(config.backend().type().isRemoteService(),
                "gemini must be flagged as sending prompts off the machine");
        assertFalse(config.backend().model().isBlank());
        assertTrue(config.backend().baseUrl().contains("generativelanguage.googleapis.com"),
                config.backend().baseUrl());
    }

    @Test
    @DisplayName("the local backends are not flagged as remote services")
    void localBackendsAreNotRemote() {
        assertFalse(AiConfig.BackendType.OLLAMA.isRemoteService());
        assertFalse(AiConfig.BackendType.OPENAI_COMPATIBLE.isRemoteService());
    }

    @Test
    @DisplayName("every shipped regex compiles")
    void shippedRegexesCompile() {
        AiConfig config = ConfigLoader.load(loadShipped());
        assertFalse(config.security().commandBlacklist().isEmpty(),
                "the shipped command-blacklist should be non-empty so the regex path is exercised");
        assertFalse(config.directives().hardConstraints().forbiddenCommands().isEmpty(),
                "the shipped forbidden-commands should be non-empty");
    }

    @Test
    @DisplayName("the shipped token budget leaves headroom in the model window")
    void shippedTokenBudgetFits() {
        AiConfig c = ConfigLoader.load(loadShipped());
        int reserved = c.context().maxTokens()
                + c.reasoning().toolCatalogueTokens()
                + c.backend().maxOutputTokens();
        assertTrue(reserved < c.backend().contextTokens(),
                "shipped budgets must fit: " + reserved + " >= " + c.backend().contextTokens());
        assertTrue(reserved <= c.backend().contextTokens() * 0.9,
                "shipped budgets should leave at least 10% headroom for token-estimation error");
    }
}
