package com.freemaf.agent;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
/** Pure unit locks for the generation budget arithmetic (S7 three-tier policy). */
class GenerationBudgetTest {
    @Test
    void budgetConstantsAreFrozen() {
        assertEquals(15, GenerationBudget.PHASE_BUDGET);
        assertEquals(45, GenerationBudget.TOTAL_BUDGET);
        assertEquals(16, GenerationBudget.MODEL_SWITCH_AT);
        assertEquals(31, GenerationBudget.TIER3_SWITCH_AT);
        assertEquals(43, GenerationBudget.FIRST_WARNING_AT);
    }
    @Test
    void warningIsNoneBelowTheFirstWarningGeneration() {
        for (int g = 0; g <= 42; g++) {
            assertEquals(GenerationBudget.Warning.NONE, GenerationBudget.warningFor(g));
        }
    }
    @Test
    void warningScheduleFiresAt43And44And45() {
        assertEquals(GenerationBudget.Warning.THREE_LEFT, GenerationBudget.warningFor(43));
        assertEquals(GenerationBudget.Warning.TWO_LEFT, GenerationBudget.warningFor(44));
        assertEquals(GenerationBudget.Warning.FINAL, GenerationBudget.warningFor(45));
    }
    @Test
    void warningIsNoneBeyondTheBudget() {
        assertEquals(GenerationBudget.Warning.NONE, GenerationBudget.warningFor(31));
        assertEquals(GenerationBudget.Warning.NONE, GenerationBudget.warningFor(46));
    }
    @Test
    void regenerationIsAllowedUntilTheFirstWarning() {
        assertTrue(GenerationBudget.regenerationAllowed(42));
        for (int g = 1; g <= 42; g++) {
            assertTrue(GenerationBudget.regenerationAllowed(g));
        }
    }
    @Test
    void regenerationIsForbiddenInsideTheBanZone() {
        assertFalse(GenerationBudget.regenerationAllowed(43));
        assertFalse(GenerationBudget.regenerationAllowed(44));
        assertFalse(GenerationBudget.regenerationAllowed(45));
        assertFalse(GenerationBudget.regenerationAllowed(46));
    }
    @Test
    void modelSelectionIsDueAtSixteenAndThirtyOne() {
        for (int g = 1; g <= 45; g++) {
            if (g == 16 || g == 31) {
                assertTrue(GenerationBudget.modelSelectionDue(g));
            } else {
                assertFalse(GenerationBudget.modelSelectionDue(g));
            }
        }
    }
    @Test
    void remainingIsZeroAtTheBudgetEnd() {
        assertEquals(45, GenerationBudget.remaining(0));
        assertEquals(30, GenerationBudget.remaining(15));
        assertEquals(15, GenerationBudget.remaining(30));
        assertEquals(0, GenerationBudget.remaining(45));
        assertEquals(0, GenerationBudget.remaining(50));
    }
    @Test
    void alignToPhaseEndNeverDecreases() {
        for (int g = 0; g <= 50; g++) {
            assertTrue(GenerationBudget.alignToPhaseEnd(g) >= g);
        }
    }
    @Test
    void alignToPhaseEndRaisesToTheCurrentTierEnd() {
        assertEquals(15, GenerationBudget.alignToPhaseEnd(3));
        assertEquals(15, GenerationBudget.alignToPhaseEnd(14));
        assertEquals(15, GenerationBudget.alignToPhaseEnd(15));
        assertEquals(30, GenerationBudget.alignToPhaseEnd(16));
        assertEquals(30, GenerationBudget.alignToPhaseEnd(20));
        assertEquals(30, GenerationBudget.alignToPhaseEnd(30));
        assertEquals(45, GenerationBudget.alignToPhaseEnd(31));
        assertEquals(45, GenerationBudget.alignToPhaseEnd(40));
        assertEquals(45, GenerationBudget.alignToPhaseEnd(45));
    }
    @Test
    void forceCloseIsRequiredAtTheHardDeadline() {
        assertFalse(GenerationBudget.forceCloseRequired(44));
        assertTrue(GenerationBudget.forceCloseRequired(45));
        assertTrue(GenerationBudget.forceCloseRequired(46));
    }
    @Test
    void resumeInPlaceBoundaryIsElevenVersusTen() {
        assertTrue(GenerationBudget.resumeInPlaceAllowed(11));
        assertFalse(GenerationBudget.resumeInPlaceAllowed(10));
        assertFalse(GenerationBudget.resumeInPlaceAllowed(0));
        assertTrue(GenerationBudget.resumeInPlaceAllowed(45));
    }
    @Test
    void phaseIsFallbackStartsAtSixteen() {
        assertFalse(GenerationBudget.phaseIsFallback(15));
        assertTrue(GenerationBudget.phaseIsFallback(16));
        for (int g = 1; g <= 15; g++) {
            assertFalse(GenerationBudget.phaseIsFallback(g));
        }
        for (int g = 16; g <= 45; g++) {
            assertTrue(GenerationBudget.phaseIsFallback(g));
        }
    }
    @Test
    void tierForGenerationBoundaries() {
        assertEquals(1, GenerationBudget.tierForGeneration(1));
        assertEquals(1, GenerationBudget.tierForGeneration(15));
        assertEquals(2, GenerationBudget.tierForGeneration(16));
        assertEquals(2, GenerationBudget.tierForGeneration(30));
        assertEquals(3, GenerationBudget.tierForGeneration(31));
        assertEquals(3, GenerationBudget.tierForGeneration(45));
        assertEquals(3, GenerationBudget.tierForGeneration(46));
    }
}
