package com.freemaf.agent;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class AutomationLoopOutputGateTest {

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) { sb.append(c); }
        return sb.toString();
    }

    @Test
    void combinedAtLimitIsNotSuppressed() {
        // DECISION [j21:P21-3]: boundary is strictly greater-than; total == limit is delivered.
        String stdout = repeat('a', 30000);
        String stderr = repeat('b', 20000);
        ExecutionResult r = new ExecutionResult(stdout, stderr, 0);
        assertFalse(AutomationLoop.outputTooLarge(r, 50000), "combined == limit must not be suppressed");
    }

    @Test
    void combinedOverLimitIsSuppressed() {
        String stdout = repeat('a', 30000);
        String stderr = repeat('b', 20001);
        ExecutionResult r = new ExecutionResult(stdout, stderr, 0);
        assertTrue(AutomationLoop.outputTooLarge(r, 50000), "combined == limit+1 must be suppressed");
    }

    @Test
    void stderrAloneOverLimitIsSuppressed() {
        // DECISION [j21:P21-3] [RESULT C4/C8]: stderr was previously ungated.
        ExecutionResult r = new ExecutionResult("", repeat('e', 50001), 0);
        assertTrue(AutomationLoop.outputTooLarge(r, 50000), "oversized stderr alone must be suppressed");
    }

    @Test
    void nullStreamsAreZero() {
        ExecutionResult r = new ExecutionResult(null, null, 0);
        assertFalse(AutomationLoop.outputTooLarge(r, 0), "null streams count as zero; 0 > 0 is false");
        assertFalse(AutomationLoop.outputTooLarge(r, 50000), "null streams well under any positive limit");
    }

    @Test
    void warningIsAsciiAndBounded() {
        ExecutionResult r = new ExecutionResult("out", "err", 0);
        String w = AutomationLoop.buildOutputLimitWarning(r, 50000);
        assertTrue(w.matches("[\\x00-\\x7F]*"), "warning must be ASCII");
        assertTrue(w.length() <= 1200, "warning length " + w.length() + " must be <= 1200");
    }

    @Test
    void warningNamesBothStreamsAndLimit() {
        ExecutionResult r = new ExecutionResult("12345", "123", 0);
        String w = AutomationLoop.buildOutputLimitWarning(r, 50000);
        assertTrue(w.contains("stdout=5 chars"), "stdout size");
        assertTrue(w.contains("stderr=3 chars"), "stderr size");
        assertTrue(w.contains("combined=8 chars"), "combined size");
        assertTrue(w.contains("limit=50000 chars"), "limit");
        assertTrue(w.contains("suppressed"), "suppressed statement");
    }

    @Test
    void warningStatesSendWindow() {
        ExecutionResult r = new ExecutionResult("", "", 0);
        String w = AutomationLoop.buildOutputLimitWarning(r, 50000);
        assertTrue(w.contains("send window is " + AgentConstants.PROMPT_SAFE_CAP_CHARS + " chars"), "send window from constant");
    }

    @Test
    void warningCorrectsAgentPathClaim() {
        ExecutionResult r = new ExecutionResult("", "", 0);
        String w = AutomationLoop.buildOutputLimitWarning(r, 50000);
        assertTrue(w.contains("agent owns agent/"), "corrected agent path claim");
        assertTrue(w.contains("agent/project/WIP.md"), "WIP.md");
        assertTrue(w.contains("agent/project/wip/"), "wip/");
        assertTrue(w.contains("agent/project/MEMORY.md"), "MEMORY.md");
        assertTrue(w.contains("agent/project/memory/"), "memory/");
        assertTrue(w.contains("agent/project/PLAN.md"), "PLAN.md");
    }

    @Test
    void warningAdvisesCharacterMeasurement() {
        ExecutionResult r = new ExecutionResult("", "", 0);
        String w = AutomationLoop.buildOutputLimitWarning(r, 50000);
        assertTrue(w.contains("[System.IO.File]::ReadAllText($p).Length"), "character measurement advice");
        assertTrue(w.contains("Get-ChildItem Length reports bytes"), "byte warning");
    }
}
