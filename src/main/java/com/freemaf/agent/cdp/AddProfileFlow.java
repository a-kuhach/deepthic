package com.freemaf.agent.cdp;
import com.freemaf.agent.AgentConstants;
import com.freemaf.agent.AppLogger;
import com.freemaf.agent.QwenProfilePool;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Add-profile flow (S2 chunk 1, step 2.2.1; captcha fix 2.2.2).
 * Phase A (run): the framework creates the empty profile folder itself and launches a PLAIN headful
 * Chrome (no CDP, no stealth overrides) on the Qwen root; the user logs in manually and confirms with OK.
 * The Aliyun WAF slider captcha rejects verification while a CDP port is attached, so the initial login
 * must never use --remote-debugging-port (user-approved mechanism, 2026-12-16).
 * Phase B (finishAfterUserOk): the framework kills the plain browser by PID tree, briefly re-launches
 * Chrome WITH CDP on AgentConstants.ADD_PROFILE_PORT on the SAME already-verified profile, detects the
 * login by div.user-content, reads the nickname and inserts the account as the NEXT pool entry (D28, D39, D45).
 * On failure the created folder is KEPT; there is no destructive cleanup.
 * The flow never touches the model picker, never sends a prompt and never clicks Upgrade.
 */
public final class AddProfileFlow {

    public record Result(boolean ok, String nickname, String dirName, String reason) {
        public Result {
            nickname = nickname == null ? "" : nickname;
            dirName = dirName == null ? "" : dirName;
            reason = reason == null ? "" : reason;
        }
    }

    public static final String REASON_DIR = "profile-dir-failed";
    public static final String REASON_START = "chrome-start-failed";
    public static final String REASON_PORT = "cdp-port-timeout";
    public static final String REASON_LOGIN = "login-timeout";
    public static final String REASON_NICKNAME = "blank-nickname";
    public static final String REASON_DUPLICATE = "duplicate-nickname";
    public static final String REASON_INSERT = "pool-insert-failed";
    public static final String REASON_INTERRUPTED = "interrupted";
    /** Phase A succeeded: plain Chrome is open; MainFrame shows the OK dialog, then calls finishAfterUserOk. */
    public static final String REASON_WAITING_OK = "waiting-user-ok";

    private static final long PORT_WAIT_MS = 30_000L;
    private static final long GRACEFUL_WAIT_MS = 5_000L;
    /** Post-relaunch login-marker hydration cap; an element waiter, never the 5-minute human window. */
    private static final long LOGIN_VERIFY_WAIT_MS = 30_000L;
    /** Qwen chat root; mirrors the private transport constant CdpQwen.QWEN_URL. */
    private static final String QWEN_ROOT = "https://chat.qwen.ai/";

    private Path pendingDir;
    private Process pendingChrome;

    /** Phase A: create the empty profile folder and open a PLAIN headful Chrome for the manual login. */
    public Result run(QwenProfilePool pool) {
        if (pool == null) {
            AppLogger.warn("AddProfileFlow: pool is null");
            return new Result(false, "", "", REASON_DIR);
        }
        cancelPending();
        Path dir;
        try {
            dir = pool.createEmptyProfileDir();
        } catch (IOException e) {
            AppLogger.warn("AddProfileFlow: createEmptyProfileDir failed: " + e.getMessage());
            return new Result(false, "", "", REASON_DIR);
        }
        String dirName = dir.getFileName().toString();
        try {
            pendingChrome = ChromeProcessLauncher.startPlain(dir, QWEN_ROOT);
            pendingDir = dir;
        } catch (IOException e) {
            AppLogger.warn("AddProfileFlow: plain Chrome start failed: " + e.getMessage());
            pendingChrome = null;
            pendingDir = null;
            return new Result(false, "", dirName, REASON_START);
        }
        AppLogger.info("AddProfileFlow: plain Chrome launched for manual login on " + dirName);
        return new Result(false, "", dirName, REASON_WAITING_OK);
    }

    /** Phase B: close the plain browser, re-launch with CDP on the verified profile, read nickname, insert. */
    public Result finishAfterUserOk(QwenProfilePool pool) {
        if (pool == null || pendingDir == null) {
            AppLogger.warn("AddProfileFlow: finishAfterUserOk without a pending plain launch");
            return new Result(false, "", "", REASON_START);
        }
        Path dir = pendingDir;
        Process plainChrome = pendingChrome;
        pendingDir = null;
        pendingChrome = null;
        String dirName = dir.getFileName().toString();
        ChromeProcessLauncher.stop(plainChrome);
        deleteSingletonLock(dir);
        Result probed = probeVerifiedProfile(dir);
        if (!probed.ok()) return probed;
        List<String> existing = new ArrayList<>();
        for (QwenProfilePool.QwenAccount account : pool.accounts()) existing.add(account.nickname());
        if (!nicknameAccepted(probed.nickname(), existing)) {
            AppLogger.warn("AddProfileFlow: nickname already in pool: " + probed.nickname());
            return new Result(false, probed.nickname(), dirName, REASON_DUPLICATE);
        }
        if (!pool.insertAsNext(probed.nickname(), dirName)) {
            return new Result(false, probed.nickname(), dirName, REASON_INSERT);
        }
        pool.save();
        AppLogger.info("AddProfileFlow: account inserted as next: " + probed.nickname() + " (" + dirName + ")");
        return new Result(true, probed.nickname(), dirName, "");
    }

