package io.github.k3n0su.aismp.diagnostic;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class LogTail {

    private static final int CHUNK_BYTES = 8 * 1024;

    private static final long MAX_SCAN_BYTES = 4L * 1024 * 1024;

    public static final int MAX_LINES = 500;

    private static final Pattern SEVERE = Pattern.compile(
            "\\b(ERROR|SEVERE|FATAL)\\b|Exception|Caused by:|\\bat [a-z]+\\.[A-Za-z0-9_.$]+\\(",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern WARNING = Pattern.compile("\\bWARN(ING)?\\b",
            Pattern.CASE_INSENSITIVE);

    private LogTail() {
    }

    public static List<String> tail(Path file, int lines) {
        int wanted = Math.max(1, Math.min(MAX_LINES, lines));
        if (file == null || !Files.isRegularFile(file)) {
            return List.of();
        }

        List<String> collected = new ArrayList<>(wanted);
        try (RandomAccessFile handle = new RandomAccessFile(file.toFile(), "r")) {
            long length = handle.length();
            if (length == 0) {
                return List.of();
            }

            long position = length;
            long scanned = 0;
            StringBuilder partial = new StringBuilder();

            while (position > 0 && collected.size() < wanted && scanned < MAX_SCAN_BYTES) {
                int size = (int) Math.min(CHUNK_BYTES, position);
                position -= size;
                scanned += size;

                handle.seek(position);
                byte[] buffer = new byte[size];
                handle.readFully(buffer);

                String chunk = new String(buffer, StandardCharsets.UTF_8);
                partial.insert(0, chunk);

                int newline;
                while (collected.size() < wanted
                        && (newline = partial.lastIndexOf("\n")) >= 0) {
                    String line = partial.substring(newline + 1);
                    partial.setLength(newline);
                    if (!line.isBlank()) {
                        collected.add(stripTrailingReturn(line));
                    }
                }
            }

            if (collected.size() < wanted && position == 0 && !partial.isEmpty()
                    && !partial.toString().isBlank()) {
                collected.add(stripTrailingReturn(partial.toString()));
            }
        } catch (IOException e) {
            return List.of();
        }

        Collections.reverse(collected);
        return collected;
    }

    public static List<String> problems(Path file, int lines) {
        int wanted = Math.max(1, Math.min(MAX_LINES, lines));
        List<String> window = tail(file, MAX_LINES);

        List<String> matches = new ArrayList<>();
        for (String line : window) {
            if (isProblem(line)) {
                matches.add(line);
            }
        }
        return matches.size() <= wanted
                ? matches
                : matches.subList(matches.size() - wanted, matches.size());
    }

    public static boolean isProblem(String line) {
        return line != null && (SEVERE.matcher(line).find() || WARNING.matcher(line).find());
    }

    public static boolean isSevere(String line) {
        return line != null && SEVERE.matcher(line).find();
    }

    public static String attributeToPlugin(String line, List<String> knownPlugins) {
        if (line == null || knownPlugins == null) {
            return "";
        }
        String lower = line.toLowerCase(Locale.ROOT);
        for (String plugin : knownPlugins) {
            String needle = plugin.toLowerCase(Locale.ROOT);
            if (lower.contains("[" + needle + "]") || lower.contains("[" + needle + " ")
                    || lower.contains("." + needle + ".")) {
                return plugin;
            }
        }
        return "";
    }

    private static String stripTrailingReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }
}
