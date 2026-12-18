package com.freemaf.agent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PromptBudgetInvariantsTest {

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
        assertEquals(60000, AgentConstants.CONTEXT_PACK_MAX_CHARS);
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
    void contextPlusStdoutFitsInsideSafeCap() {
        assertTrue(AgentConstants.CONTEXT_PACK_MAX_CHARS + AgentConstants.PS_OUTPUT_LIMIT_CHARS <= AgentConstants.PROMPT_SAFE_CAP_CHARS);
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
}
