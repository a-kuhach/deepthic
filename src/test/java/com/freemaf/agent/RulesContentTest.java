package com.freemaf.agent;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class RulesContentTest {
    private static final String[] RULE_FILES = {"MINIMAL_FORMAT.md", "EXECUTOR.md", "JUDGE.md", "CODE_REVIEWER.md"};

    @Test
    void executorRulesMentionMemoryAndProtection() throws IOException {
        String content = Files.readString(Path.of("rules/EXECUTOR.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("MEMORY_MD_AND_EXECUTOR_DIRECTIVES"));
        assertTrue(content.contains("agent/project/MEMORY.md"));
        assertTrue(content.contains("EXECUTOR_DIRECTIVES"));
        assertTrue(content.contains("agent/rules/*.md"));
    }

    @Test
    void judgeRulesHaveDirectiveFileProtection() throws IOException {
        String content = Files.readString(Path.of("rules/JUDGE.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("DIRECTIVE_FILE_PROTECTION"));
        assertTrue(content.contains("agent/rules/*.md"));
    }

    @Test
    void codeReviewerRulesHaveDirectiveFileProtection() throws IOException {
        String content = Files.readString(Path.of("rules/CODE_REVIEWER.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("DIRECTIVE_FILE_PROTECTION"));
        assertTrue(content.contains("agent/rules/*.md"));
    }

    @Test
    void noSeedMemoryMdInSourceRepo() {
        assertFalse(Files.exists(Path.of("MEMORY.md")));
        assertFalse(Files.exists(Path.of("agent/project/MEMORY.md")));
    }

@Test
    void executorRulesHaveBlockingQuestionPause() throws IOException {
        String content = Files.readString(Path.of("rules/EXECUTOR.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("BLOCKING_QUESTION_PAUSE"));
        assertTrue(content.contains("USER_MSG"));
        assertTrue(content.contains("AGENT_PAUSE"));
    }

@Test
    void executorRulesHaveNoBroadProcessKill() throws IOException {
        String content = Files.readString(Path.of("rules/EXECUTOR.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("NO_BROAD_PROCESS_KILL"));
        assertTrue(content.contains("Stop-Process -Name"));
        assertTrue(content.contains("taskkill /IM"));
    }

    @Test
    void codeReviewerRulesHaveNoBroadProcessKillCheck() throws IOException {
        String content = Files.readString(Path.of("rules/CODE_REVIEWER.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("NO_BROAD_PROCESS_KILL_CHECK"));
        assertTrue(content.contains("Stop-Process -Name"));
    }

    @Test
    void allFourRuleFilesExistAndAreNonEmpty() throws IOException {
        for (String name : RULE_FILES) {
            Path p = Path.of("rules", name);
            assertTrue(Files.isRegularFile(p), name + " must exist");
            assertTrue(Files.size(p) > 0, name + " must be non-empty");
        }
    }

    @Test
    void allFourRuleFilesAreAsciiOnly() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertTrue(content.matches("[\\x00-\\x7F]*"), name + " must be ASCII-only");
        }
    }

    @Test
    void allFourRuleFilesCarryWipOnEverySendAndThreshold() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertTrue(content.contains("WIP ON EVERY SEND"), name + " WIP-on-every-send");
            assertTrue(content.contains("WIP COMPACTION"), name + " WIP compaction");
            assertTrue(content.contains("50000"), name + " 50000 threshold");
            assertTrue(content.contains("agent/project/WIP.md"), name + " WIP path");
        }
    }

    @Test
    void obsoleteTokensAbsentFromAllFourRuleFiles() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertFalse(content.contains("deepseek"), name + " deepseek");
            assertFalse(content.contains("pixel"), name + " pixel");
            assertFalse(content.contains("calibration"), name + " calibration");
            assertFalse(content.matches("(?s).*\\b100\\b.*"), name + " standalone 100");
            assertFalse(content.matches("(?s).*\\btokens?\\b.*"), name + " token word");
            assertFalse(content.contains("Copy button"), name + " legacy Copy button");
            assertFalse(content.contains("click Copy"), name + " legacy click Copy");
            String scoped = content.replace("AGENT_SESSION_MIGRATE_START", "X");
            scoped = scoped.replace("AGENT_SESSION_MIGRATE_CONFIRM", "X");
            assertFalse(scoped.contains("MIGRATE"), name + " obsolete MIGRATE outside the D50 markers");
        }
    }

    @Test
    void minimalFormatKeepsMarkupMarkersAndFenceContract() throws IOException {
        String content = Files.readString(Path.of("rules/MINIMAL_FORMAT.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("FORBIDDEN: MULTIPLE FENCED CODE BLOCKS"));
        assertTrue(content.contains("[ROLE]"));
        assertTrue(content.contains("Write-Output"));
        assertTrue(content.contains("USER_MSG"));
        assertTrue(content.contains("AGENT_PAUSE"));
        assertTrue(content.contains("USER_CHAT"));
        assertTrue(content.contains("MANDATORY USER_MSG IN EVERY ITERATION"));
        assertTrue(content.contains("SINGLE-LINE USER_MSG"));
        assertTrue(content.contains("15 minutes"));
        assertTrue(content.contains("30 minutes"));
    }

    @Test
    void executorRulesPreserveEveryProtectedDirectiveId() throws IOException {
        String content = Files.readString(Path.of("rules/EXECUTOR.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("ANALYST_GIT_CHECK"));
        assertTrue(content.contains("MEMORY_MD_AND_EXECUTOR_DIRECTIVES"));
        assertTrue(content.contains("BUILD_BEFORE_REVIEW"));
        assertTrue(content.contains("NO_BROAD_PROCESS_KILL"));
        assertTrue(content.contains("NO_HALLUCINATION"));
        assertTrue(content.contains("BLOCKING_QUESTION_PAUSE"));
        assertTrue(content.contains("EXECUTOR_DIRECTIVES"));
        assertTrue(content.contains("agent/project/MEMORY.md"));
        assertTrue(content.contains("Stop-Process -Name"));
        assertTrue(content.contains("taskkill /IM"));
        assertTrue(content.contains("pkill -f java"));
    }

    @Test
    void executorRulesCarryTheAdaptedMigrationProtocol() throws IOException {
        String content = Files.readString(Path.of("rules/EXECUTOR.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("Session migration protocol"));
        assertTrue(content.contains("AGENT_SESSION_MIGRATE_START"));
        assertTrue(content.contains("AGENT_SESSION_MIGRATE_CONFIRM"));
        assertTrue(content.contains("15 + 15 + 15 = 45"));
        assertTrue(content.contains("generation 43"));
        assertTrue(content.contains("generation 44"));
        assertTrue(content.contains("generation 45"));
        assertTrue(content.contains("Qwen3.8-Omni-Flash"));
        assertTrue(content.contains("before generation 31"));
        assertTrue(content.contains("regeneration is FORBIDDEN"));
        assertTrue(content.contains("fence-less CONFIRM is REJECTED"));
        assertTrue(content.contains("force-closes"));
    }

    @Test
    void judgeRulesPreserveWeightsFlagsAndMandatoryChecks() throws IOException {
        String content = Files.readString(Path.of("rules/JUDGE.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("DIRECTIVE_FILE_PROTECTION"));
        assertTrue(content.contains("DOCUMENTATION_UPDATE_CHECK"));
        assertTrue(content.contains("Syntax_Critical_No_Errors"));
        assertTrue(content.contains("Target_Requirements_Fulfilled"));
        assertTrue(content.contains("Logical_Cohesion_And_Structure_Match"));
        assertTrue(content.contains("User_Resource_Constraints_Respected"));
        assertTrue(content.contains("Business_Logic_Compliant"));
        assertTrue(content.contains("TECH_CONSTRAINTS_Compliant"));
        assertTrue(content.contains("REUSE_OVER_REWRITE_Compliant"));
        assertTrue(content.contains("ROOT_CAUSE_ONLY_Compliant"));
        assertTrue(content.contains("45%"));
        assertTrue(content.contains("25%"));
        assertTrue(content.contains("10%"));
        assertTrue(content.contains("15%"));
        assertTrue(content.contains("80%"));
        assertTrue(content.contains("PLAN_APPROVED"));
        assertTrue(content.contains("PLAN_REJECTED"));
        assertTrue(content.contains("RESULT_APPROVED"));
        assertTrue(content.contains("RESULT_REJECTED"));
        assertTrue(content.contains("DO NOT set AGENT_PAUSE"));
    }

    @Test
    void codeReviewerRulesPreserveWeightsChecksAndVerdicts() throws IOException {
        String content = Files.readString(Path.of("rules/CODE_REVIEWER.md"), StandardCharsets.UTF_8);
        assertTrue(content.contains("DIRECTIVE_FILE_PROTECTION"));
        assertTrue(content.contains("NO_BROAD_PROCESS_KILL_CHECK"));
        assertTrue(content.contains("Stop-Process -Name"));
        assertTrue(content.contains("taskkill /IM"));
        assertTrue(content.contains("Correctness"));
        assertTrue(content.contains("Compilability"));
        assertTrue(content.contains("Maintainability"));
        assertTrue(content.contains("Best_Practices"));
        assertTrue(content.contains("Readability"));
        assertTrue(content.contains("Clean_Code"));
        assertTrue(content.contains("25%"));
        assertTrue(content.contains("20%"));
        assertTrue(content.contains("15%"));
        assertTrue(content.contains("10%"));
        assertTrue(content.contains("80%"));
        assertTrue(content.contains("CODE_APPROVED"));
        assertTrue(content.contains("CODE_REJECTED"));
    }

    @Test
    void perFileParityNegativeGuardsHold() throws IOException {
        String judge = Files.readString(Path.of("rules/JUDGE.md"), StandardCharsets.UTF_8);
        String reviewer = Files.readString(Path.of("rules/CODE_REVIEWER.md"), StandardCharsets.UTF_8);
        assertFalse(judge.contains("NO_BROAD_PROCESS_KILL_CHECK"), "R4-D: CODE_REVIEWER only");
        assertFalse(reviewer.contains("DOCUMENTATION_UPDATE_CHECK"), "R4-D: JUDGE only");
        assertFalse(reviewer.contains("DO NOT set AGENT_PAUSE"), "R4-D: no cross-added JUDGE line");
        assertFalse(reviewer.contains("AGENT_PAUSE"), "CODE_REVIEWER carries no pause directive");
    }

    @Test
    void allFourRuleFilesCarryRealCeilings() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertTrue(content.contains("10000"), name + " index ceiling 10000");
            assertTrue(content.contains("30000"), name + " MEMORY/dependent ceiling 30000");
            assertTrue(content.contains("50000"), name + " journal ceiling 50000");
        }
    }

    @Test
    void allFourRuleFilesCarrySendWindowAndCharMeasurement() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertTrue(content.contains("120000"), name + " send window 120000");
            assertTrue(content.contains("Measure file size in characters"), name + " measure-in-chars");
            assertTrue(content.contains("split large reads"), name + " split-large-reads");
        }
    }

    @Test
    void noFalseAgentUnavailableClaim() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertFalse(content.contains("are not available to agents"), name + " false agent/ claim");
            assertFalse(content.contains("are unavailable to agents"), name + " false agent/ claim");
            assertTrue(content.contains("The agent owns agent/"), name + " corrected agent/ accessibility");
            assertTrue(content.contains("agent/project/WIP.md"), name + " writable index");
            assertTrue(content.contains("agent/project/wip/"), name + " writable journals");
            assertTrue(content.contains("agent/project/MEMORY.md"), name + " writable MEMORY");
            assertTrue(content.contains("agent/project/memory/"), name + " writable dependents");
            assertTrue(content.contains("agent/project/PLAN.md"), name + " writable PLAN");
        }
    }

    @Test
    void stateFileLayoutPresent() throws IOException {
        for (String name : RULE_FILES) {
            String content = Files.readString(Path.of("rules", name), StandardCharsets.UTF_8);
            assertTrue(content.contains("agent/project/WIP.md"), name + " index path");
            assertTrue(content.contains("agent/project/wip/"), name + " journals path");
            assertTrue(content.contains("agent/project/MEMORY.md"), name + " MEMORY path");
            assertTrue(content.contains("agent/project/memory/"), name + " dependents path");
            assertTrue(content.contains("agent/project/PLAN.md"), name + " PLAN path");
        }
    }
}
