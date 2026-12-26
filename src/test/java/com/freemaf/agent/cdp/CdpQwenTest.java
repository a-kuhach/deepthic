
package com.freemaf.agent.cdp;



import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Disabled;


import org.junit.jupiter.api.Test;



import java.io.IOException;

import java.nio.file.Files;

import java.nio.file.Path;



import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import static org.junit.jupiter.api.Assumptions.assumeTrue;



// DECISION S16-V1 [j26:S16-STEP1-V1-20261226_040609] - class-level Disabled moved to the five live tests;
//   the pure isCaptchaWall URL-pattern tests run in the automated suite (user approved V1).
class CdpQwenTest {



    private static final int PORT = 9224;

    private static final String PROFILE = "agent/cache/cdp-profile";



    private static Process chrome;

    private static CdpSession session;

    private static CdpQwen qwen;

    private static Throwable startupError;

    private static Path attachFilePath;
    private static boolean liveSessionAttempted = false;




    private static synchronized void ensureLiveSession() {
        if (liveSessionAttempted) return;
        liveSessionAttempted = true;

        try {

            Path tmp = Path.of("agent/cache/_");

            Files.createDirectories(tmp);

            attachFilePath = tmp.resolve("s5-test-attachment.txt");

            Files.writeString(attachFilePath, "S5 attach test");

        } catch (Exception e) {

            startupError = e;

            return;

        }

        try {

            killPortOrphan();

            chrome = ChromeProcessLauncher.start(true, PORT);

            CdpHttpClient probe = new CdpHttpClient(PORT);

            if (!probe.waitForPort(30_000L)) {

                throw new IOException("debug port " + PORT + " did not open");

            }

            session = new CdpSession(PORT);

            qwen = new CdpQwen(session, new LoginFallbackHandler(PORT, PROFILE));

            qwen.open();

            Thread.sleep(1000L); // FIX35: was 3000L

        } catch (Throwable t) {

            startupError = t;

        }

    }



    @AfterAll

    static void tearDown() {

        try {

            if (attachFilePath != null) Files.deleteIfExists(attachFilePath);

        } catch (Exception ignored) {

            // best effort

        }

        try {

            if (qwen != null) qwen.closeActiveTab();

        } catch (Exception ignored) {

            // best effort

        }

        try {

            if (session != null) session.close();

        } catch (Exception ignored) {

            // best effort

        }

        if (chrome != null) ChromeProcessLauncher.stop(chrome);

    }



    @Test
    @Disabled("Requires live Qwen session with fresh chat; excluded from automated suite")

    void checkLoggedInReturnsTrueWithSavedProfile() {
        ensureLiveSession();

        assumeTrue(startupError == null, "startup failed: " + startupError);

        boolean ok = qwen.checkLoggedIn();

        assumeTrue(ok, "profile has no active Qwen session; skipping integration check");

        assertTrue(ok);

    }



    @Test
    @Disabled("Requires live Qwen session with fresh chat; excluded from automated suite")

    void navigateIsPublicAndDoesNotThrow() {
        ensureLiveSession();

        assumeTrue(startupError == null, "startup failed: " + startupError);

        assumeTrue(qwen.checkLoggedIn(), "no Qwen session; skipping navigate test");

        assertDoesNotThrow(() -> qwen.navigate("https://chat.qwen.ai/"));

        assertDoesNotThrow(() -> qwen.waitForInput(10_000L));

    }



    @Test
    @Disabled("Requires live Qwen session with fresh chat; excluded from automated suite")

    void sendMessageAndReadResponseReturnsPing() {
        ensureLiveSession();

        assumeTrue(startupError == null, "startup failed: " + startupError);

        assumeTrue(qwen.checkLoggedIn(), "no Qwen session; skipping send test");

        try {

            qwen.waitForInput(10_000L);

            qwen.sendMessage("Write a PowerShell script that outputs exactly: PING");

            String response = qwen.waitForResponse(60_000L);

            assertNotNull(response);

            assertTrue(response.contains("PING"),

                    "response does not contain PING: " + response);

        } catch (Exception e) {

            throw new AssertionError("send/wait failed: " + e.getMessage(), e);

        }

    }



    @Test
    @Disabled("Requires live Qwen session with fresh chat; excluded from automated suite")

    void closeActiveTabRemovesTabFromList() {
        ensureLiveSession();

        assumeTrue(startupError == null, "startup failed: " + startupError);

        CdpTabInfo info = qwen.activeTabInfo();

        assumeTrue(info != null && !info.id().isEmpty(), "no active tab; skipping");

        String id = info.id();

        qwen.closeActiveTab();

        long deadline = System.currentTimeMillis() + 3000L;

        boolean gone = false;

        CdpHttpClient http = new CdpHttpClient(PORT);

        while (System.currentTimeMillis() < deadline) {

            boolean found = false;

            for (CdpTabInfo t : http.list()) {

                if (id.equals(t.id())) { found = true; break; }

            }

            if (!found) { gone = true; break; }

            try { Thread.sleep(250L); } catch (InterruptedException ie) {

                Thread.currentThread().interrupt();

                return;

            }

        }

        assertTrue(gone, "closed tab still listed: " + id);

    }



    @Test
    @Disabled("Requires live Qwen session with fresh chat; excluded from automated suite")

