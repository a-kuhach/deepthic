
package com.freemaf.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

// DECISIONS governing this context packager (journals under agent/project/wip/, catalog agent/project/WIP.md):
//   D44 [j01] + D52 [j02]: the context budget derives from the 131072 site cap via the single-source
//   table in AgentConstants; this class reads context.pack.max.chars, never a private constant.
//   D46 [j01]: the WIP compaction threshold is 50000 chars, so allocation is WIP-first to guarantee a
//   threshold-sized WIP is delivered whole inside the context budget (planner rule R3-E of the S3 plan).
//   Truncation keeps the tail and marks it explicitly; there is no silent loss.
//   S10 [j20:S10-10.2]: durable-first packing order index -> MEMORY -> journal -> PLAN; per-file ceilings
//   enforced; active journal resolved as max NN in agent/project/wip/; dependents never enumerated.
public final class ContextPackager {

    static final int DEFAULT_MAX_CHARS = AgentConstants.CONTEXT_PACK_MAX_CHARS;

    static final String PLAN_OMIT_MARKER_PREFIX = "[PLAN omitted: over-budget";

    private static final List<String> CONTEXT_FILES = List.of("WIP.md", "MEMORY.md", "PLAN.md");

    private final Path projectDir;

    public ContextPackager() {
        this(Path.of("agent", "project"));
    }

    public ContextPackager(Path projectDir) {
        this.projectDir = projectDir;
    }

    public List<Path> listExistingFiles() {
        List<Path> existing = new ArrayList<>();
        for (String fileName : CONTEXT_FILES) {
            Path file = projectDir.resolve(fileName);
            if (Files.isRegularFile(file)) existing.add(file);
        }
        return existing;
    }

    public int wipCharCount() {
        return readOrEmpty(projectDir.resolve("WIP.md")).length();
    }

    /**
     * Resolves the active journal: the file with the highest zero-padded NN prefix
     * in agent/project/wip/. Returns null if the directory is missing or empty.
     */
    Path resolveActiveJournal() {
        Path wipDir = projectDir.resolve("wip");
        if (!Files.isDirectory(wipDir)) return null;
        try {
            return Files.list(wipDir)
                    .filter(p -> Files.isRegularFile(p))
                    .filter(p -> p.getFileName().toString().matches("\\d{2}-.*\\.md"))
                    .max((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()))
                    .orElse(null);
        } catch (IOException e) {
            AppLogger.warn("ContextPackager: journal resolution failed: " + e.getMessage());
            return null;
        }
    }

    public String buildContext() {
        return buildContext(DEFAULT_MAX_CHARS);
    }

