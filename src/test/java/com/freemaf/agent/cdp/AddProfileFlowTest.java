package com.freemaf.agent.cdp;
import com.freemaf.agent.AgentConstants;
import com.freemaf.agent.QwenProfilePool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** S2 step 2.2.1 pure-seam tests plus the R1 no-relaunch contract (2.3R.2). No test launches Chrome. */
class AddProfileFlowTest {

    private Path scratch;

    @BeforeEach
    void makeScratch() throws IOException {
        scratch = Path.of("agent/cache/_", "s23r2flow-" + System.nanoTime());
        Files.createDirectories(scratch);
    }

    @AfterEach
    void dropScratch() throws IOException {
        if (scratch == null || !Files.exists(scratch)) return;
        try (var walk = Files.walk(scratch)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void setPendingDir(AddProfileFlow flow, Path dir) throws Exception {
        Field field = AddProfileFlow.class.getDeclaredField("pendingDir");
        field.setAccessible(true);
        field.set(flow, dir);
    }

    @Test
    void flowConstantsAreFrozen() {
        assertEquals(9303, AgentConstants.ADD_PROFILE_PORT);
        assertEquals(300000L, AgentConstants.ADD_PROFILE_LOGIN_WAIT_MS);
        assertEquals(500L, AgentConstants.ADD_PROFILE_POLL_MS);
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
    void runRejectsNullPoolWithoutLaunchingChrome() {
        AddProfileFlow.Result r = new AddProfileFlow().run(null);
        assertFalse(r.ok());
        assertEquals(AddProfileFlow.REASON_DIR, r.reason());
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

    @Test
    void failureReasonsAreDistinctAndNonEmpty() {
        var reasons = List.of(AddProfileFlow.REASON_DIR, AddProfileFlow.REASON_START,
                AddProfileFlow.REASON_LOGIN, AddProfileFlow.REASON_DUPLICATE, AddProfileFlow.REASON_INSERT);
        assertEquals(5, reasons.size());
        assertEquals(5L, reasons.stream().distinct().count());
        for (String reason : reasons) assertFalse(reason.isBlank(), "reason must be non-blank");
    }

    @Test
    void waitingOkReasonIsDistinctFromFailureReasons() {
        String waiting = AddProfileFlow.REASON_WAITING_OK;
        assertFalse(waiting.isBlank());
        var failures = List.of(AddProfileFlow.REASON_DIR, AddProfileFlow.REASON_START,
                AddProfileFlow.REASON_LOGIN, AddProfileFlow.REASON_DUPLICATE, AddProfileFlow.REASON_INSERT);
        assertFalse(failures.contains(waiting), "waiting-ok must not collide with a failure reason");
    }

    @Test
    void finishAfterUserOkInsertsProvisionalIdentityWithoutRelaunch() throws Exception {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        Path dir = pool.createEmptyProfileDir();
        AddProfileFlow flow = new AddProfileFlow();
        setPendingDir(flow, dir);
        AddProfileFlow.Result r = flow.finishAfterUserOk(pool);
        assertTrue(r.ok(), "finish must succeed with no browser relaunch and no CDP session");
        assertEquals("profile-01", r.nickname());
        assertEquals("profile-01", r.dirName());
        assertEquals(1, pool.accounts().size());
        assertEquals("profile-01", pool.accounts().get(0).nickname());
        assertEquals("profile-01", pool.accounts().get(0).dirName());
    }

    @Test
    void finishAfterUserOkRejectsProvisionalIdentityAlreadyTaken() throws Exception {
        QwenProfilePool pool = new QwenProfilePool(scratch);
        pool.load();
        assertTrue(pool.insertAsNext("profile-01", "other-dir"));
        Path dir = pool.createEmptyProfileDir();
        assertEquals("profile-01", dir.getFileName().toString());
        AddProfileFlow flow = new AddProfileFlow();
        setPendingDir(flow, dir);
        AddProfileFlow.Result r = flow.finishAfterUserOk(pool);
        assertFalse(r.ok());
        assertEquals(AddProfileFlow.REASON_DUPLICATE, r.reason());
        assertEquals(1, pool.accounts().size());
    }
}
