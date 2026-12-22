package com.freemaf.agent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S2 chunk 1 step 2.1.3 contract tests. Scratch roots live under agent/cache/_ and are removed. */
class QwenProfilePoolTest {

    private Path scratch;

    @BeforeEach
    void makeScratch() throws IOException {
        scratch = Path.of("agent/cache/_", "s213pool-" + System.nanoTime());
        Files.createDirectories(scratch);
    }

    @AfterEach
    void dropScratch() throws IOException {
        if (scratch == null || !Files.exists(scratch)) return;
        try (var walk = Files.walk(scratch)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static List<String> nicknames(QwenProfilePool pool) {
        List<String> out = new ArrayList<>();
        for (QwenProfilePool.QwenAccount account : pool.accounts()) out.add(account.nickname());
        return out;
    }

    @Test
    void runtimeTopologyConstantsAreFrozen() {
        assertEquals(9301, AgentConstants.EXECUTOR_PORT);
        assertEquals(9302, AgentConstants.REVIEWER_PORT);
        assertEquals(9303, AgentConstants.ADD_PROFILE_PORT);
        assertEquals("agent/cache/qwen-profiles", AgentConstants.PROFILE_STORE_DIR);
        assertEquals("agent/cache/qwen-profiles/pool.json", AgentConstants.POOL_STATE_FILE);
        assertEquals(300000L, AgentConstants.ADD_PROFILE_LOGIN_WAIT_MS);
        assertEquals(500L, AgentConstants.ADD_PROFILE_POLL_MS);
    }

    @Test
    void emptyPoolLoadsEmpty() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertTrue(pool.isEmpty());
        assertEquals(0, pool.accounts().size());
        assertEquals(0, pool.currentIndex());
        assertNull(pool.current());
        assertNull(pool.nextAccount());
    }

    @Test
    void saveLoadRoundTripPreservesEveryField() {
        QwenProfilePool first = new QwenProfilePool(scratch);
        first.load();
        assertTrue(first.insertAsNext("Nineteen", "profile-01"));
        assertTrue(first.insertAsNext("Twenty", "profile-02"));
        first.setExecutorGenerations("Nineteen", 7);
        first.setReviewerGenerations("Twenty", 11);
        first.setClosedAt("Twenty", 1767000000000L);
        first.save();
        QwenProfilePool second = new QwenProfilePool(scratch);
        second.load();
        assertEquals(2, second.accounts().size());
        QwenProfilePool.QwenAccount one = second.accounts().get(0);
        assertEquals("Nineteen", one.nickname());
        assertEquals("profile-01", one.dirName());
        assertEquals(7, one.executorGenerations());
        assertEquals(0, one.reviewerGenerations());
        assertEquals(0L, one.closedAtMs());
        QwenProfilePool.QwenAccount two = second.accounts().get(1);
        assertEquals("Twenty", two.nickname());
        assertEquals("profile-02", two.dirName());
        assertEquals(11, two.reviewerGenerations());
        assertEquals(1767000000000L, two.closedAtMs());
        assertEquals(first.currentIndex(), second.currentIndex());
    }

    @Test
    void insertAsNextPlacesEntryDirectlyAfterCurrent() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("A", "profile-01");
        pool.insertAsNext("B", "profile-02");
        pool.insertAsNext("C", "profile-03");
        assertEquals(List.of("A", "C", "B"), nicknames(pool));
        pool.advance();
        assertEquals(1, pool.currentIndex());
        pool.insertAsNext("D", "profile-04");
        assertEquals(List.of("A", "C", "D", "B"), nicknames(pool));
        assertEquals(1, pool.currentIndex());
        assertEquals("C", pool.current().nickname());
        assertEquals("D", pool.nextAccount().nickname());
    }

