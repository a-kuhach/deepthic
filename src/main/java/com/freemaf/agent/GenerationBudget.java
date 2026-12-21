package com.freemaf.agent;
/**
 * Pure generation-budget arithmetic for one (instance + account) pair (S2 chunk 2, step 2.4.1).
 * Budget 15 + 15 = 30 per account (D6, TASK section 4). The scheduled model switch happens before
 * generation 16 (D29, D30). Warnings precede generations 28, 29 and 30 (D7, D43, D48).
 * A generation is a 1-based number within the account session: 1..15 run on Qwen4-Max and
 * 16..30 run on Qwen3.8-Max. Pure arithmetic only, with no I/O and no framework dependency.
 */
// DECISIONS D6 + D7 + D21 + D26 + D43 + D48 [j01] and D50 [j02] govern this pure budget engine:
//   D6: 15 Qwen4-Max then 15 Qwen3.8-Max generations per account, 30 total, model switch at 16.
//   D7: warnings fire before generations 28, 29 and 30 of the active account.
//   D43 + D48: regeneration is forbidden from the first warning send; the rejection send consumes one.
//   D21: a missed hard deadline force-closes the session and starts a new one with WIP and MEMORY.
//   D26: a dropped session resumes in place only while more than 10 generations remain.
//   D50: the migration START/CONFIRM protocol is adapted to this 30-generation budget.
//   The counters that feed these constants live in the S2 engine; the values here are frozen policy.
public final class GenerationBudget {

    public static final int PHASE_BUDGET = 15;
    public static final int TOTAL_BUDGET = 30;
    public static final int MODEL_SWITCH_AT = 16;
    public static final int FIRST_WARNING_AT = 28;

    /** D26 and TASK section 3: resume in place only when MORE than this many generations remain. */
    private static final int RESUME_MIN_REMAINING = 10;

    /** Warning kinds prepended to the sends that become generations 28, 29 and 30. */
    public enum Warning { NONE, THREE_LEFT, TWO_LEFT, FINAL }

    private GenerationBudget() {}

    /** True when the given generation runs on the fallback model Qwen3.8-Max (16..30). */
    public static boolean phaseIsFallback(int generation) {
        return generation >= MODEL_SWITCH_AT;
    }

    // DECISION D76 [j13:S6-6.3.2-R3-APPROVAL] - warningFor returned FINAL for every generation at or
    //   above 30, so a bypassed gate still injected a FINAL warning at 31/32/33. Warnings are the
    //   28/29/30 schedule only; above the budget the schedule returns NONE. Defense-in-depth for D75.
    //   Supersedes the S6 no-Java-edit wording (user approval 2026-12-21).
    /** Warning for the send that becomes nextGeneration: NONE below 28 and above 30, FINAL at exactly 30. */
    public static Warning warningFor(int nextGeneration) {
        if (nextGeneration > TOTAL_BUDGET) return Warning.NONE;
        if (nextGeneration == TOTAL_BUDGET) return Warning.FINAL;
        if (nextGeneration == TOTAL_BUDGET - 1) return Warning.TWO_LEFT;
        if (nextGeneration == FIRST_WARNING_AT) return Warning.THREE_LEFT;
        return Warning.NONE;
    }

    /** Regeneration is forbidden from the send carrying the first warning (D48 ban zone). */
    public static boolean regenerationAllowed(int generation) {
        return generation < FIRST_WARNING_AT;
    }

    /** The scheduled switch to Qwen3.8-Max is due exactly before generation 16 (D29, D30). */
    public static boolean modelSelectionDue(int nextGeneration) {
        return nextGeneration == MODEL_SWITCH_AT;
    }

    /** Generations left in the account budget, clamped at zero. */
    public static int remaining(int generations) {
        int left = TOTAL_BUDGET - Math.max(0, generations);
        return Math.max(0, left);
    }

    /**
     * R2-E banner alignment: raise the counter to the END of the phase that the given generation
     * belongs to (15 in the Qwen4-Max phase, 30 in the Qwen3.8-Max phase). Never decreases.
     */
    public static int alignToPhaseEnd(int generations) {
        int used = Math.max(0, generations);
        int end = PHASE_BUDGET;
        if (phaseIsFallback(used)) end = TOTAL_BUDGET;
        return Math.max(used, end);
    }

    /** The hard 30-generation deadline is reached, so the session must be force-closed (D21). */
    public static boolean forceCloseRequired(int generations) {
        return generations >= TOTAL_BUDGET;
    }

    /** D26: a dropped session resumes in place only when MORE than ten generations remain. */
    public static boolean resumeInPlaceAllowed(int remainingGenerations) {
        return remainingGenerations > RESUME_MIN_REMAINING;
    }
}
