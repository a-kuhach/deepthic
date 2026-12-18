
package com.freemaf.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ResponseParserTest {

    @Test

    void extractsRole() {

        assertEquals("EXECUTOR", ResponseParser.extractRole("[EXECUTOR]\n```\ncode\n```"));

        assertEquals("", ResponseParser.extractRole("no role here"));

    }

    @Test

    void detectsUserChat() {

        assertTrue(ResponseParser.isUserChat("USER_CHAT: hello"));

        assertFalse(ResponseParser.isUserChat("```\ncode\n```"));

    }

    @Test

    void extractsUserChat() {

        // Original extractUserChat strips the raw and returns the tail after USER_CHAT:

        String r = ResponseParser.extractUserChat("USER_CHAT: hello\nworld");

        assertEquals("hello\nworld", r);

    }

    @Test

    void detectsValidScript() {

        assertTrue(ResponseParser.isValidScript("```\nWrite-Output \"ROLE: EXECUTOR\"\n```"));

    }

    @Test

    void rejectsScriptWithRawMarker() {

        assertFalse(ResponseParser.isValidScript("```\nUSER_MSG: hi\n```"));

    }

    @Test

    void rejectsScriptWithSingleFence() {

        assertFalse(ResponseParser.isValidScript("```\nonly open"));

    }

    @Test

    void extractsScript() {

        String s = ResponseParser.extractScript("[EXECUTOR]\n```\nWrite-Output 1\n```");

        assertTrue(s.contains("Write-Output 1"));

    }

    @Test

    void nullInputIsSafe() {

        assertEquals("", ResponseParser.extractRole(null));

        assertFalse(ResponseParser.isUserChat(null));

        assertFalse(ResponseParser.isValidScript(null));

        assertThrows(IllegalArgumentException.class, () -> ResponseParser.extractUserChat(null));

    }

    @Test

    void userChatIgnoresRole() {

        // Original isUserChat checks only raw.strip().startsWith("USER_CHAT:") — role prefix breaks it.

        String r = "[ANALYST]" + System.lineSeparator() + "USER_CHAT: question";

        assertFalse(ResponseParser.isUserChat(r));

    }

    @Test

    void scriptWithRoleInsideDoesNotTripRawMarkerCheck() {

        assertTrue(ResponseParser.isValidScript("[EXECUTOR]\n```\nWrite-Output \"ROLE: EXECUTOR\"\n```"));

    }

    @Test

    void emptyFencedBlockIsRejected() {

        // S2.2 / AUD-69: empty / whitespace-only fenced body is rejected.

        assertFalse(ResponseParser.isValidScript("```\n```"));

    }


    @Test
    void migrationConfirmBareWithoutFenceIsRejected() {
        assertFalse(ResponseParser.isValidMigrationConfirm("AGENT_SESSION_MIGRATE_CONFIRM: ok"));
        assertFalse(ResponseParser.isValidMigrationConfirm("AGENT_SESSION_MIGRATE_CONFIRM"));
    }

    @Test
    void migrationConfirmFencedFormIsAccepted() {
        String fence = "```";
        String wrapped = fence + System.lineSeparator()
                + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: ok\"" + System.lineSeparator() + fence;
        assertTrue(ResponseParser.isValidMigrationConfirm(wrapped));
        String bareInside = fence + System.lineSeparator()
                + "AGENT_SESSION_MIGRATE_CONFIRM: ok" + System.lineSeparator() + fence;
        assertTrue(ResponseParser.isValidMigrationConfirm(bareInside));
    }

    @Test
    void migrationConfirmRejectedWhenStartAlsoPresent() {
        String fence = "```";
        String r = fence + System.lineSeparator()
                + "Write-Output \"AGENT_SESSION_MIGRATE_START: x\"" + System.lineSeparator()
                + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: y\"" + System.lineSeparator() + fence;
        assertFalse(ResponseParser.isValidMigrationConfirm(r));
    }

    @Test
    void migrationConfirmRejectedWhenMultipleConfirms() {
        String fence = "```";
        String r = fence + System.lineSeparator()
                + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: a\"" + System.lineSeparator()
                + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: b\"" + System.lineSeparator() + fence;
        assertFalse(ResponseParser.isValidMigrationConfirm(r));
    }

    @Test
    void migrationConfirmNullIsSafe() {
        assertFalse(ResponseParser.isValidMigrationConfirm(null));
        assertFalse(ResponseParser.isValidMigrationConfirm(""));
    }

    @Test
    void isValidScriptRejectsRawMigrationStart() {
        assertFalse(ResponseParser.isValidScript("AGENT_SESSION_MIGRATE_START: prep"));
    }

    @Test
    void isValidScriptRejectsRawMigrationConfirm() {
        assertFalse(ResponseParser.isValidScript("AGENT_SESSION_MIGRATE_CONFIRM: done"));
    }

    @Test

    void rawMarkerInsideSingleHereStringIsExempt() {

        String r = "```" + System.lineSeparator()

                + "@'" + System.lineSeparator()

                + "USER_MSG: inside" + System.lineSeparator()

                + "'@" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void rawMarkerInsideDoubleHereStringIsExempt() {

        String r = "```" + System.lineSeparator()

                + "@\"" + System.lineSeparator()

                + "AGENT_STOP: inside" + System.lineSeparator()

                + "\"@" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void rawMarkerInsideSingleLineCommentIsExempt() {

        String r = "```" + System.lineSeparator()

                + "# USER_MSG: note" + System.lineSeparator()

                + "Write-Output 1" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void rawMarkerOnSameLineAsBlockCommentIsNotDetected() {

        String r = "```" + System.lineSeparator()

                + "<# USER_MSG: hidden #>" + System.lineSeparator()

                + "Write-Output 1" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void rawMarkerOnOwnLineInsideBlockCommentIsDetected() {

        String r = "```" + System.lineSeparator()

                + "<#" + System.lineSeparator()

                + "USER_MSG: visible" + System.lineSeparator()

                + "#>" + System.lineSeparator()

                + "```";

        assertFalse(ResponseParser.isValidScript(r));

    }



    @Test

    void bareUserMsgMarkerIsDetected() {

        assertFalse(ResponseParser.isValidScript("USER_MSG: ready"));

    }



    @Test

    void writeOutputUserMsgMarkerIsNotRawMarker() {

        String r = "```" + System.lineSeparator()

                + "Write-Output \"USER_MSG: ready\"" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void unclosedHereStringIsExemptToEof() {

        String r = "```" + System.lineSeparator()

                + "@'" + System.lineSeparator()

                + "USER_MSG: never closed" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void hereStringNotClosedWithLeadingWhitespace() {

        String r = "```" + System.lineSeparator()

                + "@'" + System.lineSeparator()

                + "USER_MSG: inside" + System.lineSeparator()

                + "  '@" + System.lineSeparator()

                + "```";

        assertTrue(ResponseParser.isValidScript(r));

    }



    @Test

    void midlineAtQuoteDoesNotOpenHereString() {

        String r = "```" + System.lineSeparator()

                + "Write-Output \"use @' symbol\"" + System.lineSeparator()

                + "USER_MSG: ready" + System.lineSeparator()

                + "```";

        assertFalse(ResponseParser.isValidScript(r));

    }



    @Test

    void bareAgentStopMarkerIsDetected() {

        assertFalse(ResponseParser.isValidScript("AGENT_STOP: done"));

    }


    @Test
    void whitespaceOnlyFencedBlockIsRejected() {
        assertFalse(ResponseParser.isValidScript("```\n   \n```"));
    }

    @Test
    void validFencedBlockWithUserMsgIsAccepted() {
        String r = "```\nWrite-Output \"USER_MSG: ok\"\n```";
        assertTrue(ResponseParser.isValidScript(r));
    }

    @Test
    void fenceLessPowerShellBodyIsAcceptedAndExtractedUnchanged() {
        String body = "Write-Output \"USER_MSG: ok\"";
        assertTrue(ResponseParser.isValidScript(body));
        org.junit.jupiter.api.Assertions.assertEquals(body, ResponseParser.extractScript(body));
        String withRole = "[EXECUTOR]" + System.lineSeparator() + body;
        assertTrue(ResponseParser.isValidScript(withRole));
        org.junit.jupiter.api.Assertions.assertEquals(body, ResponseParser.extractScript(withRole));
    }

    @Test
    void migrationConfirmFencedWithRoleTagIsAccepted() {
        String fence = "```";
        String r = "[EXECUTOR]" + System.lineSeparator() + fence + System.lineSeparator()
                + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: ok\"" + System.lineSeparator() + fence;
        assertTrue(ResponseParser.isValidMigrationConfirm(r));
    }

    @Test
    void migrationConfirmRejectsFencedBlockWithoutConfirm() {
        String fence = "```";
        String r = fence + System.lineSeparator()
                + "Write-Output \"USER_MSG: ok\"" + System.lineSeparator() + fence;
        assertFalse(ResponseParser.isValidMigrationConfirm(r));
        String single = fence + System.lineSeparator() + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: ok\"";
        assertFalse(ResponseParser.isValidMigrationConfirm(single));
    }
}