    /** Abort path: the user declined or the login window expired; close the plain browser, keep the folder. */
    public void cancelPending() {
        Path dir = pendingDir;
        Process chrome = pendingChrome;
        pendingDir = null;
        pendingChrome = null;
        if (chrome != null) {
            ChromeProcessLauncher.stop(chrome);
        }
        if (dir != null) {
            deleteSingletonLock(dir);
        }
    }

    private Result probeVerifiedProfile(Path dir) {
        String dirName = dir.getFileName().toString();
        Process chrome = null;
        CdpSession session = null;
        String nickname = "";
        String reason = REASON_START;
        try {
            chrome = ChromeProcessLauncher.start(false, AgentConstants.ADD_PROFILE_PORT, dir);
            CdpHttpClient http = new CdpHttpClient(AgentConstants.ADD_PROFILE_PORT);
            if (!http.waitForPort(PORT_WAIT_MS)) {
                reason = REASON_PORT;
            } else {
                session = new CdpSession(AgentConstants.ADD_PROFILE_PORT);
                CdpQwen qwen = new CdpQwen(session, null);
                try {
                    qwen.open();
                } catch (Exception expected) {
                    AppLogger.info("AddProfileFlow: open failed (tolerated, verifying marker): " + expected.getMessage());
                }
                if (qwen.activeTab() == null) {
                    reason = REASON_START;
                } else {
                    ensureOnQwenRoot(qwen);
                    if (!awaitLoginMarker(qwen)) {
                        reason = REASON_LOGIN;
                    } else {
                        nickname = qwen.readNickname();
                        if (nickname == null) nickname = "";
                        nickname = nickname.trim();
                        if (nickname.isEmpty()) {
                            reason = REASON_NICKNAME;
                        } else {
                            reason = "";
                        }
                    }
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            reason = REASON_INTERRUPTED;
        } catch (IOException e) {
            AppLogger.warn("AddProfileFlow: transient Chrome/CDP start failed: " + e.getMessage());
            reason = REASON_START;
        } finally {
            shutdown(session, chrome);
            deleteSingletonLock(dir);
        }
        if (!reason.isEmpty()) return new Result(false, nickname, dirName, reason);
        return new Result(true, nickname, dirName, "");
    }

    private boolean awaitLoginMarker(CdpQwen qwen) throws InterruptedException {
        long deadline = System.currentTimeMillis() + LOGIN_VERIFY_WAIT_MS;
        AppLogger.info("AddProfileFlow: verifying div.user-content after the verified-profile relaunch");
        while (true) {
            boolean probeOk = qwen.checkLoggedIn();
            int markers = probeOk ? 1 : 0;
            if (loginSucceeded(markers)) {
                AppLogger.info("AddProfileFlow: login marker present");
                return true;
            }
            long left = remainingMs(deadline, System.currentTimeMillis());
            if (left == 0L) return false;
            long tick = AgentConstants.ADD_PROFILE_POLL_MS;
            if (tick > left) tick = left;
            Thread.sleep(tick);
        }
    }

    private void ensureOnQwenRoot(CdpQwen qwen) {
        String href = "";
        try {
            href = qwen.evaluate("String(location.href)");
        } catch (Exception e) {
            href = "";
        }
        if (href != null && href.startsWith(QWEN_ROOT)) return;
        try {
            qwen.navigate(QWEN_ROOT);
        } catch (Exception e) {
            AppLogger.warn("AddProfileFlow: navigate to the Qwen root failed: " + e.getMessage());
        }
    }

    private void shutdown(CdpSession session, Process chrome) {
        if (session != null) {
            try {
                session.browserClose();
            } catch (Exception e) {
                AppLogger.warn("AddProfileFlow: Browser.close failed: " + e.getMessage());
            }
            try {
                session.waitForDisconnect(GRACEFUL_WAIT_MS);
            } catch (Exception ignored) { }
            try {
                session.close();
            } catch (Exception ignored) { }
        }
        if (chrome != null) {
            try {
                ChromeProcessLauncher.stop(chrome);
            } catch (Exception ignored) { }
        }
    }

    private void deleteSingletonLock(Path dir) {
        try {
            Files.deleteIfExists(dir.resolve("SingletonLock"));
        } catch (Exception e) {
            AppLogger.warn("AddProfileFlow: SingletonLock delete failed: " + e.getMessage());
        }
    }

    static boolean loginSucceeded(int markerCount) {
        return markerCount > 0;
    }

    static boolean nicknameAccepted(String nickname, List<String> existing) {
        if (nickname == null) return false;
        String key = nickname.trim();
        if (key.isEmpty()) return false;
        if (existing == null) return true;
        for (String taken : existing) {
            if (key.equals(taken)) return false;
        }
        return true;
    }

    static long remainingMs(long deadline, long now) {
        long left = deadline - now;
        if (left < 0L) return 0L;
        return left;
    }
}
