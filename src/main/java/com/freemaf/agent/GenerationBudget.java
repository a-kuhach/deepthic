package com.freemaf.agent;
/**
 * Pure generation-budget arithmetic for one (instance + account) pair.
 * Budget 15 + 15 + 15 = 45 per account (S7 three-tier policy: Qwen4-Max 1-15,
 * Qwen3.8-Max 16-30, Qwen3.8-Omni-Flash 31-45). Scheduled model selections at
 * open, before 16 and before 31. Warnings precede generations 43, 44 and 45.
 * Pure arithmetic only, with no I/O and no framework dependency.
 */
// DECISIONS D6 + D7 + D21 + D26 + D43 + D48 [j01], D50 [j02] and the S7 budget
//   widening [j14:A14-DEFAULTS-ACCEPTED-20261221, j15:S7-7.1-OPEN] govern this engine.
//   The S7 epic SUPERSEDES the closed-epic 30-generation prose: TOTAL_BUDGET is now 45
//   (three tiers of 15), FIRST_WARNING_AT is 43, and modelSelectionDue fires at both
//   16 and 31. Callers must not hardcode tier numbers; use this class as the single source.
public final class GenerationBudget {

    public static final int PHASE_BUDGET = 15;
    public static final int TOTAL_BUDGET = 45;
    public static final int MODEL_SWITCH_AT = 16;
    public static final int TIER3_SWITCH_AT = 31;
    public static final int FIRST_WARNING_AT = 43;

    /** D26 and TASK section 3: resume in place only when MORE than this many generations remain. */
    private static final int RESUME_MIN_REMAINING = 10;

    /** Warning kinds prepended to the sends that become generations 43, 44 and 45. */
    public enum Warning { NONE, THREE_LEFT, TWO_LEFT, FINAL }

    private GenerationBudget() {}

    /** Tier number for the given generation: 1 (1-15), 2 (16-30), 3 (31-45). Clamped above. */
    public static int tierForGeneration(int generation) {
        int g = Math.max(1, generation);
        if (g <= PHASE_BUDGET) return 1;
        if (g <= 2 * PHASE_BUDGET) return 2;
        return 3;
    }

    /** True when the given generation runs on a fallback model (tier 2 or tier 3). */
    public static boolean phaseIsFallback(int generation) {
        return generation >= MODEL_SWITCH_AT;
    }

    // DECISION D76 [j13:S6-6.3.2-R3-APPROVAL] - warningFor returns FINAL only at
    //   exactly TOTAL_BUDGET and NONE above it. Defense-in-depth for D75.
    //   S7 [j15:S7-7.1-OPEN]: schedule moved from 28/29/30 to 43/44/45.
    /** Warning for the send that becomes nextGeneration: WARNING at 43/44, FINAL at 45, NONE above. */
    public static Warning warningFor(int nextGeneration) {
        if (nextGeneration > TOTAL_BUDGET) return Warning.NONE;
        if (nextGeneration == TOTAL_BUDGET) return Warning.FINAL;
        if (nextGeneration == TOTAL_BUDGET - 1) return Warning.TWO_LEFT;
        if (nextGeneration == FIRST_WARNING_AT) return Warning.THREE_LEFT;
        return Warning.NONE;
    }

    /** Regeneration is forbidden from the send carrying the first warning (D48 ban zone, now 43-45). */
    public static boolean regenerationAllowed(int generation) {
        return generation < FIRST_WARNING_AT;
    }

    /** Scheduled model selection is due before generation 16 (tier 2) and before generation 31 (tier 3). */
    public static boolean modelSelectionDue(int nextGeneration) {
        return nextGeneration == MODEL_SWITCH_AT || nextGeneration == TIER3_SWITCH_AT;
    }

    /** Generations left in the account budget, clamped at zero. */
    public static int remaining(int generations) {
        int left = TOTAL_BUDGET - Math.max(0, generations);
        return Math.max(0, left);
    }

    /**
     * R2-E banner alignment: raise the counter to the END of the tier that the given
     * generation belongs to (15 in tier 1, 30 in tier 2, 45 in tier 3). Never decreases.
     */
    public static int alignToPhaseEnd(int generations) {
        int used = Math.max(0, generations);
        int tier = tierForGeneration(used);
        int end = tier * PHASE_BUDGET;
        return Math.max(used, end);
    }

    /** The hard 45-generation deadline is reached, so the session must be force-closed (D21). */
    public static boolean forceCloseRequired(int generations) {
        return generations >= TOTAL_BUDGET;
    }

    /** D26: a dropped session resumes in place only when MORE than ten generations remain. */
    public static boolean resumeInPlaceAllowed(int remainingGenerations) {
        return remainingGenerations > RESUME_MIN_REMAINING;
    }
}
