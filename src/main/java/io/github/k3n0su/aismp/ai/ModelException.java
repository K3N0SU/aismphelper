package io.github.k3n0su.aismp.ai;

public class ModelException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ModelException(String message) {
        super(message);
    }

    public ModelException(String message, Throwable cause) {
        super(message, cause);
    }

    public boolean isRetryable() {
        return false;
    }

    public String operatorMessage() {
        return getMessage();
    }

    public static class Unavailable extends ModelException {
        private static final long serialVersionUID = 1L;
        private final String baseUrl;

        public Unavailable(String baseUrl, String message, Throwable cause) {
            super("the AI backend at " + baseUrl + " is unreachable: " + message, cause);
            this.baseUrl = baseUrl;
        }

        @Override
        public boolean isRetryable() {
            return true;
        }

        @Override
        public String operatorMessage() {
            return "The AI backend at " + baseUrl + " is not responding. "
                    + "Check that it is running (for Ollama: 'ollama serve').";
        }
    }

    public static class Timeout extends ModelException {
        private static final long serialVersionUID = 1L;
        private final long millis;

        public Timeout(long millis, Throwable cause) {
            super("local AI request timed out after " + millis + "ms", cause);
            this.millis = millis;
        }

        @Override
        public String operatorMessage() {
            return "The AI took longer than " + millis + "ms and was given up on. "
                    + "Either the model is too large for this hardware or the prompt is too long. "
                    + "Consider a smaller model, or raise ai.request-timeout.";
        }
    }

    public static class Protocol extends ModelException {
        private static final long serialVersionUID = 1L;

        public Protocol(String message) {
            super("the AI backend spoke an unexpected protocol: " + message);
        }

        public Protocol(String message, Throwable cause) {
            super("the AI backend spoke an unexpected protocol: " + message, cause);
        }

        @Override
        public String operatorMessage() {
            return "The AI backend returned a response this plugin could not read. "
                    + "Check that ai.backend matches the software actually running at ai.base-url. "
                    + "Details: " + getMessage();
        }
    }

    public static class SchemaRejected extends ModelException {
        private static final long serialVersionUID = 1L;
        private final StructuredOutputDialect dialect;

        public SchemaRejected(StructuredOutputDialect dialect, String message) {
            super("backend rejected structured-output dialect " + dialect.description() + ": " + message);
            this.dialect = dialect;
        }

        public StructuredOutputDialect dialect() {
            return dialect;
        }
    }

    public static class ModelMissing extends ModelException {
        private static final long serialVersionUID = 1L;
        private final String model;
        private final java.util.List<String> available;

        public ModelMissing(String model, java.util.List<String> available) {
            super("model '" + model + "' is not available on the backend");
            this.model = model;
            this.available = java.util.List.copyOf(available);
        }

        public java.util.List<String> available() {
            return available;
        }

        @Override
        public String operatorMessage() {
            StringBuilder sb = new StringBuilder();
            sb.append("The model '").append(model).append("' is not available. ");
            if (available.isEmpty()) {
                sb.append("The backend reports no models at all — pull one first, ")
                        .append("for example: ollama pull qwen2.5:14b-instruct");
            } else {
                sb.append("Available: ").append(String.join(", ",
                        available.size() > 10 ? available.subList(0, 10) : available));
                if (available.size() > 10) {
                    sb.append(", and ").append(available.size() - 10).append(" more");
                }
                sb.append(". Set ai.model to one of these, or pull the one you want.");
            }
            return sb.toString();
        }
    }

    public static class CircuitOpen extends ModelException {
        private static final long serialVersionUID = 1L;
        private final long retryInMillis;

        public CircuitOpen(long retryInMillis) {
            super("circuit breaker is open; not attempting the request for another "
                    + retryInMillis + "ms");
            this.retryInMillis = retryInMillis;
        }

        @Override
        public String operatorMessage() {
            return "The AI backend has failed repeatedly, so requests are paused for "
                    + (retryInMillis / 1000) + "s to avoid hammering it. "
                    + "Fix the backend and it will recover automatically.";
        }
    }

    public static class RateLimited extends ModelException {
        private static final long serialVersionUID = 1L;

        public RateLimited(String message) {
            super(message);
        }

        @Override
        public String operatorMessage() {
            return "Too many AI requests at once. " + getMessage();
        }
    }
}