    void attachFileUploadsAndAppearsInDom() {
        ensureLiveSession();

        assumeTrue(startupError == null, "startup failed: " + startupError);

        assumeTrue(attachFilePath != null, "no temp attach file");

        assumeTrue(qwen.checkLoggedIn(), "no Qwen session; skipping attach test");

        try {

            qwen.waitForInput(10_000L);

            qwen.attachFile(attachFilePath);

            String count = qwen.evaluate(

                    "String((function(){var c=document.querySelector(\"" + QwenSelectors.ATTACHMENT_NODE

                            + "\");return c?c.children.length:0;})())");

            long n = 0L;

            try { n = Long.parseLong(count); } catch (Exception ignored) {

                // stay 0

            }

            assertTrue(n >= 1, "attachment node not found; count=" + count);

        } catch (Exception e) {

            throw new AssertionError("attach failed: " + e.getMessage(), e);

        }

    }



    private static void killPortOrphan() {

        try {

            ProcessBuilder pb = new ProcessBuilder("cmd", "/C",

                    "for /f \"tokens=5\" %a in ('netstat -ano ^| findstr :" + PORT

                            + " ^| findstr LISTENING') do taskkill /F /T /PID %a");

            pb.redirectErrorStream(true);

            pb.start().waitFor(5L, java.util.concurrent.TimeUnit.SECONDS);

            Thread.sleep(500L);

        } catch (Exception ignored) {

            // best effort

        }

    }

    @Test
    void isCaptchaWallDetectsGetUrl() {
        String url = "https://chat.qwen.ai/api/v2/chat/completions/_____tmd_____/puzzleCaptchaGet?token=abc";
        assertTrue(CdpQwen.isCaptchaWall(url));
    }

    @Test
    void isCaptchaWallDetectsValidateUrl() {
        String url = "https://chat.qwen.ai/api/v2/chat/completions/_____tmd_____/puzzleCaptchaValidate?token=abc";
        assertTrue(CdpQwen.isCaptchaWall(url));
    }

    @Test
    void isCaptchaWallDetectsPunishUrl() {
        String url = "https://chat.qwen.ai/api/v2/chat/completions/_____tmd_____/punish?action=captchacappuzzle";
        assertTrue(CdpQwen.isCaptchaWall(url));
    }

    @Test
    void isCaptchaWallDetectsReportVerifyFail() {
        String url = "https://chat.qwen.ai/api/v2/chat/completions/_____tmd_____/report?type=verifyFail&msg=300";
        assertTrue(CdpQwen.isCaptchaWall(url));
    }

    @Test
    void isCaptchaWallRejectsNormalUrl() {
        String url = "https://chat.qwen.ai/api/v2/chat/completions";
        assertFalse(CdpQwen.isCaptchaWall(url));
    }

    @Test
    void isCaptchaWallRejectsNullUrl() {
        assertFalse(CdpQwen.isCaptchaWall(null));
    }



    @Test
    void captchaWaitEmitsNoticeOnceAndExtendsDeadline() throws Exception {
        CdpQwen qwen = new CdpQwen(mock(CdpSession.class), null);
        setCaptchaFlag(qwen, true);
        java.util.List<String> notices = new java.util.ArrayList<>();
        qwen.setSystemNoticeSink(notices::add);
        boolean[] shown = {false};
        long d1 = qwen.captchaWaitDeadline(5_000L, shown);
        long d2 = qwen.captchaWaitDeadline(5_000L, shown);
        assertEquals(Long.MAX_VALUE, d1);
        assertEquals(Long.MAX_VALUE, d2);
        assertEquals(1, notices.size(), "notice must be emitted exactly once");
        assertTrue(notices.get(0).startsWith("CAPTCHA WALL DETECTED"));
    }

    @Test
    void captchaWaitRemovesShortTimeout() throws Exception {
        CdpQwen qwen = new CdpQwen(mock(CdpSession.class), null);
        setCaptchaFlag(qwen, true);
        boolean[] shown = {false};
        assertEquals(Long.MAX_VALUE, qwen.captchaWaitDeadline(1L, shown), "a 1 ms timeout must be removed while the captcha wall is up");
    }

    @Test
    void captchaWaitNoCaptchaKeepsDeadline() throws Exception {
        CdpQwen qwen = new CdpQwen(mock(CdpSession.class), null);
        java.util.List<String> notices = new java.util.ArrayList<>();
        qwen.setSystemNoticeSink(notices::add);
        boolean[] shown = {false};
        assertEquals(12_345L, qwen.captchaWaitDeadline(12_345L, shown));
        assertTrue(notices.isEmpty());
        assertFalse(shown[0]);
    }

    @Test
    void captchaWaitNullSinkDoesNotThrow() throws Exception {
        CdpQwen qwen = new CdpQwen(mock(CdpSession.class), null);
        setCaptchaFlag(qwen, true);
        boolean[] shown = {false};
        long d = assertDoesNotThrow(() -> qwen.captchaWaitDeadline(1L, shown));
        assertEquals(Long.MAX_VALUE, d);
    }

    @Test
    void captchaWaitNoticeIsAsciiEnglish() throws Exception {
        CdpQwen qwen = new CdpQwen(mock(CdpSession.class), null);
        setCaptchaFlag(qwen, true);
        java.util.List<String> notices = new java.util.ArrayList<>();
        qwen.setSystemNoticeSink(notices::add);
        qwen.captchaWaitDeadline(1L, new boolean[]{false});
        String n = notices.get(0);
        assertTrue(n.startsWith("CAPTCHA WALL DETECTED"));
        for (int i = 0; i < n.length(); i++) {
            assertTrue(n.charAt(i) < 128, "notice must be pure ASCII");
        }
        assertTrue(n.contains("no Play"), "notice must state no Play press is needed");
    }

    private static void setCaptchaFlag(CdpQwen qwen, boolean value) throws Exception {
        java.lang.reflect.Field f = CdpQwen.class.getDeclaredField("captchaWallDetected");
        f.setAccessible(true);
        f.setBoolean(qwen, value);
    }

}

