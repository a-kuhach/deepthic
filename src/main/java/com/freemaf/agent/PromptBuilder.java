
package com.freemaf.agent;

// DECISIONS governing this prompt builder (journals under agent/project/wip/, catalog agent/project/WIP.md):
//   D34 [j01]: only a hard rule of exactly one copyable block remains; the more-than-100-chars-after-block
//   rule is dropped, so FORMAT_REMINDER is a short footnote pointing at the first-message formatting rules.
//   D46 [j01]: a WIP-size indicator line reaches EVERY message, built from wipCharCount and the threshold.
//   The footnote is an ASCII string bounded at 400 chars (planner rule R4-G of the S4 plan); the wrong/correct
//   expansion was deleted as a planned deletion, superseded under D34.
//   DECISION A6 [j17:S9-LEAN] - four-argument build had zero callers in the S9 census; removed as dead code.
public final class PromptBuilder {

    public static final String FORMAT_REMINDER =
            "### FORMAT_REMINDER" + System.lineSeparator()
            + "Violating responses are rejected. Obey the formatting rules in the FIRST message of this chat:"
            + " [ROLE] first line; exactly one fenced PowerShell block; Write-Output \"ROLE: ...\" first inside;"
            + " nothing outside the block; single-line USER_MSG every send; WIP.md updated in the same block;"
            + " blocking question = USER_MSG + AGENT_PAUSE pair.";

    private PromptBuilder() {}

    public static String buildFollowUp(String formatReminder, String payload) {

        StringBuilder sb = new StringBuilder();

        if (payload != null && !payload.isBlank()) {

            sb.append(payload).append(System.lineSeparator());

        }

        if (formatReminder != null && !formatReminder.isBlank()) {

            sb.append(formatReminder);

        }

        return sb.toString();

    }

    public static String wipSizeIndicator(int chars) {
        int safe = Math.max(0, chars);
        return "[WIP size: " + safe + " chars; compact agent/project/WIP.md above "
                + AgentConstants.WIP_INDEX_MAX_CHARS + " chars and each journal above "
                + AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS + " chars; send window "
                + AgentConstants.PROMPT_SAFE_CAP_CHARS + " chars; ceilings: MEMORY "
                + AgentConstants.MEMORY_MAX_CHARS + ", dependent "
                + AgentConstants.MEMORY_DEPENDENT_MAX_CHARS
                + "; measure file size in chars with a PS script before reading; split large reads]";
    }

}
