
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
    void captchaWallDetectedShortCircuitsWait() throws Exception {
        CdpSession session = mock(CdpSession.class);
        CdpQwen qwen = new CdpQwen(session, null);
        // Set the private captchaWallDetected flag via reflection
        java.lang.reflect.Field flagField = CdpQwen.class.getDeclaredField("captchaWallDetected");
        flagField.setAccessible(true);
        flagField.setBoolean(qwen, true);
        // The short-circuit should throw immediately without waiting
        IllegalStateException ex = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> qwen.waitForResponse(600_000L));
        assertTrue(ex.getMessage().startsWith("CAPTCHA_WALL_DETECTED"), "unexpected message: " + ex.getMessage());
    }

}

