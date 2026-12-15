package io.github.k3n0su.aismp.ai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

public final class FakeBackend implements AutoCloseable {

    private final HttpServer server;
    private final Map<String, Function<Request, Response>> handlers = new ConcurrentHashMap<>();
    private final List<Request> received = new CopyOnWriteArrayList<>();
    private final AtomicInteger requestCount = new AtomicInteger();

    public FakeBackend() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "FakeBackend");
            thread.setDaemon(true);
            return thread;
        }));
        this.server.createContext("/", this::dispatch);
        this.server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public FakeBackend on(String path, Function<Request, Response> handler) {
        handlers.put(path, handler);
        return this;
    }

    public FakeBackend onJson(String path, String json) {
        return on(path, request -> Response.json(200, json));
    }

    public FakeBackend onStatus(String path, int status, String body) {
        return on(path, request -> Response.json(status, body));
    }

    public FakeBackend onFlaky(String path, int failures, int failStatus, String successJson) {
        AtomicInteger attempts = new AtomicInteger();
        return on(path, request -> attempts.getAndIncrement() < failures
                ? Response.json(failStatus, "{\"error\":\"transient\"}")
                : Response.json(200, successJson));
    }

    public FakeBackend onLines(String path, String contentType, List<String> lines) {
        return on(path, request -> Response.lines(contentType, lines));
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
        Request request = new Request(
                exchange.getRequestMethod(),
                path,
                new String(bodyBytes, StandardCharsets.UTF_8),
                exchange.getRequestHeaders().entrySet().stream()
                        .collect(java.util.stream.Collectors.toMap(
                                Map.Entry::getKey,
                                entry -> String.join(",", entry.getValue()),
                                (a, b) -> a)));
        received.add(request);
        requestCount.incrementAndGet();

        Function<Request, Response> handler = handlers.get(path);
        Response response = handler == null
                ? Response.json(404, "{\"error\":\"no handler for " + path + "\"}")
                : handler.apply(request);

        if (response.delayMillis > 0) {
            try {
                Thread.sleep(response.delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        exchange.getResponseHeaders().set("Content-Type", response.contentType);
        if (response.lines != null) {
            exchange.sendResponseHeaders(response.status, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                for (String line : response.lines) {
                    out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            }
        } else {
            byte[] payload = response.body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        }
        exchange.close();
    }

    public List<Request> received() {
        return new ArrayList<>(received);
    }

    public Request lastRequestTo(String path) {
        for (int i = received.size() - 1; i >= 0; i--) {
            if (received.get(i).path().equals(path)) {
                return received.get(i);
            }
        }
        return null;
    }

    public int countRequestsTo(String path) {
        return (int) received.stream().filter(request -> request.path().equals(path)).count();
    }

    public int totalRequests() {
        return requestCount.get();
    }

    public void clearHistory() {
        received.clear();
        requestCount.set(0);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    public record Request(String method, String path, String body, Map<String, String> headers) {
    }

    public static final class Response {
        private final int status;
        private final String body;
        private final String contentType;
        private final List<String> lines;
        private final long delayMillis;

        private Response(int status, String body, String contentType, List<String> lines,
                         long delayMillis) {
            this.status = status;
            this.body = body;
            this.contentType = contentType;
            this.lines = lines;
            this.delayMillis = delayMillis;
        }

        public static Response json(int status, String body) {
            return new Response(status, body, "application/json", null, 0);
        }

        public static Response lines(String contentType, List<String> lines) {
            return new Response(200, "", contentType, lines, 0);
        }

        public Response delayed(long millis) {
            return new Response(status, body, contentType, lines, millis);
        }
    }
}
