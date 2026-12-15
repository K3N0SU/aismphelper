package io.github.k3n0su.aismp.ai;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public interface LocalModelConnector extends AutoCloseable {

    String id();

    String baseUrl();

    CompletableFuture<ChatResponse> chat(ChatRequest request);

    CompletableFuture<ChatResponse> chatStreaming(ChatRequest request, StreamHandler handler);

    CompletableFuture<List<float[]>> embed(List<String> texts, String model);

    CompletableFuture<BackendHealth> health();

    StructuredOutputDialect dialect();

    CompletableFuture<StructuredOutputDialect> probeDialect();

    @Override
    void close();
}
