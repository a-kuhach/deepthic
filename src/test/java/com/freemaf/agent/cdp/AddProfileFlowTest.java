package com.freemaf.agent.cdp;
import com.freemaf.agent.AgentConstants;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S2 chunk 1 step 2.2.1 pure-seam tests. No test launches Chrome. */
class AddProfileFlowTest {

    @Test
    void flowConstantsAreFrozen() {
        assertEquals(9303, AgentConstants.ADD_PROFILE_PORT);
        assertEquals(300000L, AgentConstants.ADD_PROFILE_LOGIN_WAIT_MS);
        assertEquals(500L, AgentConstants.ADD_PROFILE_POLL_MS);
    }

    @Test
    void loginSucceededRequiresAtLeastOneMarker() {
        assertFalse(AddProfileFlow.loginSucceeded(0));
        assertFalse(AddProfileFlow.loginSucceeded(-1));
        assertTrue(AddProfileFlow.loginSucceeded(1));
        assertTrue(AddProfileFlow.loginSucceeded(2));
    }

    @Test
    void nicknameAcceptedRejectsBlankValues() {
        assertFalse(AddProfileFlow.nicknameAccepted(null, List.of()));
        assertFalse(AddProfileFlow.nicknameAccepted("", List.of()));
        assertFalse(AddProfileFlow.nicknameAccepted("   ", List.of()));
    }

    @Test
    void nicknameAcceptedRejectsDuplicate() {
        assertFalse(AddProfileFlow.nicknameAccepted("Nineteen", List.of("Nineteen", "Twenty")));
    }

    @Test
    void nicknameAcceptedAcceptsNewNickname() {
        assertTrue(AddProfileFlow.nicknameAccepted("Third", List.of("Nineteen", "Twenty")));
        assertTrue(AddProfileFlow.nicknameAccepted("Nineteen", List.of()));
        assertTrue(AddProfileFlow.nicknameAccepted("Nineteen", null));
    }

    @Test
    void remainingMsNeverNegative() {
        assertEquals(0L, AddProfileFlow.remainingMs(1000L, 2000L));
        assertEquals(0L, AddProfileFlow.remainingMs(1000L, 1000L));
        assertEquals(250L, AddProfileFlow.remainingMs(1250L, 1000L));
    }

    @Test
    void resultCarriesFailureReasonAndDirName() {
        AddProfileFlow.Result r = new AddProfileFlow.Result(false, "", "profile-01", AddProfileFlow.REASON_LOGIN);
        assertFalse(r.ok());
        assertEquals("login-timeout", r.reason());
        assertEquals("profile-01", r.dirName());
        assertEquals("", r.nickname());
    }

    @Test
    void successResultHasNoReason() {
        AddProfileFlow.Result r = new AddProfileFlow.Result(true, "Nineteen", "profile-01", "");
        assertTrue(r.ok());
        assertEquals("", r.reason());
        assertEquals("Nineteen", r.nickname());
    }

    @Test
    void resultNormalizesNullStrings() {
        AddProfileFlow.Result r = new AddProfileFlow.Result(false, null, null, null);
        assertEquals("", r.nickname());
        assertEquals("", r.dirName());
        assertEquals("", r.reason());
    }

    @Test
    void failureReasonsAreDistinctAndNonEmpty() {
        var reasons = List.of(AddProfileFlow.REASON_DIR, AddProfileFlow.REASON_START, AddProfileFlow.REASON_PORT,
                AddProfileFlow.REASON_LOGIN, AddProfileFlow.REASON_NICKNAME, AddProfileFlow.REASON_DUPLICATE,
                AddProfileFlow.REASON_INSERT, AddProfileFlow.REASON_INTERRUPTED);
        assertEquals(8, reasons.size());
        assertEquals(8L, reasons.stream().distinct().count());
        for (String reason : reasons) assertFalse(reason.isBlank(), "reason must be non-blank");
    }

    @Test
    void runRejectsNullPoolWithoutLaunchingChrome() {
        AddProfileFlow.Result r = new AddProfileFlow().run(null);
        assertFalse(r.ok());
        assertEquals(AddProfileFlow.REASON_DIR, r.reason());
    }

    @Test
    void waitingOkReasonIsDistinctFromFailureReasons() {
        String waiting = AddProfileFlow.REASON_WAITING_OK;
        assertFalse(waiting.isBlank());
        var failures = List.of(AddProfileFlow.REASON_DIR, AddProfileFlow.REASON_START, AddProfileFlow.REASON_PORT,
                AddProfileFlow.REASON_LOGIN, AddProfileFlow.REASON_NICKNAME, AddProfileFlow.REASON_DUPLICATE,
                AddProfileFlow.REASON_INSERT, AddProfileFlow.REASON_INTERRUPTED);
        assertFalse(failures.contains(waiting), "waiting-ok must not collide with a failure reason");
    }

    @Test
    void finishWithoutPendingLaunchFailsWithoutChrome() {
        AddProfileFlow.Result r = new AddProfileFlow().finishAfterUserOk(null);
        assertFalse(r.ok());
        assertEquals(AddProfileFlow.REASON_START, r.reason());
    }

    @Test
    void cancelPendingOnFreshInstanceIsSafe() {
        new AddProfileFlow().cancelPending();
    }
}
