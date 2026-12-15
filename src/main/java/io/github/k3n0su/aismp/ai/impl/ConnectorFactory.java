package io.github.k3n0su.aismp.ai.impl;

import io.github.k3n0su.aismp.ai.BackendHealth;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.ai.StructuredOutputDialect;
import io.github.k3n0su.aismp.ai.http.HttpTransport;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.util.Clock;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

public final class ConnectorFactory implements io.github.k3n0su.aismp.Lifecycle, AutoCloseable {

    @Override
    public String name() {
        return "ConnectorFactory";
    }

    @Override
    public void stop() {
        close();
    }

    private final HttpTransport transport;
    private final LocalModelConnector raw;
    private final ResilientConnector wrapped;
    private final AiConfig.Backend backendConfig;

    public ConnectorFactory(AiConfig config, Executor executor, Clock clock, Consumer<String> debugLog) {
        this.backendConfig = config.backend();

        this.transport = new HttpTransport(
                backendConfig.connectTimeout(),
                backendConfig.maxRetries(),
                backendConfig.apiKey(),
                backendConfig.type() == AiConfig.BackendType.GEMINI
                        ? HttpTransport.AuthScheme.GOOGLE_API_KEY
                        : HttpTransport.AuthScheme.BEARER,
                executor,
                debugLog);

        this.raw = switch (backendConfig.type()) {
            case OLLAMA -> new OllamaConnector(
                    backendConfig.baseUrl(), transport, backendConfig.keepAliveSeconds(), debugLog);
            case OPENAI_COMPATIBLE -> new OpenAiCompatibleConnector(
                    backendConfig.baseUrl(), transport, backendConfig.model(), debugLog);
            case GEMINI -> new GeminiConnector(
                    backendConfig.baseUrl(), transport, backendConfig.model(), debugLog);
        };

        this.wrapped = new ResilientConnector(
                raw,
                config.security().maxConcurrentRequests(),
                config.reasoning().responseCacheSize(),
                config.reasoning().responseCacheTtl().toMillis(),
                clock);
    }

    public LocalModelConnector connector() {
        return wrapped;
    }

    public ResilientConnector resilient() {
        return wrapped;
    }

    public CompletableFuture<BackendHealth> healthWithModel() {
        if (raw instanceof OllamaConnector ollama) {
            return ollama.healthFor(backendConfig.model());
        }
        if (raw instanceof OpenAiCompatibleConnector openAi) {
            return openAi.healthFor(backendConfig.model());
        }
        if (raw instanceof GeminiConnector gemini) {
            return gemini.healthFor(backendConfig.model());
        }
        return wrapped.health();
    }

    public CompletableFuture<StructuredOutputDialect> probeDialect() {
        return wrapped.probeDialect();
    }

    public String model() {
        return backendConfig.model();
    }

    @Override
    public void close() {
        wrapped.close();
        transport.close();
    }
}
