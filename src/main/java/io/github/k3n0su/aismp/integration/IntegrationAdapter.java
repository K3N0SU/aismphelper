package io.github.k3n0su.aismp.integration;

import java.util.Set;

public interface IntegrationAdapter {

    String pluginName();

    Set<Capability> capabilities();

    String attach();

    void detach();

    boolean isAvailable();

    String unavailableReason();

    default boolean provides(Capability capability) {
        return capabilities().contains(capability) && isAvailable();
    }

    default String describe() {
        return isAvailable()
                ? pluginName() + ": available"
                : pluginName() + ": unavailable (" + unavailableReason() + ")";
    }
}
