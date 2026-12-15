package io.github.k3n0su.aismp.memory;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.util.AsyncExecutor;
import io.github.k3n0su.aismp.util.Clock;
import io.github.k3n0su.aismp.util.Ids;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class MemoryManager implements Lifecycle {

    private final MemoryStore store;
    private final Supplier<AiConfig> config;
    private final LocalModelConnector connector;
    private final AsyncExecutor io;
    private final Clock clock;
    private final Logger logger;

    private final List<MemoryRecord> memories = new CopyOnWriteArrayList<>();
    private final AtomicBoolean dirty = new AtomicBoolean();

    public MemoryManager(Path dataFolder, Supplier<AiConfig> config, LocalModelConnector connector,
                         AsyncExecutor io, Clock clock, Logger logger) {
        this.store = new MemoryStore(dataFolder);
        this.config = config;
        this.connector = connector;
        this.io = io;
        this.clock = clock;
        this.logger = logger;
    }

    @Override
    public String name() {
        return "MemoryManager";
    }

    @Override
    public void start() {
        if (!config.get().memory().enabled()) {
            logger.info("Long-term memory is disabled in configuration.");
            return;
        }
        try {
            List<MemoryRecord> loaded = store.load();
            memories.addAll(loaded);
            logger.info("Loaded " + loaded.size() + " memories"
                    + (loaded.isEmpty() ? "." : ", " + countWithEmbeddings() + " with embeddings."));
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Could not load memory.json; memory will be read-only this session "
                    + "to avoid overwriting it. Move the file aside to start fresh.", e);
            readOnly = true;
        }
    }

    private volatile boolean readOnly;

    @Override
    public void stop() {
        if (dirty.get() && !readOnly) {
            try {
                store.save(new ArrayList<>(memories));
                logger.info("Saved " + memories.size() + " memories.");
            } catch (IOException e) {
                logger.log(Level.WARNING, "Could not save memories on shutdown", e);
            }
        }
    }

    public String remember(MemoryRecord.Kind kind, String subject, String content, String author) {
        AiConfig cfg = config.get();
        if (!cfg.memory().enabled()) {
            return "";
        }

        Optional<MemoryRecord> existing = findSimilar(kind, subject, content);
        String id = existing.map(MemoryRecord::id).orElseGet(Ids::requestId);
        existing.ifPresent(memories::remove);

        MemoryRecord record = new MemoryRecord(id, kind, subject, content, author,
                existing.map(MemoryRecord::createdAtEpochMs).orElse(clock.epochMillis()),
                clock.epochMillis(),
                existing.map(MemoryRecord::useCount).orElse(0),
                null);
        memories.add(record);
        dirty.set(true);

        pruneIfNeeded(cfg);
        scheduleSave();
        embedInBackground(record, cfg);
        return id;
    }

    private Optional<MemoryRecord> findSimilar(MemoryRecord.Kind kind, String subject, String content) {
        for (MemoryRecord memory : memories) {
            if (memory.kind() != kind) {
                continue;
            }
            boolean sameSubject = memory.subject().equalsIgnoreCase(subject);
            if (sameSubject && (kind == MemoryRecord.Kind.PREFERENCE
                    || memory.content().equalsIgnoreCase(content))) {
                return Optional.of(memory);
            }
        }
        return Optional.empty();
    }

    public List<String> recall(String request) {
        AiConfig cfg = config.get();
        if (!cfg.memory().enabled() || memories.isEmpty()) {
            return List.of();
        }

        List<MemoryRecord> selected = MemoryRecaller.recall(
                new ArrayList<>(memories), request, null, cfg.memory().recallLimit());

        if (!selected.isEmpty()) {
            long now = clock.epochMillis();
            for (MemoryRecord memory : selected) {
                memories.remove(memory);
                memories.add(memory.recalled(now));
            }
            dirty.set(true);
        }

        List<String> lines = new ArrayList<>(selected.size());
        for (MemoryRecord memory : selected) {
            lines.add(memory.toPromptLine());
        }
        return lines;
    }

    public List<MemoryRecord> all() {
        List<MemoryRecord> copy = new ArrayList<>(memories);
        copy.sort(Comparator.comparingLong(MemoryRecord::createdAtEpochMs).reversed());
        return copy;
    }

    public List<MemoryRecord> about(String subject) {
        List<MemoryRecord> out = new ArrayList<>();
        for (MemoryRecord memory : memories) {
            if (memory.subject().equalsIgnoreCase(subject)) {
                out.add(memory);
            }
        }
        return out;
    }

    public int forget(String subject) {
        List<MemoryRecord> doomed = about(subject);
        memories.removeAll(doomed);
        if (!doomed.isEmpty()) {
            dirty.set(true);
            scheduleSave();
        }
        return doomed.size();
    }

    public boolean forgetById(String id) {
        Optional<MemoryRecord> found = memories.stream()
                .filter(memory -> memory.id().equalsIgnoreCase(id))
                .findFirst();
        found.ifPresent(memory -> {
            memories.remove(memory);
            dirty.set(true);
            scheduleSave();
        });
        return found.isPresent();
    }

    public int size() {
        return memories.size();
    }

    public int countWithEmbeddings() {
        return (int) memories.stream().filter(MemoryRecord::hasEmbedding).count();
    }

    public Map<MemoryRecord.Kind, Integer> countByKind() {
        return MemoryRecaller.countByKind(new ArrayList<>(memories));
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    private void pruneIfNeeded(AiConfig cfg) {
        List<MemoryRecord> doomed = MemoryRecaller.selectForPruning(
                new ArrayList<>(memories), cfg.memory().maxRecords(),
                clock.epochMillis(), cfg.memory().consolidateAfter().toMillis());
        if (!doomed.isEmpty()) {
            memories.removeAll(doomed);
            logger.fine("Pruned " + doomed.size() + " stale memories.");
        }
    }

    private void scheduleSave() {
        if (readOnly || !dirty.get()) {
            return;
        }
        io.execute(() -> {
            if (!dirty.compareAndSet(true, false)) {
                return;
            }
            try {
                store.save(new ArrayList<>(memories));
            } catch (IOException e) {
                dirty.set(true);
                logger.log(Level.WARNING, "Could not save memories", e);
            }
        });
    }

    private void embedInBackground(MemoryRecord record, AiConfig cfg) {
        if (!cfg.backend().embeddingsEnabled()) {
            return;
        }
        CompletableFuture.runAsync(() ->
                connector.embed(List.of(record.searchableText()), cfg.backend().embeddingModel())
                        .thenAccept(vectors -> {
                            if (vectors.isEmpty()) {
                                return;
                            }
                            if (memories.remove(record)) {
                                memories.add(record.withEmbedding(vectors.get(0)));
                                dirty.set(true);
                                scheduleSave();
                            }
                        })
                        .exceptionally(error -> {
                            logger.fine("Could not embed a memory; it will be recalled by keyword only: "
                                    + error.getMessage());
                            return null;
                        }), io);
    }
}
