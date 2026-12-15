package io.github.k3n0su.aismp.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiKeyTest {

    @Test
    void configuredKeyIsTrimmedAndWins() {
        assertEquals("abc123", ConfigLoader.apiKey("  abc123 "));
    }

    @Test
    void blankKeyFallsBackToEnvironment() {
        String env = System.getenv(ConfigLoader.API_KEY_ENV);
        assertEquals(env == null ? "" : env.trim(), ConfigLoader.apiKey("   "));
        assertEquals(env == null ? "" : env.trim(), ConfigLoader.apiKey(null));
    }
}
