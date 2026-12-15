package io.github.k3n0su.aismp.ai;

public interface StreamHandler {

    void onToken(String fragment);

    default void onComplete(ChatResponse response) {
    }

    default void onError(Throwable error) {
    }

    static StreamHandler noop() {
        return fragment -> {
        };
    }

    final class Accumulating implements StreamHandler {
        private final StringBuilder buffer = new StringBuilder();
        private final StreamHandler delegate;

        public Accumulating() {
            this(noop());
        }

        public Accumulating(StreamHandler delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onToken(String fragment) {
            synchronized (buffer) {
                buffer.append(fragment);
            }
            delegate.onToken(fragment);
        }

        @Override
        public void onComplete(ChatResponse response) {
            delegate.onComplete(response);
        }

        @Override
        public void onError(Throwable error) {
            delegate.onError(error);
        }

        public String text() {
            synchronized (buffer) {
                return buffer.toString();
            }
        }
    }
}
