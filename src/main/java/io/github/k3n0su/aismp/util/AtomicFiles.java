package io.github.k3n0su.aismp.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class AtomicFiles {

    private static final String TEMP_SUFFIX = ".tmp";
    private static final String BACKUP_SUFFIX = ".bak";
    private static final int REPLACE_ATTEMPTS = 5;
    private static final long REPLACE_RETRY_MILLIS = 60L;

    private AtomicFiles() {
    }

    public static void writeString(Path target, String content) throws IOException {
        writeBytes(target, content.getBytes(StandardCharsets.UTF_8));
    }

    public static void writeBytes(Path target, byte[] content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = target.resolveSibling(target.getFileName() + TEMP_SUFFIX);

        Files.write(temp, content);
        forceToDisk(temp);

        if (Files.exists(target)) {
            Path backup = target.resolveSibling(target.getFileName() + BACKUP_SUFFIX);
            try {
                Files.move(target, backup, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
            }
        }

        promote(temp, target);
    }

    private static void forceToDisk(Path file) throws IOException {
        try (var channel = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.WRITE)) {
            channel.force(true);
        } catch (UnsupportedOperationException ignored) {
        }
    }

    private static void promote(Path temp, Path target) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < REPLACE_ATTEMPTS; attempt++) {
            try {
                Files.move(temp, target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (AtomicMoveNotSupportedException e) {
                try {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                    return;
                } catch (IOException retry) {
                    last = retry;
                }
            } catch (IOException e) {
                last = e;
            }
            sleepQuietly(REPLACE_RETRY_MILLIS);
        }
        throw new IOException("Could not promote " + temp + " to " + target
                + " after " + REPLACE_ATTEMPTS + " attempts", last);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static String readStringOrBackup(Path target) throws IOException {
        if (Files.isRegularFile(target)) {
            try {
                return Files.readString(target, StandardCharsets.UTF_8);
            } catch (IOException primaryFailure) {
                String recovered = tryReadBackup(target);
                if (recovered != null) {
                    return recovered;
                }
                throw primaryFailure;
            }
        }
        return tryReadBackup(target);
    }

    private static String tryReadBackup(Path target) throws IOException {
        Path backup = target.resolveSibling(target.getFileName() + BACKUP_SUFFIX);
        if (Files.isRegularFile(backup)) {
            return Files.readString(backup, StandardCharsets.UTF_8);
        }
        return null;
    }

    public static boolean deleteWithCompanions(Path target) throws IOException {
        boolean existed = Files.deleteIfExists(target);
        Files.deleteIfExists(target.resolveSibling(target.getFileName() + TEMP_SUFFIX));
        Files.deleteIfExists(target.resolveSibling(target.getFileName() + BACKUP_SUFFIX));
        return existed;
    }

    public static String sanitizeComponent(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "_";
        }
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.';
            out.append(allowed ? c : '_');
        }
        String s = out.toString();
        if (s.equals(".") || s.equals("..") || s.chars().allMatch(c -> c == '.')) {
            return "_";
        }
        return s;
    }
}
