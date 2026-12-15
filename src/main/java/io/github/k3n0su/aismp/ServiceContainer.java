package io.github.k3n0su.aismp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ServiceContainer {

    private final Logger logger;
    private final Map<Class<?>, Object> services = new HashMap<>();
    private final List<Lifecycle> managed = new ArrayList<>();
    private final List<String> startFailures = new ArrayList<>();
    private boolean started;

    public ServiceContainer(Logger logger) {
        this.logger = logger;
    }

    public <T> T register(Class<T> type, T instance) {
        if (started) {
            throw new IllegalStateException("cannot register " + type.getSimpleName() + " after startAll()");
        }
        if (services.containsKey(type)) {
            throw new IllegalStateException("duplicate service registration for " + type.getName());
        }
        services.put(type, instance);
        if (instance instanceof Lifecycle lifecycle) {
            managed.add(lifecycle);
        }
        return instance;
    }

    public <T> T get(Class<T> type) {
        Object found = services.get(type);
        if (found == null) {
            throw new IllegalStateException("no service registered for " + type.getName()
                    + "; check wiring order in AiSmpHelperPlugin#onEnable");
        }
        return type.cast(found);
    }

    public <T> Optional<T> find(Class<T> type) {
        return Optional.ofNullable(services.get(type)).map(type::cast);
    }

    public int startAll() {
        started = true;
        int failures = 0;
        for (Lifecycle service : managed) {
            try {
                service.start();
            } catch (Throwable t) {
                failures++;
                startFailures.add(service.name());
                logger.log(Level.SEVERE,
                        "Service '" + service.name() + "' failed to start; that capability will be unavailable", t);
            }
        }
        return failures;
    }

    public void stopAll() {
        for (int i = managed.size() - 1; i >= 0; i--) {
            Lifecycle service = managed.get(i);
            try {
                service.stop();
            } catch (Throwable t) {
                logger.log(Level.WARNING, "Service '" + service.name() + "' failed to stop cleanly", t);
            }
        }
        managed.clear();
        services.clear();
        started = false;
    }

    public List<String> startFailures() {
        return List.copyOf(startFailures);
    }

    public int managedCount() {
        return managed.size();
    }
}
