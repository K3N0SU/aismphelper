package io.github.k3n0su.aismp.memory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryTest {

    private static MemoryRecord note(String id, MemoryRecord.Kind kind, String subject,
                                     String content) {
        return new MemoryRecord(id, kind, subject, content, "tester",
                1_000L, 1_000L, 0, null);
    }

    @Nested
    @DisplayName("MemoryStore persistence")
    class StoreTests {

        @Test
        @DisplayName("round-trips records through the file")
        void roundTrips(@TempDir Path dir) throws IOException {
            MemoryStore store = new MemoryStore(dir);
            List<MemoryRecord> original = List.of(
                    note("a1", MemoryRecord.Kind.PLAYER_NOTE, "Steve", "Warned about spawn."),
                    note("b2", MemoryRecord.Kind.PREFERENCE, "", "Announce restarts twice."));

            store.save(original);
            List<MemoryRecord> loaded = store.load();

            assertEquals(2, loaded.size());
            assertEquals("Steve", loaded.get(0).subject());
            assertEquals(MemoryRecord.Kind.PLAYER_NOTE, loaded.get(0).kind());
            assertEquals("Announce restarts twice.", loaded.get(1).content());
            assertEquals(MemoryRecord.Kind.PREFERENCE, loaded.get(1).kind());
        }

        @Test
        @DisplayName("round-trips embedding vectors")
        void roundTripsEmbeddings(@TempDir Path dir) throws IOException {
            MemoryStore store = new MemoryStore(dir);
            float[] vector = {0.5f, -0.25f, 0.125f};
            store.save(List.of(note("a1", MemoryRecord.Kind.SERVER_FACT, "", "A fact.")
                    .withEmbedding(vector)));

            MemoryRecord loaded = store.load().get(0);
            assertTrue(loaded.hasEmbedding());
            assertEquals(3, loaded.embedding().length);
            assertEquals(0.5f, loaded.embedding()[0], 1e-6);
            assertEquals(-0.25f, loaded.embedding()[1], 1e-6);
        }

        @Test
        @DisplayName("an empty store loads as empty rather than failing")
        void emptyStoreLoads(@TempDir Path dir) throws IOException {
            assertTrue(new MemoryStore(dir).load().isEmpty());
        }

        @Test
        @DisplayName("skips one malformed record and keeps the rest")
        void skipsMalformedRecords(@TempDir Path dir) throws IOException {
            Files.writeString(dir.resolve("memory.json"), """
                    {"version":1,"memories":[
                      {"id":"good","kind":"PLAYER_NOTE","subject":"Steve","content":"Kept."},
                      {"id":"","content":"no id"},
                      {"id":"blank","content":""},
                      "not even an object",
                      {"id":"good2","kind":"PREFERENCE","content":"Also kept."}
                    ]}
                    """);

            List<MemoryRecord> loaded = new MemoryStore(dir).load();
            assertEquals(2, loaded.size(), "should keep exactly the two usable records");
            assertEquals("Kept.", loaded.get(0).content());
        }

        @Test
        @DisplayName("a partially-written vector is dropped rather than used")
        void dropsCorruptEmbedding(@TempDir Path dir) throws IOException {
            Files.writeString(dir.resolve("memory.json"), """
                    {"version":1,"memories":[
                      {"id":"a","kind":"SERVER_FACT","content":"A fact.",
                       "embedding":[0.5,"broken",0.25]}
                    ]}
                    """);

            MemoryRecord loaded = new MemoryStore(dir).load().get(0);
            assertFalse(loaded.hasEmbedding(), "a corrupt vector must not be used");
            assertEquals("A fact.", loaded.content(), "the memory text should still survive");
        }

        @Test
        @DisplayName("a wholly unreadable file is reported, not silently discarded")
        void unreadableFileThrows(@TempDir Path dir) throws IOException {
            Files.writeString(dir.resolve("memory.json"), "this is not json at all {{{");
            IOException thrown = assertThrows(IOException.class, () -> new MemoryStore(dir).load());
            assertTrue(thrown.getMessage().contains("memory.json"), thrown.getMessage());
        }

        @Test
        @DisplayName("recovers from the backup when the primary is lost")
        void recoversFromBackup(@TempDir Path dir) throws IOException {
            MemoryStore store = new MemoryStore(dir);
            store.save(List.of(note("a", MemoryRecord.Kind.SERVER_FACT, "", "Generation one.")));
            store.save(List.of(note("b", MemoryRecord.Kind.SERVER_FACT, "", "Generation two.")));

            Files.delete(dir.resolve("memory.json"));

            List<MemoryRecord> loaded = store.load();
            assertEquals(1, loaded.size());
            assertEquals("Generation one.", loaded.get(0).content());
        }

        @Test
        @DisplayName("an unknown kind falls back rather than dropping the memory")
        void unknownKindFallsBack(@TempDir Path dir) throws IOException {
            Files.writeString(dir.resolve("memory.json"), """
                    {"memories":[{"id":"a","kind":"SOMETHING_NEW","content":"Still useful."}]}
                    """);
            MemoryRecord loaded = new MemoryStore(dir).load().get(0);
            assertEquals(MemoryRecord.Kind.SERVER_FACT, loaded.kind());
            assertEquals("Still useful.", loaded.content());
        }

        @Test
        @DisplayName("deleteAll removes the file and its companions")
        void deleteAllRemovesEverything(@TempDir Path dir) throws IOException {
            MemoryStore store = new MemoryStore(dir);
            store.save(List.of(note("a", MemoryRecord.Kind.SERVER_FACT, "", "x")));
            store.save(List.of(note("b", MemoryRecord.Kind.SERVER_FACT, "", "y")));

            assertTrue(store.deleteAll());
            assertTrue(store.load().isEmpty());
            assertFalse(Files.exists(dir.resolve("memory.json.bak")));
        }
    }

    @Nested
    @DisplayName("recall")
    class RecallTests {

        private static final List<MemoryRecord> CORPUS = List.of(
                note("1", MemoryRecord.Kind.PLAYER_NOTE, "Steve",
                        "Warned for building too close to spawn."),
                note("2", MemoryRecord.Kind.PLAYER_NOTE, "Alex",
                        "Reported for suspicious mining patterns."),
                note("3", MemoryRecord.Kind.PREFERENCE, "",
                        "Always announce restarts twice before they happen."),
                note("4", MemoryRecord.Kind.SERVER_FACT, "",
                        "The nether hub is at coordinates 0 64 0."),
                note("5", MemoryRecord.Kind.INVESTIGATION, "Griefer",
                        "Confirmed griefing, banned for seven days."));

        @Test
        @DisplayName("an exact subject match outranks everything else")
        void subjectMatchWins() {
            List<MemoryRecord> recalled = MemoryRecaller.recall(
                    CORPUS, "what do we know about Steve", null, 3);

            assertFalse(recalled.isEmpty());
            assertEquals("Steve", recalled.get(0).subject(),
                    "a note about the named player must come first");
        }

        @Test
        @DisplayName("an inflected request matches a differently-inflected memory")
        void stemmingBridgesInflections() {
            List<MemoryRecord> recalled = MemoryRecaller.recall(
                    CORPUS, "should I restart the server now", null, 3);

            assertFalse(recalled.isEmpty(), "a request about 'restart' must reach a memory about 'restarts'");
            assertTrue(recalled.get(0).content().contains("announce restarts"),
                    "expected the restart preference, got: " + recalled.get(0).content());
        }

        @Test
        @DisplayName("recall and tool ranking share one tokeniser, so they cannot drift apart")
        void tokenisationIsShared() {
            Set<String> viaRecaller = MemoryRecaller.tokenize("restarting the lagging servers");
            Set<String> viaShared =
                    io.github.k3n0su.aismp.util.TextTokens.tokenize("restarting the lagging servers");
            assertEquals(viaShared, viaRecaller);
            assertTrue(viaRecaller.contains("restart"), "should stem 'restarting' to 'restart'");
            assertTrue(viaRecaller.contains("lag"), "should stem 'lagging' to 'lag'");
        }

        @Test
        @DisplayName("finds a memory by its content words")
        void findsByContent() {
            List<MemoryRecord> recalled = MemoryRecaller.recall(
                    CORPUS, "where is the nether hub", null, 3);
            assertFalse(recalled.isEmpty());
            assertTrue(recalled.get(0).content().contains("nether hub"));
        }

        @Test
        @DisplayName("returns nothing when nothing is relevant")
        void nothingIrrelevant() {
            assertTrue(MemoryRecaller.recall(
                    CORPUS, "completely unrelated xyzzy topic", null, 5).isEmpty());
        }

        @Test
        @DisplayName("respects the limit")
        void respectsLimit() {
            List<MemoryRecord> recalled = MemoryRecaller.recall(
                    CORPUS, "Steve Alex Griefer restarts nether", null, 2);
            assertTrue(recalled.size() <= 2);
        }

        @Test
        @DisplayName("handles an empty corpus and a zero limit")
        void handlesDegenerateInput() {
            assertTrue(MemoryRecaller.recall(List.of(), "anything", null, 5).isEmpty());
            assertTrue(MemoryRecaller.recall(CORPUS, "Steve", null, 0).isEmpty());
        }

        @Test
        @DisplayName("preferences outweigh incidental facts at equal textual relevance")
        void preferencesOutrankFacts() {
            List<MemoryRecord> pair = List.of(
                    note("p", MemoryRecord.Kind.PREFERENCE, "", "Restarts should be announced."),
                    note("f", MemoryRecord.Kind.SERVER_FACT, "", "Restarts should be announced."));

            List<MemoryRecord> recalled = MemoryRecaller.recall(pair, "restarts announced", null, 2);
            assertEquals(MemoryRecord.Kind.PREFERENCE, recalled.get(0).kind(),
                    "ignoring a preference produces work the operator must correct");
        }

        @Test
        @DisplayName("semantic similarity contributes when vectors are present")
        void semanticContributes() {
            float[] queryVector = {1.0f, 0.0f, 0.0f};
            MemoryRecord aligned = note("a", MemoryRecord.Kind.SERVER_FACT, "", "Aligned memory.")
                    .withEmbedding(new float[]{1.0f, 0.0f, 0.0f});
            MemoryRecord orthogonal = note("b", MemoryRecord.Kind.SERVER_FACT, "", "Other memory.")
                    .withEmbedding(new float[]{0.0f, 1.0f, 0.0f});

            List<MemoryRecord> recalled = MemoryRecaller.recall(
                    List.of(orthogonal, aligned), "no shared words here", queryVector, 2);

            assertFalse(recalled.isEmpty());
            assertEquals("a", recalled.get(0).id(),
                    "the semantically aligned memory should rank first");
        }

        @Test
        @DisplayName("mismatched vector lengths score zero instead of throwing")
        void mismatchedVectorsAreSafe() {
            assertEquals(0.0, MemoryRecaller.cosineSimilarity(
                    new float[]{1, 0}, new float[]{1, 0, 0}));
            assertEquals(0.0, MemoryRecaller.cosineSimilarity(null, new float[]{1}));
            assertEquals(0.0, MemoryRecaller.cosineSimilarity(new float[0], new float[0]));
        }

        @Test
        @DisplayName("cosine similarity is correct for known vectors")
        void cosineIsCorrect() {
            assertEquals(1.0, MemoryRecaller.cosineSimilarity(
                    new float[]{1, 2, 3}, new float[]{1, 2, 3}), 1e-6);
            assertEquals(0.0, MemoryRecaller.cosineSimilarity(
                    new float[]{1, 0}, new float[]{0, 1}), 1e-6);
            assertEquals(0.0, MemoryRecaller.cosineSimilarity(
                    new float[]{0, 0}, new float[]{1, 1}), 1e-6);
        }
    }

    @Nested
    @DisplayName("pruning")
    class PruningTests {

        @Test
        @DisplayName("prunes nothing while under the limit")
        void noPruningUnderLimit() {
            List<MemoryRecord> memories = List.of(
                    note("a", MemoryRecord.Kind.SERVER_FACT, "", "One."),
                    note("b", MemoryRecord.Kind.SERVER_FACT, "", "Two."));
            assertTrue(MemoryRecaller.selectForPruning(memories, 10, 5_000L, 1_000L).isEmpty());
        }

        @Test
        @DisplayName("keeps a frequently-recalled memory over a never-used newer one")
        void usefulnessBeatsAge() {
            MemoryRecord oldButUseful = new MemoryRecord("useful", MemoryRecord.Kind.SERVER_FACT,
                    "", "Recalled constantly.", "t", 0L, 0L, 50, null);
            MemoryRecord newButIgnored = new MemoryRecord("ignored", MemoryRecord.Kind.SERVER_FACT,
                    "", "Never recalled.", "t", 9_000L, 9_000L, 0, null);

            List<MemoryRecord> doomed = MemoryRecaller.selectForPruning(
                    List.of(oldButUseful, newButIgnored), 1, 10_000L, 1_000L);

            assertEquals(1, doomed.size());
            assertEquals("ignored", doomed.get(0).id(),
                    "the never-recalled memory should be the one discarded");
        }

        @Test
        @DisplayName("prunes exactly the excess")
        void prunesExactly() {
            List<MemoryRecord> memories = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                memories.add(note("m" + i, MemoryRecord.Kind.SERVER_FACT, "", "Fact " + i));
            }
            assertEquals(4, MemoryRecaller.selectForPruning(memories, 6, 10_000L, 1_000L).size());
        }

        @Test
        @DisplayName("staleness weighs age, usefulness and kind together")
        void stalenessCombinesFactors() {
            MemoryRecord fresh = new MemoryRecord("f", MemoryRecord.Kind.SERVER_FACT,
                    "", "x", "t", 0L, 10_000L, 0, null);
            MemoryRecord stale = new MemoryRecord("s", MemoryRecord.Kind.SERVER_FACT,
                    "", "x", "t", 0L, 0L, 0, null);

            assertTrue(stale.stalenessScore(10_000L, 1_000L)
                    > fresh.stalenessScore(10_000L, 1_000L));

            MemoryRecord preference = new MemoryRecord("p", MemoryRecord.Kind.PREFERENCE,
                    "", "x", "t", 0L, 0L, 0, null);
            assertTrue(preference.stalenessScore(10_000L, 1_000L)
                    < stale.stalenessScore(10_000L, 1_000L));
        }
    }

    @Nested
    @DisplayName("MemoryRecord")
    class RecordTests {

        @Test
        @DisplayName("prompt lines are labelled by kind and subject")
        void promptLinesAreLabelled() {
            assertTrue(note("a", MemoryRecord.Kind.PLAYER_NOTE, "Steve", "Griefed.")
                    .toPromptLine().startsWith("About Steve:"));
            assertTrue(note("b", MemoryRecord.Kind.PREFERENCE, "", "Be terse.")
                    .toPromptLine().startsWith("Operator preference:"));
            assertTrue(note("c", MemoryRecord.Kind.INVESTIGATION, "Alex", "Cleared.")
                    .toPromptLine().startsWith("Investigation of Alex:"));
        }

        @Test
        @DisplayName("recalled() increments the use count and stamps the time")
        void recalledUpdatesUsage() {
            MemoryRecord recalled = note("a", MemoryRecord.Kind.SERVER_FACT, "", "x")
                    .recalled(50_000L);
            assertEquals(1, recalled.useCount());
            assertEquals(50_000L, recalled.lastUsedEpochMs());
            assertEquals(1_000L, recalled.createdAtEpochMs());
        }

        @Test
        @DisplayName("searchable text includes the subject")
        void searchableTextIncludesSubject() {
            assertEquals("Steve Griefed spawn.",
                    note("a", MemoryRecord.Kind.PLAYER_NOTE, "Steve", "Griefed spawn.")
                            .searchableText());
            assertEquals("A fact.",
                    note("b", MemoryRecord.Kind.SERVER_FACT, "", "A fact.").searchableText());
        }

        @Test
        @DisplayName("kinds parse leniently")
        void kindsParseLeniently() {
            assertEquals(MemoryRecord.Kind.PLAYER_NOTE, MemoryRecord.Kind.parse("player_note"));
            assertEquals(MemoryRecord.Kind.PLAYER_NOTE, MemoryRecord.Kind.parse("PLAYER-NOTE"));
            assertEquals(MemoryRecord.Kind.SERVER_FACT, MemoryRecord.Kind.parse("nonsense"));
            assertEquals(MemoryRecord.Kind.SERVER_FACT, MemoryRecord.Kind.parse(null));
        }
    }
}