    public String buildContext(int maxChars) {
        List<Path> existing = listExistingFiles();
        Path activeJournal = resolveActiveJournal();
        int sepLen = System.lineSeparator().length();

        // Header cost: existing files + journal if present
        int headerCost = 0;
        for (Path f : existing) headerCost += ("=== " + f.getFileName() + " ===").length() + sepLen;
        if (activeJournal != null) headerCost += ("=== " + activeJournal.getFileName() + " ===").length() + sepLen;
        int trailingCost = (existing.size() + (activeJournal != null ? 1 : 0)) * sepLen;
        int initialBodyBudget = maxChars - headerCost - trailingCost;
        if (initialBodyBudget < 0) {
            AppLogger.warn("ContextPackager: cap=" + maxChars + " < headerCost=" + headerCost
                    + " + trailing=" + trailingCost + "; emitting headers only");
            StringBuilder sb = new StringBuilder();
            for (Path f : existing) {
                sb.append("=== ").append(f.getFileName()).append(" ===").append(System.lineSeparator());
                sb.append(System.lineSeparator());
            }
            if (activeJournal != null) {
                sb.append("=== ").append(activeJournal.getFileName()).append(" ===").append(System.lineSeparator());
                sb.append(System.lineSeparator());
            }
            return sb.toString();
        }

        String memoryBody = "";
        String wipBody = "";
        String planBody = "";
        String journalBody = "";
        for (Path f : existing) {
            String name = f.getFileName().toString();
            if ("MEMORY.md".equals(name)) memoryBody = readOrEmpty(f);
            else if ("WIP.md".equals(name)) wipBody = readOrEmpty(f);
            else if ("PLAN.md".equals(name)) planBody = readOrEmpty(f);
        }
        if (activeJournal != null) journalBody = readOrEmpty(activeJournal);

        int memOrig = memoryBody.length();
        int wipOrig = wipBody.length();
        int planOrig = planBody.length();
        int journalOrig = journalBody.length();

        // Durable-first allocation: index -> MEMORY -> journal -> PLAN
        // Per-file ceilings: index <= WIP_INDEX_MAX_CHARS, MEMORY <= MEMORY_MAX_CHARS,
        // journal <= WIP_COMPACTION_THRESHOLD_CHARS
        int indexCeiling = AgentConstants.WIP_INDEX_MAX_CHARS;
        int memoryCeiling = AgentConstants.MEMORY_MAX_CHARS;
        int journalCeiling = AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS;

        int planMarkerReserve = planOrig > 0 ? planOmitMarker(planOrig, initialBodyBudget).length() : 0;
        int bodyBudget = initialBodyBudget - planMarkerReserve;

        // 1. Index (WIP.md) - truncate with head marker if over ceiling
        int wipKept = Math.min(wipOrig, Math.min(bodyBudget, indexCeiling));
        boolean wipTruncated = wipKept < wipOrig;
        String wipKeptText = compactToCeiling(wipBody, wipKept);
        bodyBudget -= wipKeptText.length();

        // 2. MEMORY - truncate with head marker if over ceiling
        int memKept = Math.min(memOrig, Math.min(bodyBudget, memoryCeiling));
        boolean memoryTruncated = memKept < memOrig;
        String memKeptText = compactToCeiling(memoryBody, memKept);
        bodyBudget -= memKeptText.length();

        // 3. Journal - truncate with head marker if over ceiling
        int journalKept = Math.min(journalOrig, Math.min(bodyBudget, journalCeiling));
        boolean journalTruncated = journalKept < journalOrig;
        String journalKeptText = journalOrig > 0 ? compactToCeiling(journalBody, journalKept) : "";
        bodyBudget -= journalKeptText.length();

        // 4. PLAN - omit with marker if over remaining budget
        boolean planOmitted = planOrig > bodyBudget;
        String planKeptText = planOmitted ? planOmitMarker(planOrig, bodyBudget) : planBody;

        String sep = System.lineSeparator();
        StringBuilder sb = new StringBuilder();
        // Durable-first output order: index -> MEMORY -> journal -> PLAN
        for (Path f : existing) {
            String name = f.getFileName().toString();
            sb.append("=== ").append(name).append(" ===").append(sep);
            if ("WIP.md".equals(name)) sb.append(wipKeptText);
            else if ("MEMORY.md".equals(name)) {
                sb.append(memKeptText);
                // Insert journal right after MEMORY (durable-first)
                if (activeJournal != null) {
                    sb.append(sep);
                    sb.append("=== ").append(activeJournal.getFileName()).append(" ===").append(sep);
                    sb.append(journalKeptText);
                }
            }
            else if ("PLAN.md".equals(name)) sb.append(planKeptText);
            sb.append(sep);
        }
        if (memoryTruncated || wipTruncated || journalTruncated || planOmitted) {
            int totalOrig = memOrig + wipOrig + planOrig + journalOrig;
            int totalKept = memKeptText.length() + wipKeptText.length() + planKeptText.length() + journalKeptText.length();
            StringBuilder warn = new StringBuilder();
            warn.append("ContextPackager: cap=").append(maxChars)
                    .append(", WIP=").append(wipOrig).append("->").append(wipKeptText.length())
                    .append(", MEMORY=").append(memOrig).append("->").append(memKeptText.length())
                    .append(", journal=").append(journalOrig).append("->").append(journalKeptText.length())
                    .append(", PLAN=").append(planOrig).append("->").append(planOmitted ? "OMITTED" : String.valueOf(planKeptText.length()))
                    .append(", total=").append(totalOrig).append("->").append(totalKept);
            if (memoryTruncated && memOrig > initialBodyBudget) warn.append(" (MEMORY alone over cap)");
            if (planOmitted) warn.append(" (PLAN omitted)");
            AppLogger.warn(warn.toString());
        }

        return sb.toString();
    }

    static String compactToCeiling(String content, int ceiling) {
        if (content.length() <= ceiling) return content;
        int dropped = content.length() - ceiling;
        return truncationMarkerHead(dropped) + content.substring(dropped);
    }

    static String truncationMarkerHead(int dropped) {
        return "[...TRUNCATED (dropped head " + dropped + " chars)...]";
    }

    public static String truncationMarkerTail(int dropped) {
        return "[...TRUNCATED (dropped tail " + dropped + " chars)...]";
    }

    static String planOmitMarker(int originalLen, int remainingBudget) {
        return "[PLAN omitted: over-budget (" + originalLen + " chars > remaining " + remainingBudget + ")]";
    }

    private String readOrEmpty(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            AppLogger.warn("ContextPackager read failed: " + e.getMessage());
            return "";
        }
    }
}
