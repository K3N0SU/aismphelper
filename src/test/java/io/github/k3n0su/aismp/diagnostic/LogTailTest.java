package io.github.k3n0su.aismp.diagnostic;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogTailTest {

    @TempDir
    Path directory;

    private Path write(String content) throws IOException {
        Path file = directory.resolve("latest.log");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private Path writeLines(int count, String prefix) throws IOException {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            out.append(prefix).append(i).append('\n');
        }
        return write(out.toString());
    }

    @Nested
    @DisplayName("reading the tail")
    class Reading {

        @Test
        @DisplayName("returns the last lines in chronological order")
        void returnsLastLinesOldestFirst() throws IOException {
            Path log = writeLines(100, "line ");

            List<String> tail = LogTail.tail(log, 3);

            assertEquals(List.of("line 98", "line 99", "line 100"), tail);
        }

        @Test
        @DisplayName("asking for more lines than exist returns everything, including the first line")
        void wholeFileWhenSmaller() throws IOException {
            Path log = writeLines(4, "line ");

            List<String> tail = LogTail.tail(log, 50);

            assertEquals(List.of("line 1", "line 2", "line 3", "line 4"), tail);
        }

        @Test
        @DisplayName("blank lines are skipped rather than padding the result")
        void blankLinesSkipped() throws IOException {
            Path log = write("first\n\n\n\nsecond\n\nthird\n");

            assertEquals(List.of("first", "second", "third"), LogTail.tail(log, 10));
        }
    }

    @Nested
    @DisplayName("boundaries")
    class Boundaries {

        @Test
        @DisplayName("a file spanning several internal chunks is stitched together in the right order")
        void fileLargerThanOneChunk() throws IOException {
            List<String> expected = new ArrayList<>();
            StringBuilder out = new StringBuilder();
            for (int i = 1; i <= 2000; i++) {
                String line = "2026-07-27 12:00:00 [Server thread/INFO]: padded log line number " + i;
                out.append(line).append('\n');
                expected.add(line);
            }
            Path log = write(out.toString());
            assertTrue(Files.size(log) > 8 * 1024 * 4, "the fixture must span several chunks");

            List<String> tail = LogTail.tail(log, 300);

            assertEquals(300, tail.size());
            assertEquals(expected.subList(1700, 2000), tail);
        }

        @Test
        @DisplayName("a final line with no trailing newline is still returned")
        void noTrailingNewline() throws IOException {
            Path log = write("first\nsecond\nthird without newline");

            assertEquals(List.of("first", "second", "third without newline"), LogTail.tail(log, 10));
        }

        @Test
        @DisplayName("Windows line endings do not leave a carriage return on every line")
        void windowsLineEndings() throws IOException {
            Path log = write("first\r\nsecond\r\nthird\r\n");

            List<String> tail = LogTail.tail(log, 10);

            assertEquals(List.of("first", "second", "third"), tail);
            assertTrue(tail.stream().noneMatch(line -> line.contains("\r")),
                    "a stray carriage return would corrupt every line on a Windows server");
        }

        @Test
        @DisplayName("an empty, absent or directory path returns nothing rather than throwing")
        void degradesQuietly() throws IOException {
            assertEquals(List.of(), LogTail.tail(write(""), 10));
            assertEquals(List.of(), LogTail.tail(directory.resolve("nope.log"), 10));
            assertEquals(List.of(), LogTail.tail(directory, 10));
            assertEquals(List.of(), LogTail.tail(null, 10));
        }

        @Test
        @DisplayName("a line count of zero or negative is clamped rather than returning nothing")
        void lineCountClamped() throws IOException {
            Path log = writeLines(10, "line ");

            assertEquals(1, LogTail.tail(log, 0).size());
            assertEquals(1, LogTail.tail(log, -5).size());
            assertTrue(LogTail.tail(log, 100_000).size() <= LogTail.MAX_LINES,
                    "an absurd request must be capped so it cannot exhaust memory");
        }
    }

    @Nested
    @DisplayName("finding problems")
    class Problems {

        @Test
        @DisplayName("errors, warnings and stack frames are recognised; ordinary lines are not")
        void classification() {
            assertTrue(LogTail.isProblem("[12:00:00 ERROR]: something broke"));
            assertTrue(LogTail.isProblem("[12:00:00 WARN]: something is odd"));
            assertTrue(LogTail.isProblem("java.lang.NullPointerException: null"));
            assertTrue(LogTail.isProblem("Caused by: java.io.IOException"));
            assertTrue(LogTail.isProblem("\tat org.bukkit.plugin.JavaPlugin.onEnable(JavaPlugin.java:1)"));

            assertFalse(LogTail.isProblem("[12:00:00 INFO]: Steve joined the game"));
            assertFalse(LogTail.isProblem("[12:00:00 INFO]: Done (3.201s)! For help, type \"help\""));
            assertFalse(LogTail.isProblem(null));
        }

        @Test
        @DisplayName("an error is distinguished from a mere warning")
        void severityIsDistinguished() {
            assertTrue(LogTail.isSevere("[12:00:00 ERROR]: something broke"));
            assertFalse(LogTail.isSevere("[12:00:00 WARN]: something is odd"));
        }

        @Test
        @DisplayName("problems are extracted from a log that is mostly routine")
        void extractsFromMostlyRoutineLog() throws IOException {
            StringBuilder out = new StringBuilder();
            for (int i = 1; i <= 60; i++) {
                out.append("[12:00:00 INFO]: Player").append(i).append(" joined the game\n");
            }
            out.append("[12:01:00 ERROR]: Could not pass event PlayerJoinEvent to SomePlugin\n");
            for (int i = 1; i <= 30; i++) {
                out.append("[12:02:00 INFO]: routine line ").append(i).append('\n');
            }
            Path log = write(out.toString());

            List<String> problems = LogTail.problems(log, 10);

            assertEquals(1, problems.size());
            assertTrue(problems.get(0).contains("Could not pass event"));
        }

        @Test
        @DisplayName("a healthy log yields no problems")
        void healthyLog() throws IOException {
            Path log = write("[12:00:00 INFO]: Done (2.0s)!\n[12:00:01 INFO]: Steve joined\n");
            assertEquals(List.of(), LogTail.problems(log, 10));
        }
    }

    @Nested
    @DisplayName("attributing a line to a plugin")
    class Attribution {

        private static final List<String> PLUGINS = List.of("EssentialsX", "WorldGuard", "LuckPerms");

        @Test
        @DisplayName("a bracketed logger tag identifies the plugin")
        void loggerTag() {
            assertEquals("WorldGuard",
                    LogTail.attributeToPlugin("[12:00:00 WARN] [WorldGuard]: region failed", PLUGINS));
        }

        @Test
        @DisplayName("a package name in a stack frame identifies the plugin")
        void stackFrame() {
            assertEquals("LuckPerms", LogTail.attributeToPlugin(
                    "\tat net.luckperms.api.Something.run(Something.java:12)", PLUGINS));
        }

        @Test
        @DisplayName("an unattributable line returns empty rather than guessing")
        void noFalseAttribution() {
            assertEquals("", LogTail.attributeToPlugin(
                    "\tat org.bukkit.craftbukkit.CraftServer.dispatch(CraftServer.java:1)", PLUGINS));
            assertEquals("", LogTail.attributeToPlugin("[12:00:00 INFO]: Steve joined", PLUGINS));
            assertEquals("", LogTail.attributeToPlugin(null, PLUGINS));
            assertEquals("", LogTail.attributeToPlugin("anything", null));
        }
    }
}
