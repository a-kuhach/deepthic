package com.freemaf.agent;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
/** Pure unit locks for the generation budget arithmetic (S2 chunk 2, step 2.4.1). */
class GenerationBudgetTest {
    @Test
    void budgetConstantsAreFrozen() {
        assertEquals(15, GenerationBudget.PHASE_BUDGET);
        assertEquals(30, GenerationBudget.TOTAL_BUDGET);
        assertEquals(16, GenerationBudget.MODEL_SWITCH_AT);
        assertEquals(28, GenerationBudget.FIRST_WARNING_AT);
    }
    @Test
    void warningIsNoneBelowTheFirstWarningGeneration() {
        for (int g = 0; g <= 27; g++) {
            assertEquals(GenerationBudget.Warning.NONE, GenerationBudget.warningFor(g));
        }
    }
    @Test
    void warningScheduleFiresAt28And29And30() {
        assertEquals(GenerationBudget.Warning.THREE_LEFT, GenerationBudget.warningFor(28));
        assertEquals(GenerationBudget.Warning.TWO_LEFT, GenerationBudget.warningFor(29));
        assertEquals(GenerationBudget.Warning.FINAL, GenerationBudget.warningFor(30));
    }
    @Test
    void warningStaysFinalBeyondTheBudget() {
        assertEquals(GenerationBudget.Warning.FINAL, GenerationBudget.warningFor(31));
        assertEquals(GenerationBudget.Warning.FINAL, GenerationBudget.warningFor(45));
    }
    @Test
    void regenerationIsAllowedUntilTheFirstWarning() {
        assertTrue(GenerationBudget.regenerationAllowed(27));
        for (int g = 1; g <= 27; g++) {
            assertTrue(GenerationBudget.regenerationAllowed(g));
        }
    }
    @Test
    void regenerationIsForbiddenInsideTheBanZone() {
        assertFalse(GenerationBudget.regenerationAllowed(28));
        assertFalse(GenerationBudget.regenerationAllowed(29));
        assertFalse(GenerationBudget.regenerationAllowed(30));
        assertFalse(GenerationBudget.regenerationAllowed(31));
    }
    @Test
    void modelSelectionIsDueOnlyAtSixteen() {
        for (int g = 1; g <= 30; g++) {
            if (g == 16) {
                assertTrue(GenerationBudget.modelSelectionDue(g));
            } else {
                assertFalse(GenerationBudget.modelSelectionDue(g));
            }
        }
    }
    @Test
    void remainingIsZeroAtTheBudgetEnd() {
        assertEquals(30, GenerationBudget.remaining(0));
        assertEquals(15, GenerationBudget.remaining(15));
        assertEquals(0, GenerationBudget.remaining(30));
        assertEquals(0, GenerationBudget.remaining(40));
    }
    @Test
    void alignToPhaseEndNeverDecreases() {
        for (int g = 0; g <= 40; g++) {
            assertTrue(GenerationBudget.alignToPhaseEnd(g) >= g);
        }
    }
    @Test
    void alignToPhaseEndRaisesToTheCurrentPhaseEnd() {
        assertEquals(15, GenerationBudget.alignToPhaseEnd(3));
        assertEquals(15, GenerationBudget.alignToPhaseEnd(14));
        assertEquals(15, GenerationBudget.alignToPhaseEnd(15));
        assertEquals(30, GenerationBudget.alignToPhaseEnd(16));
        assertEquals(30, GenerationBudget.alignToPhaseEnd(20));
        assertEquals(30, GenerationBudget.alignToPhaseEnd(30));
    }
    @Test
    void forceCloseIsRequiredAtTheHardDeadline() {
        assertFalse(GenerationBudget.forceCloseRequired(29));
        assertTrue(GenerationBudget.forceCloseRequired(30));
        assertTrue(GenerationBudget.forceCloseRequired(31));
    }
    @Test
    void resumeInPlaceBoundaryIsElevenVersusTen() {
        assertTrue(GenerationBudget.resumeInPlaceAllowed(11));
        assertFalse(GenerationBudget.resumeInPlaceAllowed(10));
        assertFalse(GenerationBudget.resumeInPlaceAllowed(0));
        assertTrue(GenerationBudget.resumeInPlaceAllowed(30));
    }
    @Test
    void phaseIsFallbackStartsAtSixteen() {
        assertFalse(GenerationBudget.phaseIsFallback(15));
        assertTrue(GenerationBudget.phaseIsFallback(16));
        for (int g = 1; g <= 15; g++) {
            assertFalse(GenerationBudget.phaseIsFallback(g));
        }
        for (int g = 16; g <= 30; g++) {
            assertTrue(GenerationBudget.phaseIsFallback(g));
        }
    }
}