    @Test
    void duplicateNicknameIsRejected() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertTrue(pool.insertAsNext("Nineteen", "profile-01"));
        assertFalse(pool.insertAsNext("Nineteen", "profile-02"));
        assertFalse(pool.insertAsNext("  ", "profile-03"));
        assertEquals(1, pool.accounts().size());
        assertEquals("profile-01", pool.accounts().get(0).dirName());
    }

    @Test
    void nextIndexWrapsSequentially() {
        assertEquals(-1, QwenProfilePool.nextIndex(0, 0));
        assertEquals(0, QwenProfilePool.nextIndex(0, 1));
        assertEquals(1, QwenProfilePool.nextIndex(0, 2));
        assertEquals(0, QwenProfilePool.nextIndex(1, 2));
        assertEquals(2, QwenProfilePool.nextIndex(1, 3));
        assertEquals(0, QwenProfilePool.nextIndex(2, 3));
    }

    @Test
    void advanceWrapsAroundThePoolAndPersists() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("A", "profile-01");
        pool.insertAsNext("B", "profile-02");
        pool.advance();
        assertEquals(1, pool.currentIndex());
        QwenProfilePool second = new QwenProfilePool(scratch);
        second.load();
        assertEquals(1, second.currentIndex());
        second.advance();
        assertEquals(0, second.currentIndex());
        QwenProfilePool third = new QwenProfilePool(scratch);
        third.load();
        assertEquals(0, third.currentIndex());
    }

    @Test
    void dirNamingIsMonotonicAndNicknameIndependent() {
        assertEquals("profile-01", QwenProfilePool.nextDirName(List.of()));
        assertEquals("profile-02", QwenProfilePool.nextDirName(List.of("profile-01")));
        assertEquals("profile-08", QwenProfilePool.nextDirName(List.of("profile-01", "profile-07")));
        assertEquals("profile-03", QwenProfilePool.nextDirName(List.of("profile-02", "Nineteen")));
    }

    @Test
    void createEmptyProfileDirCreatesRealFolder() throws IOException {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        Path first = pool.createEmptyProfileDir();
        assertTrue(Files.isDirectory(first), "framework must create the folder itself");
        assertEquals("profile-01", first.getFileName().toString());
        try (var listing = Files.list(first)) {
            assertEquals(0L, listing.count(), "new profile folder must be empty");
        }
        assertTrue(pool.insertAsNext("Nineteen", first.getFileName().toString()));
        assertEquals(first, pool.profileDir(pool.accounts().get(0)));
        Path second = pool.createEmptyProfileDir();
        assertEquals("profile-02", second.getFileName().toString());
        assertTrue(Files.isDirectory(second));
    }

    @Test
    void counterAndTimestampMutationsPersistImmediately() {
        QwenProfilePool first = new QwenProfilePool(scratch);
        first.load();
        first.insertAsNext("Nineteen", "profile-01");
        first.setExecutorGenerations("Nineteen", 30);
        first.setReviewerGenerations("Nineteen", 12);
        first.setClosedAt("Nineteen", 1767111111111L);
        QwenProfilePool second = new QwenProfilePool(scratch);
        second.load();
        assertEquals(30, second.accounts().get(0).executorGenerations());
        assertEquals(12, second.accounts().get(0).reviewerGenerations());
        assertEquals(1767111111111L, second.accounts().get(0).closedAtMs());
    }

    @Test
    void canStartPipelineRequiresTwoAccounts() {
        assertFalse(QwenProfilePool.canStartPipeline(0));
        assertFalse(QwenProfilePool.canStartPipeline(1));
        assertTrue(QwenProfilePool.canStartPipeline(2));
        assertTrue(QwenProfilePool.canStartPipeline(5));
    }

    @Test
    void reviewerIndexNeverEqualsExecutorIndex() {
        assertEquals(-1, QwenProfilePool.reviewerIndex(0, 0));
        assertEquals(-1, QwenProfilePool.reviewerIndex(0, 1));
        for (int size = 2; size <= 8; size++) {
            for (int cur = 0; cur < size; cur++) {
                int rev = QwenProfilePool.reviewerIndex(cur, size);
                assertTrue(rev >= 0 && rev < size, "reviewer index must be in range");
                assertNotEquals(cur, rev, "reviewer must differ from executor");
            }
        }
    }

    @Test
    void currentAndNextAccountDifferOnTwoAccountPool() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("Nineteen", "profile-01");
        pool.insertAsNext("Twenty", "profile-02");
        assertEquals("Nineteen", pool.current().nickname());
        assertEquals("Twenty", pool.nextAccount().nickname());
        assertNotEquals(pool.profileDir(pool.current()), pool.profileDir(pool.nextAccount()));
    }

    @Test
    void accountsListIsUnmodifiable() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("Nineteen", "profile-01");
        assertThrows(UnsupportedOperationException.class,
                () -> pool.accounts().add(new QwenProfilePool.QwenAccount("X", "profile-09", 0, 0, 0L)));
    }

    @Test
    void reconcileIdentityRenamesKeyAndPreservesCountersAndPosition() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("profile-01", "profile-01");
        pool.insertAsNext("profile-02", "profile-02");
        pool.advance();
        pool.setExecutorGenerations("profile-02", 9);
        pool.setReviewerGenerations("profile-02", 4);
        pool.setClosedAt("profile-02", 1767222222222L);
        assertTrue(pool.reconcileIdentity("profile-02", "Thirty Two"));
        assertEquals(List.of("profile-01", "Thirty Two"), nicknames(pool));
        QwenProfilePool.QwenAccount a = pool.accounts().get(1);
        assertEquals("profile-02", a.dirName());
        assertEquals(9, a.executorGenerations());
        assertEquals(4, a.reviewerGenerations());
        assertEquals(1767222222222L, a.closedAtMs());
        assertEquals(1, pool.currentIndex());
        assertEquals("Thirty Two", pool.current().nickname());
    }

    @Test
    void reconcileIdentityRejectsNicknameOwnedByAnotherProfile() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("Thirty", "profile-01");
        pool.insertAsNext("profile-02", "profile-02");
        assertFalse(pool.reconcileIdentity("profile-02", "Thirty"));
        assertEquals(List.of("Thirty", "profile-02"), nicknames(pool));
    }

    @Test
    void reconcileIdentityBlankOrUnknownDirIsNoOp() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("profile-01", "profile-01");
        assertFalse(pool.reconcileIdentity("profile-01", null));
        assertFalse(pool.reconcileIdentity("profile-01", "   "));
        assertFalse(pool.reconcileIdentity("profile-09", "Thirty"));
        assertFalse(pool.reconcileIdentity(null, "Thirty"));
        assertEquals(List.of("profile-01"), nicknames(pool));
    }

    @Test
    void reconcileIdentityIsIdempotentAndPersists() {
        QwenProfilePool first = new QwenProfilePool(scratch);
        first.load();
        first.insertAsNext("profile-01", "profile-01");
        assertTrue(first.reconcileIdentity("profile-01", "Thirty"));
        assertTrue(first.reconcileIdentity("profile-01", "Thirty"));
        QwenProfilePool second = new QwenProfilePool(scratch);
        second.load();
        assertEquals(List.of("Thirty"), nicknames(second));
        assertEquals("profile-01", second.accounts().get(0).dirName());
    }

    @Test
    void makeCurrentPromotesTheNewAccountAndPersists() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertTrue(pool.insertAsNext("Alpha", "profile-01"));
        assertTrue(pool.insertAsNext("Beta", "profile-02"));
        assertTrue(pool.insertAsNext("Gamma", "profile-03"));
        assertEquals("Alpha", pool.current().nickname());
        assertTrue(pool.makeCurrent("profile-03"));
        assertEquals("Gamma", pool.current().nickname());
        assertEquals("Beta", pool.nextAccount().nickname());
        QwenProfilePool reloaded = new QwenProfilePool(scratch);
        reloaded.load();
        assertEquals("Gamma", reloaded.current().nickname());
        assertEquals("Beta", reloaded.nextAccount().nickname());
    }

    @Test
    void makeCurrentRejectsBlankOrUnknownDir() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertTrue(pool.insertAsNext("Alpha", "profile-01"));
        assertTrue(pool.insertAsNext("Beta", "profile-02"));
        int before = pool.currentIndex();
        assertFalse(pool.makeCurrent(null));
        assertFalse(pool.makeCurrent(""));
        assertFalse(pool.makeCurrent("profile-99"));
        assertEquals(before, pool.currentIndex());
    }

    @Test
    void makeCurrentKeepsTheReviewerAccountDistinct() {
        for (int size = 2; size <= 5; size++) {
            QwenProfilePool pool = new QwenProfilePool(scratch.resolve("size" + size));
            pool.load();
            for (int ii = 0; ii < size; ii++) {
                assertTrue(pool.insertAsNext("Acc" + ii, String.format("profile-%02d", ii + 1)));
            }
            String freshDir = String.format("profile-%02d", size + 1);
            assertTrue(pool.insertAsNext("Fresh", freshDir));
            assertTrue(pool.makeCurrent(freshDir));
            QwenProfilePool.QwenAccount exec = pool.current();
            QwenProfilePool.QwenAccount rev = pool.nextAccount();
            assertEquals("Fresh", exec.nickname());
            assertNotEquals(exec.nickname(), rev.nickname());
            assertNotEquals(exec.dirName(), rev.dirName());
        }
    }
    @Test
    void versionOneFileLoadsWithDistinctReviewerAndSavesAsVersionTwo() throws IOException {
        String legacy = String.join("\n",
                "{\"schemaVersion\":1,\"currentIndex\":0,\"accounts\":[",
                "{\"nickname\":\"LegacyA\",\"dirName\":\"profile-01\",\"executorGenerations\":3,\"reviewerGenerations\":5,\"closedAtMs\":111},",
                "{\"nickname\":\"LegacyB\",\"dirName\":\"profile-02\",\"executorGenerations\":7,\"reviewerGenerations\":9,\"closedAtMs\":222}",
                "]}");
        Path state = scratch.resolve("pool.json");
        Files.writeString(state, legacy);
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertEquals(2, pool.accounts().size());
        assertEquals(0, pool.currentIndex());
        assertEquals(3, pool.accounts().get(0).executorGenerations());
        assertEquals(9, pool.accounts().get(1).reviewerGenerations());
        assertEquals(222L, pool.accounts().get(1).closedAtMs());
        assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
        assertEquals("LegacyB", pool.reviewerAccount().nickname());
        pool.save();
        String compact = Files.readString(state).replaceAll("\\s+", "");
        assertTrue(compact.contains("\"schemaVersion\":2"), compact);
        assertTrue(compact.contains("\"reviewerIndex\":1"), compact);
    }

    @Test
    void reviewerAccountDiffersFromCurrentAtSizeTwo() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertTrue(pool.insertAsNext("Nineteen", "profile-01"));
        assertTrue(pool.insertAsNext("Twenty", "profile-02"));
        QwenProfilePool.QwenAccount exec = pool.current();
        QwenProfilePool.QwenAccount rev = pool.reviewerAccount();
        assertEquals("Nineteen", exec.nickname());
        assertEquals("Twenty", rev.nickname());
        assertNotEquals(exec.dirName(), rev.dirName());
        assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
    }

    @Test
    void advanceReviewerSignalsCooldownAtSizeTwo() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("A", "profile-01");
        pool.insertAsNext("B", "profile-02");
        int before = pool.reviewerIndex();
        assertFalse(pool.advanceReviewer());
        assertEquals(before, pool.reviewerIndex());
        assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
    }

    @Test
    void advanceReviewerRotatesWithoutMovingExecutor() {
        for (int size = 3; size <= 6; size++) {
            QwenProfilePool pool = new QwenProfilePool(scratch.resolve("rev" + size));
            pool.load();
            for (int ii = 0; ii < size; ii++) {
                assertTrue(pool.insertAsNext("Acc" + ii, String.format("profile-%02d", ii + 1)));
            }
            int exec = pool.currentIndex();
            for (int step = 0; step < 2 * size; step++) {
                assertTrue(pool.advanceReviewer());
                assertEquals(exec, pool.currentIndex());
                assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
                assertNotEquals(pool.current().dirName(), pool.reviewerAccount().dirName());
            }
        }
    }

    @Test
    void nextReviewerIndexSkipsExecutorAndNeedsThreeAccounts() {
        assertEquals(-1, QwenProfilePool.nextReviewerIndex(0, 0, 0));
        assertEquals(-1, QwenProfilePool.nextReviewerIndex(0, 0, 1));
        assertEquals(-1, QwenProfilePool.nextReviewerIndex(0, 1, 2));
        for (int size = 3; size <= 8; size++) {
            for (int exec = 0; exec < size; exec++) {
                for (int rev = 0; rev < size; rev++) {
                    int next = QwenProfilePool.nextReviewerIndex(exec, rev, size);
                    assertTrue(next >= 0 && next < size, "reviewer rotation must stay in range");
                    assertNotEquals(exec, next, "reviewer must never land on the executor index");
                }
            }
        }
    }

    @Test
    void advanceKeepsExecutorAndReviewerIndicesDistinct() {
        for (int size = 2; size <= 5; size++) {
            QwenProfilePool pool = new QwenProfilePool(scratch.resolve("adv" + size));
            pool.load();
            for (int ii = 0; ii < size; ii++) {
                assertTrue(pool.insertAsNext("Acc" + ii, String.format("profile-%02d", ii + 1)));
            }
            for (int step = 0; step < 2 * size; step++) {
                pool.advance();
                assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
                assertNotEquals(pool.current().dirName(), pool.reviewerAccount().dirName());
            }
        }
    }

    @Test
    void makeCurrentKeepsExecutorAndReviewerIndicesDistinct() {
        for (int size = 3; size <= 5; size++) {
            QwenProfilePool pool = new QwenProfilePool(scratch.resolve("mk" + size));
            pool.load();
            for (int ii = 0; ii < size; ii++) {
                assertTrue(pool.insertAsNext("Acc" + ii, String.format("profile-%02d", ii + 1)));
            }
            for (int ii = 0; ii < size; ii++) {
                assertTrue(pool.makeCurrent(String.format("profile-%02d", ii + 1)));
                assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
                assertNotEquals(pool.current().dirName(), pool.reviewerAccount().dirName());
            }
        }
    }

    @Test
    void roundTripPreservesBothIndicesCountersAndTimestamp() {
        QwenProfilePool first = new QwenProfilePool(scratch);
        first.load();
        first.insertAsNext("A", "profile-01");
        first.insertAsNext("B", "profile-02");
        first.insertAsNext("C", "profile-03");
        assertTrue(first.advanceReviewer());
        first.setExecutorGenerations("A", 12);
        first.setReviewerGenerations("B", 21);
        first.setClosedAt("C", 1767333333333L);
        first.save();
        QwenProfilePool second = new QwenProfilePool(scratch);
        second.load();
        assertEquals(first.currentIndex(), second.currentIndex());
        assertEquals(first.reviewerIndex(), second.reviewerIndex());
        assertEquals(first.reviewerAccount().nickname(), second.reviewerAccount().nickname());
        assertEquals(12, second.accounts().get(0).executorGenerations());
        assertEquals(21, second.accounts().get(2).reviewerGenerations());
        assertEquals(1767333333333L, second.accounts().get(1).closedAtMs());
    }

    @Test
    void makeReviewerCurrentMovesOnlyTheReviewerSlot() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("A", "profile-01");
        pool.insertAsNext("B", "profile-02");
        pool.insertAsNext("C", "profile-03");
        int execBefore = pool.currentIndex();
        assertTrue(pool.makeReviewerCurrent("profile-03"));
        assertEquals(execBefore, pool.currentIndex());
        assertEquals("C", pool.reviewerAccount().nickname());
        assertNotEquals(pool.currentIndex(), pool.reviewerIndex());
        QwenProfilePool reloaded = new QwenProfilePool(scratch);
        reloaded.load();
        assertEquals("C", reloaded.reviewerAccount().nickname());
    }

    @Test
    void makeReviewerCurrentRejectsExecutorAndUnknownDirs() {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        pool.insertAsNext("A", "profile-01");
        pool.insertAsNext("B", "profile-02");
        assertFalse(pool.makeReviewerCurrent(pool.current().dirName()));
        assertFalse(pool.makeReviewerCurrent("profile-99"));
        assertFalse(pool.makeReviewerCurrent(""));
        assertFalse(pool.makeReviewerCurrent(null));
    }

    @org.junit.jupiter.api.Test
    void purgeAllDeletesProfileDirsAndStateFileAndClearsMemory(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        QwenProfilePool pool = new QwenProfilePool(tempDir);
        java.nio.file.Path p1 = tempDir.resolve("profile-01"); java.nio.file.Files.createDirectories(p1);
        java.nio.file.Files.writeString(p1.resolve("test.txt"), "data");
        java.nio.file.Path p2 = tempDir.resolve("profile-02"); java.nio.file.Files.createDirectories(p2);
        java.nio.file.Path stray = tempDir.resolve("stray-dir"); java.nio.file.Files.createDirectories(stray);
        java.nio.file.Files.writeString(tempDir.resolve("stray.txt"), "keep");
        pool.insertAsNext("acc1", "profile-01");
        pool.insertAsNext("acc2", "profile-02");
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.exists(tempDir.resolve("pool.json")));
        
        QwenProfilePool.PurgeResult result = pool.purgeAll();
        
        org.junit.jupiter.api.Assertions.assertEquals(2, result.dirsDeleted());
        org.junit.jupiter.api.Assertions.assertEquals(0, result.dirsFailed());
        org.junit.jupiter.api.Assertions.assertTrue(result.stateFileDeleted());
        org.junit.jupiter.api.Assertions.assertTrue(result.failures().isEmpty());
        org.junit.jupiter.api.Assertions.assertFalse(java.nio.file.Files.exists(p1));
        org.junit.jupiter.api.Assertions.assertFalse(java.nio.file.Files.exists(p2));
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.exists(stray));
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.exists(tempDir.resolve("stray.txt")));
        org.junit.jupiter.api.Assertions.assertFalse(java.nio.file.Files.exists(tempDir.resolve("pool.json")));
        org.junit.jupiter.api.Assertions.assertFalse(java.nio.file.Files.exists(tempDir.resolve("pool.json.tmp")));
        org.junit.jupiter.api.Assertions.assertTrue(pool.accounts().isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals(0, pool.currentIndex());
        org.junit.jupiter.api.Assertions.assertEquals(-1, pool.reviewerIndex());
        
        pool.load();
        org.junit.jupiter.api.Assertions.assertTrue(pool.accounts().isEmpty());
        
        java.util.List<String> existing = new java.util.ArrayList<>();
        try (var s = java.nio.file.Files.newDirectoryStream(tempDir)) {
            for (java.nio.file.Path p : s) if (java.nio.file.Files.isDirectory(p)) existing.add(p.getFileName().toString());
        }
        org.junit.jupiter.api.Assertions.assertEquals("profile-01", QwenProfilePool.nextDirName(existing));
    }

    @org.junit.jupiter.api.Test
    void purgeAllOnMissingStoreIsCleanNoOp(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) {
        java.nio.file.Path missing = tempDir.resolve("missing");
        QwenProfilePool pool = new QwenProfilePool(missing);
        QwenProfilePool.PurgeResult result = pool.purgeAll();
        org.junit.jupiter.api.Assertions.assertEquals(0, result.dirsDeleted());
        org.junit.jupiter.api.Assertions.assertEquals(0, result.dirsFailed());
        org.junit.jupiter.api.Assertions.assertFalse(result.stateFileDeleted());
        org.junit.jupiter.api.Assertions.assertTrue(result.failures().isEmpty());
        org.junit.jupiter.api.Assertions.assertTrue(pool.accounts().isEmpty());
    }
}
