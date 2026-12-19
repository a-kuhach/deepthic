
package com.freemaf.agent;

// DECISIONS governing this prompt builder (journals under agent/project/wip/, catalog agent/project/WIP.md):
//   D34 [j01]: only a hard rule of exactly one copyable block remains; the more-than-100-chars-after-block
//   rule is dropped, so FORMAT_REMINDER is a short footnote pointing at the first-message formatting rules.
//   D46 [j01]: a WIP-size indicator line reaches EVERY message, built from wipCharCount and the threshold.
//   The footnote is an ASCII string bounded at 400 chars (planner rule R4-G of the S4 plan); the wrong/correct
//   expansion was deleted as a planned deletion, superseded under D34.
public final class PromptBuilder {

    public static final String FORMAT_REMINDER =
            "### FORMAT_REMINDER" + System.lineSeparator()
            + "Violating responses are rejected. Obey the formatting rules in the FIRST message of this chat:"
            + " [ROLE] first line; exactly one fenced PowerShell block; Write-Output \"ROLE: ...\" first inside;"
            + " nothing outside the block; single-line USER_MSG every send; WIP.md updated in the same block;"
            + " blocking question = USER_MSG + AGENT_PAUSE pair.";

    private PromptBuilder() {}

    public static String build(String systemInstruction, String context, String userMessage, String scriptLog) {

        StringBuilder sb = new StringBuilder();

        if (systemInstruction != null && !systemInstruction.isBlank()) {

            sb.append("### SYSTEM_INSTRUCTION").append(System.lineSeparator());

            sb.append(systemInstruction).append(System.lineSeparator());

        }

        if (context != null && !context.isBlank()) {

            sb.append("### CONTEXT").append(System.lineSeparator());

            sb.append(context).append(System.lineSeparator());

        }

        if (userMessage != null && !userMessage.isBlank()) {

            sb.append("### USER_MESSAGE").append(System.lineSeparator());

            sb.append(userMessage).append(System.lineSeparator());

        }

        if (scriptLog != null && !scriptLog.isBlank()) {

            sb.append("### SCRIPT_EXECUTION_LOG").append(System.lineSeparator());

            sb.append(scriptLog).append(System.lineSeparator());

        }

        sb.append(FORMAT_REMINDER);

        return sb.toString();

    }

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
                + AgentConstants.WIP_COMPACTION_THRESHOLD_CHARS + " chars]";
    }

}
