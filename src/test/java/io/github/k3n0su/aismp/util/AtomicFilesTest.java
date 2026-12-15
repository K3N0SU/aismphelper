package io.github.k3n0su.aismp.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AtomicFilesTest {

    @Test
    @DisplayName("writes and reads back UTF-8 content, creating parent directories")
    void writesAndReads(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("nested/deeper/data.json");
        AtomicFiles.writeString(target, "{\"hello\":\"wörld ✓\"}");

        assertTrue(Files.isRegularFile(target));
        assertEquals("{\"hello\":\"wörld ✓\"}", AtomicFiles.readStringOrBackup(target));
    }

    @Test
    @DisplayName("leaves no temp file behind on success")
    void cleansUpTempFile(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("data.json");
        AtomicFiles.writeString(target, "first");
        assertFalse(Files.exists(dir.resolve("data.json.tmp")));
    }

    @Test
    @DisplayName("retains the previous contents as a .bak on overwrite")
    void keepsBackup(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("data.json");
        AtomicFiles.writeString(target, "generation-1");
        AtomicFiles.writeString(target, "generation-2");

        assertEquals("generation-2", Files.readString(target, StandardCharsets.UTF_8));
        assertEquals("generation-1",
                Files.readString(dir.resolve("data.json.bak"), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("recovers from the backup when the primary file is missing")
    void recoversFromBackupWhenPrimaryMissing(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("data.json");
        AtomicFiles.writeString(target, "generation-1");
        AtomicFiles.writeString(target, "generation-2");

        Files.delete(target);

        assertEquals("generation-1", AtomicFiles.readStringOrBackup(target));
    }

    @Test
    @DisplayName("returns null when neither the file nor its backup exists")
    void nullWhenNothingExists(@TempDir Path dir) throws IOException {
        assertNull(AtomicFiles.readStringOrBackup(dir.resolve("never-written.json")));
    }

    @Test
    @DisplayName("overwriting repeatedly never yields a truncated primary")
    void repeatedOverwriteStaysIntact(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("data.json");
        for (int i = 0; i < 50; i++) {
            AtomicFiles.writeString(target, "payload-" + i);
            assertEquals("payload-" + i, AtomicFiles.readStringOrBackup(target));
        }
    }

    @Test
    @DisplayName("deleteWithCompanions removes the primary, temp and backup")
    void deleteRemovesCompanions(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("data.json");
        AtomicFiles.writeString(target, "one");
        AtomicFiles.writeString(target, "two");
        Files.writeString(dir.resolve("data.json.tmp"), "leftover");

        assertTrue(AtomicFiles.deleteWithCompanions(target));
        assertFalse(Files.exists(target));
        assertFalse(Files.exists(dir.resolve("data.json.bak")));
        assertFalse(Files.exists(dir.resolve("data.json.tmp")));
        assertNull(AtomicFiles.readStringOrBackup(target));
    }

    @Test
    @DisplayName("deleteWithCompanions reports false when there was nothing to delete")
    void deleteReportsAbsence(@TempDir Path dir) throws IOException {
        assertFalse(AtomicFiles.deleteWithCompanions(dir.resolve("absent.json")));
    }

    @Test
    @DisplayName("sanitizeComponent neutralises path traversal and separators")
    void sanitizeBlocksTraversal() {
        assertEquals("_.._.._etc_passwd", AtomicFiles.sanitizeComponent("/../../etc/passwd"));
        assertEquals("_", AtomicFiles.sanitizeComponent(".."));
        assertEquals("_", AtomicFiles.sanitizeComponent("."));
        assertEquals("_", AtomicFiles.sanitizeComponent("..."));
        assertEquals("_", AtomicFiles.sanitizeComponent(""));
        assertEquals("_", AtomicFiles.sanitizeComponent(null));
        assertEquals("C__Windows_system32", AtomicFiles.sanitizeComponent("C:\\Windows\\system32"));
    }

    @Test
    @DisplayName("sanitizeComponent preserves legitimate names unchanged")
    void sanitizePreservesValidNames() {
        assertEquals("Notch", AtomicFiles.sanitizeComponent("Notch"));
        assertEquals("player_1-test.json", AtomicFiles.sanitizeComponent("player_1-test.json"));
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5",
                AtomicFiles.sanitizeComponent("069a79f4-44e9-4726-a5be-fca90e38aaf5"));
    }

    @Test
    @DisplayName("a sanitized component cannot escape its parent directory")
    void sanitizedComponentStaysInside(@TempDir Path dir) {
        String hostile = "../../../../../../Windows/System32/config";
        Path resolved = dir.resolve(AtomicFiles.sanitizeComponent(hostile)).normalize();
        assertTrue(resolved.startsWith(dir.normalize()),
                "sanitized component escaped its parent: " + resolved);
    }
}
