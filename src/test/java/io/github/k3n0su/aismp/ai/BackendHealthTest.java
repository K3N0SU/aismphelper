package io.github.k3n0su.aismp.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackendHealthTest {

    @Test
    @DisplayName("a localhost failure mentions shared hosting, where localhost cannot work at all")
    void localhostAdviceCoversSharedHosting() {
        for (String url : List.of("http://localhost:11434", "http://127.0.0.1:11434",
                "http://[::1]:11434")) {
            BackendHealth health = BackendHealth.unreachable(url, "connection refused",
                    Duration.ofMillis(5));

            assertFalse(health.reachable());
            String detail = health.detail();
            assertTrue(detail.contains(url), "the URL must be named: " + detail);
            assertTrue(detail.contains("shared hosting"),
                    "a localhost failure must mention that shared hosting cannot use it: " + detail);
            assertTrue(detail.contains("base-url"),
                    "the operator needs the setting to change: " + detail);
        }
    }

    @Test
    @DisplayName("a remote failure gives network advice, not advice to start a local service")
    void remoteAdviceIsAboutTheNetwork() {
        BackendHealth health = BackendHealth.unreachable("https://ollama.example.com",
                "timed out", Duration.ofSeconds(5));

        String detail = health.detail();
        assertFalse(detail.contains("shared hosting"),
                "shared-hosting advice is wrong once the URL is already remote: " + detail);
        assertTrue(detail.contains("0.0.0.0"),
                "binding to loopback is the most common remote failure: " + detail);
        assertTrue(detail.contains("firewall"), detail);
    }

    @Test
    @DisplayName("a reachable backend missing the model is distinguished from an unreachable one")
    void modelMissingIsItsOwnState() {
        BackendHealth missing = BackendHealth.modelMissing("qwen2.5:14b",
                List.of("llama3:8b"), Duration.ofMillis(20));

        assertTrue(missing.reachable());
        assertFalse(missing.modelPresent());
        assertFalse(missing.isUsable());
        assertTrue(missing.summary().contains("wrong model"), missing.summary());

        BackendHealth offline = BackendHealth.unreachable("http://localhost:11434", "refused",
                Duration.ZERO);
        assertFalse(offline.reachable());
        assertTrue(offline.summary().startsWith("offline"), offline.summary());
    }

    @Test
    @DisplayName("a null URL does not throw while building the advice")
    void nullUrlIsTolerated() {
        BackendHealth health = BackendHealth.unreachable(null, "unknown", Duration.ZERO);
        assertFalse(health.reachable());
        assertFalse(health.detail().isBlank());
    }
}
