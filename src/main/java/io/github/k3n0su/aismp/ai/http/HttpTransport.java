package io.github.k3n0su.aismp.ai.http;

import io.github.k3n0su.aismp.ai.ModelException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

public final class HttpTransport implements AutoCloseable {

    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;

    private static final Duration RETRY_BASE_DELAY = Duration.ofMillis(250);

    private final HttpClient client;
    private final Executor executor;
    private final int maxRetries;
    private final String apiKey;
    private final Consumer<String> debugLog;

    public enum AuthScheme {
        BEARER,
        GOOGLE_API_KEY
    }

    private final AuthScheme authScheme;

    public HttpTransport(Duration connectTimeout, int maxRetries, String apiKey,
                         AuthScheme authScheme, Executor executor, Consumer<String> debugLog) {
        this.executor = executor;
        this.maxRetries = Math.max(0, maxRetries);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.authScheme = authScheme == null ? AuthScheme.BEARER : authScheme;
        this.debugLog = debugLog == null ? line -> {
        } : debugLog;
        this.client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                                                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .executor(executor)
                .build();
    }

    public CompletableFuture<String> postJson(String url, String json, Duration timeout) {
        return attempt(url, json, timeout, 0);
    }

    public CompletableFuture<String> getJson(String url, Duration timeout) {
        HttpRequest request = baseRequest(url, timeout).GET().build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .handle((response, error) -> {
                    if (error != null) {
                        throw translate(url, error, timeout);
                    }
                    return requireSuccess(url, response);
                });
    }

    private CompletableFuture<String> attempt(String url, String json, Duration timeout, int attemptNumber) {
        HttpRequest request = baseRequest(url, timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .handle((response, error) -> new Attempt(response, error))
                .thenCompose(outcome -> {
                    if (outcome.error != null) {
                        ModelException translated = translate(url, outcome.error, timeout);
                        if (translated.isRetryable() && attemptNumber < maxRetries) {
                            return retryAfterDelay(url, json, timeout, attemptNumber, translated);
                        }
                        return CompletableFuture.failedFuture(translated);
                    }
                    int status = outcome.response.statusCode();
                    if (isRetryableStatus(status) && attemptNumber < maxRetries) {
                        return retryAfterDelay(url, json, timeout, attemptNumber,
                                new ModelException.Unavailable(url, "HTTP " + status, null));
                    }
                    try {
                        return CompletableFuture.completedFuture(requireSuccess(url, outcome.response));
                    } catch (RuntimeException e) {
                        return CompletableFuture.failedFuture(e);
                    }
                });
    }

    private CompletableFuture<String> retryAfterDelay(String url, String json, Duration timeout,
                                                      int attemptNumber, ModelException cause) {
                        long delayMillis = RETRY_BASE_DELAY.toMillis() * (1L << attemptNumber);
        delayMillis += ThreadLocalRandom.current().nextLong(delayMillis / 2 + 1);
        debugLog.accept("retrying " + url + " in " + delayMillis + "ms after: " + cause.getMessage());

        java.util.concurrent.Executor afterDelay = CompletableFuture.delayedExecutor(
                delayMillis, java.util.concurrent.TimeUnit.MILLISECONDS, Runnable::run);
        return CompletableFuture.runAsync(() -> { }, afterDelay)
                .thenCompose(ignored -> attempt(url, json, timeout, attemptNumber + 1));
    }

    public CompletableFuture<Void> postStreamingLines(String url, String json, Duration timeout,
                                                      Consumer<String> lineConsumer) {
        HttpRequest request = baseRequest(url, timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        return client.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                .handle((response, error) -> {
                    if (error != null) {
                        throw translate(url, error, timeout);
                    }
                    int status = response.statusCode();
                    if (status < 200 || status >= 300) {
                                                                        String body = response.body()
                                .limit(64)
                                .reduce("", (a, b) -> a.isEmpty() ? b : a + "\n" + b);
                        throw statusException(url, status, body);
                    }
                    long bytes = 0;
                    var iterator = response.body().iterator();
                    while (iterator.hasNext()) {
                        String line = iterator.next();
                        bytes += line.length() + 1;
                        if (bytes > MAX_BODY_BYTES) {
                            throw new ModelException.Protocol(
                                    "streaming response from " + url + " exceeded " + MAX_BODY_BYTES
                                            + " bytes; is ai.base-url pointing at an inference server?");
                        }
                        lineConsumer.accept(line);
                    }
                    return null;
                });
    }

    private HttpRequest.Builder baseRequest(String url, Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("User-Agent", "AiSMPHelper");
        if (!apiKey.isEmpty()) {
            switch (authScheme) {
                case GOOGLE_API_KEY -> builder.header("x-goog-api-key", apiKey);
                case BEARER -> builder.header("Authorization", "Bearer " + apiKey);
            }
        }
        return builder;
    }

    private String requireSuccess(String url, HttpResponse<String> response) {
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            String body = response.body();
            if (body != null && body.length() > MAX_BODY_BYTES) {
                throw new ModelException.Protocol(
                        "response from " + url + " exceeded " + MAX_BODY_BYTES + " bytes");
            }
            return body == null ? "" : body;
        }
        throw statusException(url, status, response.body());
    }

    private static ModelException statusException(String url, int status, String body) {
        String detail = body == null ? "" : body.strip();
        if (detail.length() > 600) {
            detail = detail.substring(0, 600) + "…";
        }
        if (status == 404) {
                                    return new ModelException.Protocol("HTTP 404 for " + url
                    + " — check that ai.backend matches the software at ai.base-url. " + detail);
        }
        if (status == 400 || status == 422) {
                                    return new ModelException.Protocol("HTTP " + status + " from " + url + ": " + detail);
        }
        if (status == 401 || status == 403) {
            return new ModelException.Protocol("HTTP " + status + " from " + url
                    + " — the backend wants credentials. Set ai.api-key. " + detail);
        }
        return new ModelException.Unavailable(url, "HTTP " + status + " " + detail, null);
    }

    private static boolean isRetryableStatus(int status) {
        return status == 429 || status == 502 || status == 503 || status == 504;
    }

    private static ModelException translate(String url, Throwable error, Duration timeout) {
        Throwable cause = unwrap(error);

        if (cause instanceof ModelException already) {
            return already;
        }
        if (cause instanceof HttpConnectTimeoutException) {
            return new ModelException.Unavailable(url,
                    "connection timed out — nothing accepted a connection", cause);
        }
        if (cause instanceof HttpTimeoutException || cause instanceof TimeoutException) {
            return new ModelException.Timeout(timeout.toMillis(), cause);
        }
        if (cause instanceof ConnectException) {
            return new ModelException.Unavailable(url, "connection refused", cause);
        }
        if (cause instanceof java.net.UnknownHostException unknownHost) {
            return new ModelException.Unavailable(url,
                    "unknown host '" + unknownHost.getMessage() + "'", cause);
        }
        if (cause instanceof IOException io) {
            return new ModelException.Unavailable(url,
                    io.getMessage() == null ? io.getClass().getSimpleName() : io.getMessage(), cause);
        }
        return new ModelException.Unavailable(url, String.valueOf(cause), cause);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    @Override
    public void close() {
                        client.close();
    }

    private record Attempt(HttpResponse<String> response, Throwable error) {
    }
}
