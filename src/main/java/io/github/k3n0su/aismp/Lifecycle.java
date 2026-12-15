package io.github.k3n0su.aismp;

public interface Lifecycle {

    String name();

    default void start() throws Exception {
    }

    default void stop() throws Exception {
    }
}
