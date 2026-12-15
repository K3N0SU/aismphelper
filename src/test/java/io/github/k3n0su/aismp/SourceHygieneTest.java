package io.github.k3n0su.aismp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceHygieneTest {

    private static Path mainSourceRoot() {
        Path current = Path.of("").toAbsolutePath();
        for (int depth = 0; depth < 4 && current != null; depth++) {
            Path candidate = current.resolve("src/main/java");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("could not locate src/main/java from " + Path.of("").toAbsolutePath());
    }

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(mainSourceRoot())) {
            return files.filter(path -> path.toString().endsWith(".java")).toList();
        }
    }

    @Test
    @DisplayName("no source file begins with a byte-order mark")
    void noByteOrderMark() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length >= 3
                    && (bytes[0] & 0xFF) == 0xEF
                    && (bytes[1] & 0xFF) == 0xBB
                    && (bytes[2] & 0xFF) == 0xBF) {
                offenders.add(file.toString());
            }
        }
        assertTrue(offenders.isEmpty(), "these files start with a UTF-8 BOM and will not compile:\n"
                + String.join("\n", offenders));
    }

    @Test
    @DisplayName("no source file contains mojibake from a double-encoded edit")
    void noMojibake() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            for (int i = 0; i < text.length() - 1; i++) {
                char lead = text.charAt(i);
                char next = text.charAt(i + 1);
                if (isMojibakePair(lead, next)) {
                    long line = text.substring(0, i).chars().filter(ch -> ch == '\n').count() + 1;
                    offenders.add(file.getFileName() + ":" + line + " has U+"
                            + String.format("%04X", (int) lead) + " U+"
                            + String.format("%04X", (int) next)
                            + " — UTF-8 was misread as Latin-1 by an encoding-unaware edit");
                    break;
                }
            }
        }
        assertTrue(offenders.isEmpty(), "mojibake found in main sources:\n"
                + String.join("\n", offenders));
    }

    private static boolean isMojibakePair(char lead, char next) {
        boolean leadIsSuspect = lead == 0x00C2 || lead == 0x00C3 || lead == 0x00E2;
        if (!leadIsSuspect) {
            return false;
        }
        return (next >= 0x0080 && next <= 0x00BF)
                || next == 0x20AC || next == 0x201A || next == 0x0192 || next == 0x201E
                || next == 0x2026 || next == 0x2020 || next == 0x2021 || next == 0x02C6
                || next == 0x2030 || next == 0x0160 || next == 0x2039 || next == 0x0152
                || next == 0x2018 || next == 0x2019 || next == 0x201C || next == 0x201D
                || next == 0x2022 || next == 0x2013 || next == 0x2014 || next == 0x02DC
                || next == 0x2122 || next == 0x0161 || next == 0x203A || next == 0x0153;
    }

    @Test
    @DisplayName("no source file contains a tab character")
    void noTabs() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path file : javaFiles()) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.indexOf('\t') >= 0) {
                offenders.add(file.toString());
            }
        }
        assertTrue(offenders.isEmpty(), "tabs found, which breaks alignment across editors:\n"
                + String.join("\n", offenders));
    }

    @Test
    @DisplayName("the source tree is non-trivial, so the checks above are actually running")
    void sourceTreeIsFound() throws IOException {
        assertTrue(javaFiles().size() > 20,
                "expected to find the main source tree, found " + javaFiles().size() + " files");
    }
}
