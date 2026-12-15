package io.github.k3n0su.aismp.ai;

import java.time.Duration;
import java.util.List;

public record BackendHealth(
        boolean reachable,
        boolean modelPresent,
        List<String> availableModels,
        Duration latency,
        String detail,
        StructuredOutputDialect dialect
) {

    public BackendHealth {
        availableModels = List.copyOf(availableModels);
        detail = detail == null ? "" : detail;
    }

    public boolean isUsable() {
        return reachable && modelPresent;
    }

    public static BackendHealth healthy(List<String> models, Duration latency,
                                        StructuredOutputDialect dialect) {
        return new BackendHealth(true, true, models, latency,
                "Ready. " + models.size() + " model(s) available.", dialect);
    }

    public static BackendHealth modelMissing(String requested, List<String> models, Duration latency) {
        return new BackendHealth(true, false, models, latency,
                "Reachable, but the model '" + requested + "' is not present. "
                        + (models.isEmpty()
                        ? "No models are installed."
                        : "Available: " + String.join(", ", models)),
                null);
    }

    public static BackendHealth unreachable(String baseUrl, String reason, Duration latency) {
        boolean local = baseUrl != null
                && (baseUrl.contains("localhost") || baseUrl.contains("127.0.0.1")
                || baseUrl.contains("[::1]"));

        String advice = local
                ? " Start your backend, or if this server is on shared hosting (a Pterodactyl panel, "
                + "FoliumHost, PriusNodes and the like) then localhost cannot work at all - nothing is "
                + "listening inside your container. Point ai.base-url at a machine you control."
                : " Check the host is reachable from the server, that the backend is bound to 0.0.0.0 "
                + "rather than 127.0.0.1, and that no firewall is blocking the port.";

        return new BackendHealth(false, false, List.of(), latency,
                "Cannot reach " + baseUrl + ": " + reason + "." + advice, null);
    }

    public String summary() {
        if (!reachable) {
            return "offline — " + detail;
        }
        if (!modelPresent) {
            return "reachable, wrong model — " + detail;
        }
        String dialectPart = dialect == null
                ? ""
                : " (structured output: " + dialect.description() + ")";
        return "ready in " + latency.toMillis() + "ms" + dialectPart;
    }
}
