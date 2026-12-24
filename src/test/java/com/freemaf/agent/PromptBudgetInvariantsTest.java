package com.freemaf.agent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PromptBudgetInvariantsTest {

    private static final int INDICATOR_RESERVE_CHARS = 320;

    @Test
    void maxTotalEqualsSharedPromptBudget() {
        assertEquals(AgentConstants.PROMPT_SAFE_CAP_CHARS, AutomationLoop.MAX_TOTAL);
    }

    @Test
    void contextBudgetKeepsConfiguredCapWhenItFits() {
        assertEquals(60000, AutomationLoop.contextBudgetFor(1000, 60000));
    }

    @Test
    void contextBudgetCapsToMaxTotalMinusFixedLen() {
        int fixedLen = AutomationLoop.MAX_TOTAL - 2000;
        int budget = AutomationLoop.contextBudgetFor(fixedLen, 60000);
        assertEquals(2000, budget);
        assertTrue(budget < 60000);
    }

    @Test
    void contextBudgetFloorsAtFiveHundred() {
        int fixedLen = AutomationLoop.MAX_TOTAL + 5000;
        assertEquals(500, AutomationLoop.contextBudgetFor(fixedLen, 60000));
    }

    @Test
    void psOutputLimitIsFiftyThousand() {
        assertEquals(50000, AgentConstants.PS_OUTPUT_LIMIT_CHARS);
    }

    @Test
    void derivedBudgetTableMatchesD52AndD46() {
        assertEquals(131072, AgentConstants.QWEN_REQUEST_CAP_CHARS);
        assertEquals(120000, AgentConstants.PROMPT_SAFE_CAP_CHARS);
        assertEquals(90000, AgentConstants.CONTEXT_PACK_MAX_CHARS);
        assertEquals(10000, AgentConstants.WIP_INDEX_MAX_CHARS);
        assertEquals(30000, AgentConstants.MEMORY_MAX_CHARS);
        assertEquals(30000, AgentConstants.MEMORY_DEPENDENT_MAX_CHARS);
        assertEquals(50000, AgentConstants.PS_OUTPUT_LIMIT_CHARS);
        assertEquals(50000, AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS);
    }

    @Test
    void contextPackagerDefaultMatchesConfigDefaultAndConstant() {
        assertEquals(AgentConstants.CONTEXT_PACK_MAX_CHARS, ContextPackager.DEFAULT_MAX_CHARS);
        assertEquals(String.valueOf(AgentConstants.CONTEXT_PACK_MAX_CHARS), Config.DEFAULTS.get("context.pack.max.chars"));
    }

    @Test
    void configDefaultsStringsEqualConstants() {
        assertEquals(String.valueOf(AgentConstants.CONTEXT_PACK_MAX_CHARS), Config.DEFAULTS.get("context.pack.max.chars"));
        assertEquals(String.valueOf(AgentConstants.PS_OUTPUT_LIMIT_CHARS), Config.DEFAULTS.get("ps.output.limit_chars"));
    }

    @Test
    void firstSendFitsInsideSafeCap() {
        // DECISION [j21:P21-2] [j17:E7]: reserve-bounded envelope; first-send fixed 22317 - 71 + 320 = 22566;
        //   22566 + 90000 = 112566 <= 120000. Covers every indicator length up to the declared reserve.
        assertTrue(22317 - 71 + INDICATOR_RESERVE_CHARS + AgentConstants.CONTEXT_PACK_MAX_CHARS <= AgentConstants.PROMPT_SAFE_CAP_CHARS);
    }

    @Test
    void followUpFitsInsideSafeCap() {
        // DECISION [j21:P21-2] [j17:E7]: footnote worst 353 + 2 + 320 = 675; 675 + 50000 = 50675 <= 120000.
        assertTrue(353 + 2 + INDICATOR_RESERVE_CHARS + AgentConstants.PS_OUTPUT_LIMIT_CHARS <= AgentConstants.PROMPT_SAFE_CAP_CHARS);
    }

    @Test
    void wipThresholdFitsInsideContextBudget() {
        assertTrue(AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS <= AgentConstants.CONTEXT_PACK_MAX_CHARS);
    }

    @Test
    void safeCapBelowSiteCapWithDerivedMargin() {
        assertTrue(AgentConstants.PROMPT_SAFE_CAP_CHARS < AgentConstants.QWEN_REQUEST_CAP_CHARS);
        int margin = AgentConstants.QWEN_REQUEST_CAP_CHARS - AgentConstants.PROMPT_SAFE_CAP_CHARS;
        assertTrue(margin >= 11072);
        assertTrue(margin >= 524);
    }
    @Test
    void formatReminderFootnoteIsAsciiAndAtMost400Chars() {
        String r = PromptBuilder.FORMAT_REMINDER;
        assertTrue(r.length() > 0 && r.length() <= 400, "footnote length " + r.length());
        assertTrue(r.matches("[\\x00-\\x7F]*"), "footnote must be ASCII");
        assertTrue(r.contains("FIRST"), "must point at the first message");
        assertTrue(r.contains("rejected"), "must state the rejection consequence");
    }

    @Test
    void formatReminderNamesDirectivesAndDropsExpansion() {
        String r = PromptBuilder.FORMAT_REMINDER;
        assertTrue(r.contains("[ROLE]"));
        assertTrue(r.contains("PowerShell"));
        assertTrue(r.contains("USER_MSG"));
        assertTrue(r.contains("AGENT_PAUSE"));
        assertTrue(r.contains("WIP.md"));
        assertFalse(r.contains("WRONG"), "WRONG expansion deleted");
        assertFalse(r.contains("CORRECT"), "CORRECT expansion deleted");
    }

    @Test
    void wipSizeIndicatorCarriesCountAndThreshold() {
        String s = PromptBuilder.wipSizeIndicator(12345);
        assertTrue(s.contains("12345"), "count present");
        assertTrue(s.contains(String.valueOf(AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS)), "threshold from constant");
        assertTrue(s.matches("[\\x00-\\x7F]*"), "ASCII");
        assertFalse(s.contains("\n"), "one line");
        assertFalse(s.contains("\r"), "one line");
    }

    @Test
    void wipSizeIndicatorZeroCaseAndThresholdSource() {
        String z = PromptBuilder.wipSizeIndicator(0);
        assertTrue(z.contains("0 chars"), "zero case");
        String n = PromptBuilder.wipSizeIndicator(-5);
        assertTrue(n.contains("0 chars"), "negative clamped to zero");
        int thr = AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS;
        assertTrue(z.contains("above " + thr + " chars"), "threshold source is AgentConstants");
    }

    @Test
    void wipSizeIndicatorLengthBounded() {
        int[] counts = {0, 12345, 9999999};
        for (int c : counts) {
            String s = PromptBuilder.wipSizeIndicator(c);
            assertTrue(s.length() <= INDICATOR_RESERVE_CHARS, "indicator length " + s.length() + " at count " + c);
        }
    }

    @Test
    void wipSizeIndicatorCarriesWindowAndAllCeilings() {
        String s = PromptBuilder.wipSizeIndicator(12345);
        assertTrue(s.contains("send window " + AgentConstants.PROMPT_SAFE_CAP_CHARS + " chars"), "send window from constant");
        assertTrue(s.contains("above " + AgentConstants.WIP_INDEX_MAX_CHARS + " chars"), "index ceiling from constant");
        assertTrue(s.contains("above " + AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS + " chars"), "journal ceiling from constant");
        assertTrue(s.contains("MEMORY " + AgentConstants.MEMORY_MAX_CHARS), "MEMORY ceiling from constant");
        assertTrue(s.contains("dependent " + AgentConstants.MEMORY_DEPENDENT_MAX_CHARS), "dependent ceiling from constant");
        assertTrue(s.contains("measure file size in chars"), "character measurement advice");
        assertTrue(s.contains("split large reads"), "split large reads advice");
    }


    @Test
    void restartPromptFitsInsideSafeCap() {
        // DECISION [j21:P21-6]: footnote worst 353 + 2 + 320 = 675; 675 + 90000 = 90675 <= 120000.
        assertTrue(353 + 2 + INDICATOR_RESERVE_CHARS + AgentConstants.CONTEXT_PACK_MAX_CHARS <= AgentConstants.PROMPT_SAFE_CAP_CHARS);
    }
}
