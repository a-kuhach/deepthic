
package com.freemaf.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextPackagerTest {

    @TempDir
    Path tempDir;

    @Test
    void buildContextDoesNotThrow() {
        ContextPackager cp = new ContextPackager();
        assertNotNull(cp.buildContext());
    }

    @Test
    void listExistingFilesDoesNotThrow() {
        ContextPackager cp = new ContextPackager();
        assertNotNull(cp.listExistingFiles());
    }

    @Test
    void underCap_returnsFullConcatenation() throws Exception {
        Files.writeString(tempDir.resolve("MEMORY.md"), "abc");
        Files.writeString(tempDir.resolve("WIP.md"), "def");
        Files.writeString(tempDir.resolve("PLAN.md"), "ghi");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(1000);
        assertTrue(result.contains("abc"));
        assertTrue(result.contains("def"));
        assertTrue(result.contains("ghi"));
        assertFalse(result.contains("TRUNCATED"));
        assertFalse(result.contains("omitted"));
    }

    @Test
    void overCap_planOmittedWhenOverBudget() throws Exception {
        // With ceilings: WIP<=10000, MEMORY<=30000, journal<=50000
        // bigB (WIP) 40000 -> truncated to 10000
        // bigA (MEMORY) 40000 -> truncated to 30000
        // bigC (PLAN) 40000 -> omitted with marker
        String bigA = "A".repeat(40000);
        String bigB = "B".repeat(40000);
        String bigC = "C".repeat(40000);
        Files.writeString(tempDir.resolve("MEMORY.md"), bigA);
        Files.writeString(tempDir.resolve("WIP.md"), bigB);
        Files.writeString(tempDir.resolve("PLAN.md"), bigC);
        ContextPackager cp = new ContextPackager(tempDir);
        final String[] holder = new String[1];
        String out = captureStdout(() -> holder[0] = cp.buildContext(75000));
        String result = holder[0];
        assertTrue(result.length() <= 75000, "result length " + result.length() + " must be <= 75000");
        // MEMORY truncated: only tail of 30000 chars kept
        assertTrue(result.contains("A".repeat(100)), "MEMORY tail present");
        assertTrue(result.contains("[...TRUNCATED (dropped head "), "MEMORY truncation marker");
        // WIP truncated: only tail of 10000 chars kept
        assertTrue(result.contains("B".repeat(100)), "WIP tail present");
        assertTrue(result.contains("=== PLAN.md ==="));
        assertFalse(result.contains(bigC), "PLAN body absent");
        assertTrue(result.contains(ContextPackager.PLAN_OMIT_MARKER_PREFIX), "PLAN omit marker");
        assertTrue(out.contains("PLAN omitted"));
    }

    @Test
    void memoryAloneOver_truncatedToBudget() throws Exception {
        Files.writeString(tempDir.resolve("MEMORY.md"), "A".repeat(105000));
        Files.writeString(tempDir.resolve("WIP.md"), "");
        Files.writeString(tempDir.resolve("PLAN.md"), "");
        ContextPackager cp = new ContextPackager(tempDir);
        final String[] holder = new String[1];
        String out = captureStdout(() -> holder[0] = cp.buildContext(100000));
        String result = holder[0];
        assertTrue(result.length() <= 100000, "result length " + result.length() + " must be <= 100000");
        assertTrue(result.contains("[...TRUNCATED (dropped head"));
        assertTrue(result.contains("=== WIP.md ==="));
        assertTrue(result.contains("=== PLAN.md ==="));
        assertTrue(out.contains("MEMORY alone over cap"));
    }

    @Test
    void planAloneOver_omittedWithMarker() throws Exception {
        Files.writeString(tempDir.resolve("MEMORY.md"), "");
        Files.writeString(tempDir.resolve("WIP.md"), "");
        Files.writeString(tempDir.resolve("PLAN.md"), "C".repeat(105000));
        ContextPackager cp = new ContextPackager(tempDir);
        final String[] holder = new String[1];
        String out = captureStdout(() -> holder[0] = cp.buildContext(100000));
        String result = holder[0];
        assertTrue(result.length() <= 100000, "result length " + result.length() + " must be <= 100000");
        assertTrue(result.contains("=== MEMORY.md ==="));
        assertTrue(result.contains("=== WIP.md ==="));
        assertTrue(result.contains("=== PLAN.md ==="));
        assertTrue(result.contains(ContextPackager.PLAN_OMIT_MARKER_PREFIX));
        assertFalse(result.contains("C".repeat(100)));
        assertFalse(result.contains("TRUNCATED"));
        assertTrue(out.contains("PLAN omitted"));
    }

    @Test
    void allEmpty_filesExistEmptyBodies() throws Exception {
        Files.writeString(tempDir.resolve("MEMORY.md"), "");
        Files.writeString(tempDir.resolve("WIP.md"), "");
        Files.writeString(tempDir.resolve("PLAN.md"), "");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(100000);
        assertTrue(result.contains("=== MEMORY.md ==="));
        assertTrue(result.contains("=== WIP.md ==="));
        assertTrue(result.contains("=== PLAN.md ==="));
        assertFalse(result.contains("TRUNCATED"));
        assertFalse(result.contains("omitted"));
        assertTrue(result.length() <= 100000);
    }

    @Test
    void defaultConstructorStillWorks() {
        ContextPackager cp = new ContextPackager();
        String result = cp.buildContext();
        assertNotNull(result);
    }

    @Test
    void defaultMaxCharsIs90000() {
        assertEquals(90_000, ContextPackager.DEFAULT_MAX_CHARS);
    }

    private static String captureStdout(Runnable r) {
        PrintStream orig = System.out;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(baos, true, StandardCharsets.UTF_8));
            r.run();
        } finally {
            System.setOut(orig);
        }
        return baos.toString(StandardCharsets.UTF_8);
    }

    // --- S10 journal and index-ceiling locks ---

    @Test
    void activeJournalResolvedAsMaxNN() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        Files.writeString(wipDir.resolve("01-earlier.md"), "first");
        Files.writeString(wipDir.resolve("05-middle.md"), "middle");
        Files.writeString(wipDir.resolve("20-latest.md"), "latest");
        ContextPackager cp = new ContextPackager(tempDir);
        Path journal = cp.resolveActiveJournal();
        assertNotNull(journal, "journal must be resolved");
        assertEquals("20-latest.md", journal.getFileName().toString());
    }

    @Test
    void missingWipDirYieldsNoJournal() throws Exception {
        ContextPackager cp = new ContextPackager(tempDir);
        assertNull(cp.resolveActiveJournal(), "missing wip dir must yield null");
    }

    @Test
    void emptyWipDirYieldsNoJournal() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        ContextPackager cp = new ContextPackager(tempDir);
        assertNull(cp.resolveActiveJournal(), "empty wip dir must yield null");
    }

    @Test
    void journalContentPackedInSection() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        String journalContent = "JOURNAL_BODY_12345";
        Files.writeString(wipDir.resolve("20-s10-state-file-contract.md"), journalContent);
        Files.writeString(tempDir.resolve("WIP.md"), "index");
        Files.writeString(tempDir.resolve("MEMORY.md"), "mem");
        Files.writeString(tempDir.resolve("PLAN.md"), "plan");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        assertTrue(result.contains("=== 20-s10-state-file-contract.md ==="), "journal header present");
        assertTrue(result.contains(journalContent), "journal body present");
    }

    @Test
    void indexOverCeilingTruncatedWithExactMarker() throws Exception {
        String bigIndex = "X".repeat(15000);
        Files.writeString(tempDir.resolve("WIP.md"), bigIndex);
        Files.writeString(tempDir.resolve("MEMORY.md"), "");
        Files.writeString(tempDir.resolve("PLAN.md"), "");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        String wipSection = section(result, "WIP.md");
        assertTrue(wipSection.startsWith("[...TRUNCATED (dropped head "), "index must carry head marker");
        int dropped = 15000 - AgentConstants.WIP_INDEX_MAX_CHARS;
        assertTrue(wipSection.contains("dropped head " + dropped + " chars"), "exact dropped count");
        assertTrue(wipSection.length() <= AgentConstants.WIP_INDEX_MAX_CHARS + 100, "index section within ceiling + marker");
    }

    @Test
    void durableFirstOrderIndexMemoryJournalPlan() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        Files.writeString(tempDir.resolve("WIP.md"), "INDEX_CONTENT");
        Files.writeString(tempDir.resolve("MEMORY.md"), "MEMORY_CONTENT");
        Files.writeString(wipDir.resolve("20-test.md"), "JOURNAL_CONTENT");
        Files.writeString(tempDir.resolve("PLAN.md"), "PLAN_CONTENT");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        int idxPos = result.indexOf("INDEX_CONTENT");
        int memPos = result.indexOf("MEMORY_CONTENT");
        int jrnPos = result.indexOf("JOURNAL_CONTENT");
        int planPos = result.indexOf("PLAN_CONTENT");
        assertTrue(idxPos >= 0 && idxPos < memPos, "index before MEMORY");
        assertTrue(memPos < jrnPos, "MEMORY before journal");
        assertTrue(jrnPos < planPos, "journal before PLAN");
    }

    @Test
    void atMaxSizesPlanOmittedWithMarker() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        // index 10000 + MEMORY 30000 + journal 50000 = 90000 = cap -> PLAN omitted
        Files.writeString(tempDir.resolve("WIP.md"), "I".repeat(10000));
        Files.writeString(tempDir.resolve("MEMORY.md"), "M".repeat(30000));
        Files.writeString(wipDir.resolve("20-test.md"), "J".repeat(50000));
        Files.writeString(tempDir.resolve("PLAN.md"), "P".repeat(10000));
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        assertTrue(result.contains("I".repeat(100)), "index whole");
        assertTrue(result.contains("M".repeat(100)), "MEMORY whole");
        assertTrue(result.contains("J".repeat(100)), "journal whole");
        assertTrue(result.contains(ContextPackager.PLAN_OMIT_MARKER_PREFIX), "PLAN omit marker present");
        assertFalse(result.contains("P".repeat(100)), "PLAN body absent");
    }

    @Test
    void wipCharCountReadsRuntimeWipFileInChars() throws Exception {
        Files.writeString(tempDir.resolve("WIP.md"), "abcde");
        ContextPackager cp = new ContextPackager(tempDir);
        assertEquals(5, cp.wipCharCount());
        Files.writeString(tempDir.resolve("WIP.md"), "\u00e9".repeat(10));
        assertEquals(10, cp.wipCharCount(), "chars not bytes");
    }

    @Test
    void wipCharCountMissingFileYieldsZero() {
        ContextPackager cp = new ContextPackager(tempDir.resolve("missing"));
        assertEquals(0, cp.wipCharCount());
    }

    private static String section(String result, String name) {
        String sep = System.lineSeparator();
        String header = "=== " + name + " ===" + sep;
        int start = result.indexOf(header) + header.length();
        int end = result.indexOf(sep + "=== ", start);
        if (end < 0) end = result.length() - sep.length();
        return result.substring(start, end);
    }

    @Test
    void dependentFilesUnderMemoryDirAreNeverPacked() throws Exception {
        Files.writeString(tempDir.resolve("MEMORY.md"), "main memory content");
        Path memDir = tempDir.resolve("memory");
        Files.createDirectories(memDir);
        Files.writeString(memDir.resolve("dependent1.md"), "DEPENDENT_SECRET_CONTENT_12345");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        assertTrue(result.contains("main memory content"), "main MEMORY packed");
        assertFalse(result.contains("DEPENDENT_SECRET_CONTENT_12345"), "dependent content MUST NOT be packed");
        assertFalse(result.contains("=== dependent1.md ==="), "dependent header MUST NOT be packed");
    }

    @Test
    void memoryOverCeilingTruncatedWithExactMarker() throws Exception {
        String bigMem = "M".repeat(40000);
        Files.writeString(tempDir.resolve("MEMORY.md"), bigMem);
        Files.writeString(tempDir.resolve("WIP.md"), "");
        Files.writeString(tempDir.resolve("PLAN.md"), "");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        String memSection = section(result, "MEMORY.md");
        assertTrue(memSection.startsWith("[...TRUNCATED (dropped head "), "MEMORY must carry head marker");
        int dropped = 40000 - AgentConstants.MEMORY_MAX_CHARS;
        assertTrue(memSection.contains("dropped head " + dropped + " chars"), "exact dropped count");
    }

    @Test
    void memoryLinksPreservedVerbatimWhenOverCeiling() throws Exception {
        String link = "See [dependent1.md](memory/dependent1.md) for details.";
        String bigMem = "A".repeat(29000) + link + "B".repeat(1000);
        Files.writeString(tempDir.resolve("MEMORY.md"), bigMem);
        Files.writeString(tempDir.resolve("WIP.md"), "");
        Files.writeString(tempDir.resolve("PLAN.md"), "");
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        String memSection = section(result, "MEMORY.md");
        assertTrue(memSection.contains(link), "MEMORY link preserved verbatim in tail");
    }

    @Test
    void compactToCeilingArithmeticExact() {
        String content = "X".repeat(50000);
        String compacted = ContextPackager.compactToCeiling(content, 30000);
        assertTrue(compacted.startsWith("[...TRUNCATED (dropped head 20000 chars)...]"), "exact dropped count");
        assertEquals(30000 + "[...TRUNCATED (dropped head 20000 chars)...]".length(), compacted.length());
        assertEquals("X".repeat(30000), compacted.substring("[...TRUNCATED (dropped head 20000 chars)...]".length()));
    }

    @Test
    void compactToCeilingNoOpWhenUnder() {
        String content = "Y".repeat(100);
        assertEquals(content, ContextPackager.compactToCeiling(content, 30000));
    }

    @Test
    void durableFirstSurvivesTruncationAheadOfJournalTail() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        Files.writeString(tempDir.resolve("WIP.md"), "W".repeat(15000));
        Files.writeString(tempDir.resolve("MEMORY.md"), "M".repeat(40000));
        Files.writeString(wipDir.resolve("20-test.md"), "J".repeat(10000));
        Files.writeString(tempDir.resolve("PLAN.md"), "P".repeat(10000));
        ContextPackager cp = new ContextPackager(tempDir);
        String result = cp.buildContext(90000);
        int wipHeader = result.indexOf("=== WIP.md ===");
        int memHeader = result.indexOf("=== MEMORY.md ===");
        int jrnHeader = result.indexOf("=== 20-test.md ===");
        int planHeader = result.indexOf("=== PLAN.md ===");
        assertTrue(wipHeader >= 0 && wipHeader < memHeader, "WIP header before MEMORY header");
        assertTrue(memHeader < jrnHeader, "MEMORY header before journal header");
        assertTrue(jrnHeader < planHeader, "journal header before PLAN header");
        String wipSection = section(result, "WIP.md");
        assertTrue(wipSection.startsWith("[...TRUNCATED (dropped head "), "WIP truncated");
        String memSection = section(result, "MEMORY.md");
        assertTrue(memSection.startsWith("[...TRUNCATED (dropped head "), "MEMORY truncated");
        assertTrue(result.contains("J".repeat(100)), "journal whole");
        assertTrue(result.contains("P".repeat(100)), "PLAN whole");
    }

    @Test
    void nonMatchingJournalFilesIgnored() throws Exception {
        Path wipDir = tempDir.resolve("wip");
        Files.createDirectories(wipDir);
        Files.writeString(wipDir.resolve("not-a-journal.md"), "ignored");
        Files.writeString(wipDir.resolve("123-wrong-prefix.md"), "ignored");
        ContextPackager cp = new ContextPackager(tempDir);
        assertNull(cp.resolveActiveJournal(), "non-matching files must be ignored");
    }
}
