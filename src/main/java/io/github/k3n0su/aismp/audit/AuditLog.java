package io.github.k3n0su.aismp.audit;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.util.Clock;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AuditLog implements Lifecycle {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    private static final AuditEvent POISON = new AuditEvent(
            0L, "", AuditEvent.Outcome.SUCCESS, "", null, "", "", "",
            List.of(), "", null, java.time.Duration.ZERO, 0, -1);

    private final Path dataFolder;
    private final Logger logger;
    private final Clock clock;
    private final Supplier<AiConfig> configSupplier;

    private final BlockingQueue<AuditEvent> queue = new ArrayBlockingQueue<>(2048);
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    private volatile Thread writerThread;
    private volatile boolean running;
    private Redactor redactor;

    public AuditLog(Path dataFolder, Logger logger, Clock clock, Supplier<AiConfig> configSupplier) {
        this.dataFolder = dataFolder;
        this.logger = logger;
        this.clock = clock;
        this.configSupplier = configSupplier;
    }

    @Override
    public String name() {
        return "AuditLog";
    }

    @Override
    public void start() throws IOException {
        AiConfig.Logging cfg = configSupplier.get().logging();
        this.redactor = new Redactor(cfg.redactIps());
        Files.createDirectories(dataFolder);

        this.running = true;
        Thread t = new Thread(this::drainLoop, "AiSMPHelper-Audit");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        this.writerThread = t;
        t.start();
    }

    @Override
    public void stop() {
        running = false;
        queue.offer(POISON);
        Thread t = writerThread;
        if (t != null) {
            try {
                t.join(2000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        writerThread = null;
    }

    public void record(AuditEvent event) {
        AiConfig.Logging cfg = configSupplier.get().logging();

        if (cfg.logToConsole()) {
            echoToConsole(event);
        }
        if (!cfg.logToFile()) {
            return;
        }
        if (!queue.offer(event)) {
            long total = dropped.incrementAndGet();
            if (total == 1 || total % 100 == 0) {
                logger.warning("Audit log queue is full; dropped " + total
                        + " entries so far. The disk may be slow or full.");
            }
        }
    }

    private void echoToConsole(AuditEvent e) {
        String summary = "[AI] " + e.outcome() + " " + e.actor()
                + " (" + e.duration().toMillis() + "ms"
                + (e.modelCalls() > 0 ? ", " + e.modelCalls() + " model call(s)" : "")
                + "): " + redactor.scrub(e.request());
        if (e.outcome().isNoteworthy()) {
            logger.warning(summary + (e.error() != null ? " — " + redactor.scrub(e.error()) : ""));
        } else {
            logger.info(summary);
        }
    }

    private void drainLoop() {
        List<AuditEvent> batch = new ArrayList<>(64);
        while (running || !queue.isEmpty()) {
            try {
                AuditEvent first = queue.poll(250L, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                if (first == POISON) {
                    if (!running) {
                        break;
                    }
                    continue;
                }
                batch.add(first);
                queue.drainTo(batch, 63);
                batch.removeIf(e -> e == POISON);
                if (!batch.isEmpty()) {
                    writeBatch(batch);
                }
                batch.clear();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                logger.log(Level.WARNING, "Audit log write failed", t);
                batch.clear();
            }
        }
        try {
            batch.clear();
            queue.drainTo(batch);
            batch.removeIf(e -> e == POISON);
            if (!batch.isEmpty()) {
                writeBatch(batch);
            }
        } catch (Throwable t) {
            logger.log(Level.WARNING, "Final audit log flush failed", t);
        }
    }

    private void writeBatch(List<AuditEvent> batch) throws IOException {
        AiConfig.Logging cfg = configSupplier.get().logging();
        Path file = dataFolder.resolve(cfg.fileName());
        rotateIfNeeded(file, cfg);

        StringBuilder out = new StringBuilder(batch.size() * 256);
        for (AuditEvent e : batch) {
            out.append(format(e, cfg)).append(System.lineSeparator());
        }
        try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            w.write(out.toString());
        }
        written.addAndGet(batch.size());
    }

    private String format(AuditEvent e, AiConfig.Logging cfg) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(TIMESTAMP.format(Instant.ofEpochMilli(e.timestampEpochMs())))
                .append(" | ").append(e.requestId())
                .append(" | ").append(e.outcome())
                .append(" | ").append(redactor.scrub(e.actor()))
                .append(" | tier=").append(e.tier())
                .append(" | ").append(e.duration().toMillis()).append("ms");

        if (e.modelCalls() > 0) {
            sb.append(" | calls=").append(e.modelCalls());
        }
        if (e.promptTokens() >= 0) {
            sb.append(" | tokens=").append(e.promptTokens());
        }
        sb.append(" | request=\"").append(redactor.scrub(e.request())).append('"');

        if (!e.reasoning().isEmpty()) {
            sb.append(" | reasoning=\"").append(redactor.scrub(e.reasoning())).append('"');
        }
        if (!e.commands().isEmpty()) {
            sb.append(" | executed=[");
            for (int i = 0; i < e.commands().size(); i++) {
                if (i > 0) {
                    sb.append("; ");
                }
                sb.append(redactor.scrub(e.commands().get(i)));
            }
            sb.append(']');
        }
        if (!e.result().isEmpty()) {
            sb.append(" | result=\"").append(redactor.scrub(e.result())).append('"');
        }
        if (e.error() != null) {
            sb.append(" | error=\"").append(redactor.scrub(e.error())).append('"');
        }
        if (cfg.logPrompts() && e.promptTokens() >= 0) {
            sb.append(" | prompt-logging=on");
        }
        return sb.toString();
    }

    private void rotateIfNeeded(Path file, AiConfig.Logging cfg) {
        try {
            if (!Files.exists(file) || Files.size(file) < cfg.maxFileSizeMb() * 1024L * 1024L) {
                return;
            }
            if (cfg.keepFiles() <= 0) {
                Files.deleteIfExists(file);
                return;
            }
            Path oldest = file.resolveSibling(file.getFileName() + "." + cfg.keepFiles());
            Files.deleteIfExists(oldest);
            for (int i = cfg.keepFiles() - 1; i >= 1; i--) {
                Path from = file.resolveSibling(file.getFileName() + "." + i);
                Path to = file.resolveSibling(file.getFileName() + "." + (i + 1));
                if (Files.exists(from)) {
                    Files.move(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.move(file, file.resolveSibling(file.getFileName() + ".1"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            logger.log(Level.WARNING, "Audit log rotation failed; continuing to append", e);
        }
    }

    public long written() {
        return written.get();
    }

    public long dropped() {
        return dropped.get();
    }

    public int queueDepth() {
        return queue.size();
    }

    public void refreshRedactor() {
        this.redactor = new Redactor(configSupplier.get().logging().redactIps());
    }

    public long now() {
        return clock.epochMillis();
    }
}
