package com.freemaf.agent.cdp;
import com.freemaf.agent.AppLogger;
import com.freemaf.agent.QwenProfilePool;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Add-profile flow (S2 chunk 1 step 2.2.1; captcha fix 2.2.2; R1 redesign step 2.3R.2).
 * Phase A (run): the framework creates the empty profile folder itself and launches a PLAIN headful
 * Chrome (no CDP, no stealth overrides) on the Qwen root; the user logs in manually and confirms with OK.
 * The Aliyun WAF slider captcha rejects verification while a CDP port is attached, so the initial login
 * must never use --remote-debugging-port (user-approved mechanism, 2026-12-16).
 * Phase B (finishAfterUserOk): the framework closes the plain browser by PID tree, deletes SingletonLock
 * and registers the account IMMEDIATELY with the dirName as a provisional unique pool key. No visible
 * browser relaunch happens after the user OK (R1, user requirement 2026-12-16).
 * Login and nickname are verified at the first production launch: CdpBootstrap.ensureLoggedInHeadful
 * fails named when the profile is signed out, and QwenProfilePool.reconcileIdentity renames the
 * provisional key once the real nickname is readable (D45 identity is preserved, not weakened).
 * On failure the created folder is KEPT; there is no destructive cleanup.
 * The flow never touches the model picker, never sends a prompt and never clicks Upgrade.
 */
// DECISIONS governing this add-profile flow (journals under agent/project/wip/, catalog agent/project/WIP.md):
//   D39 [j01]: the framework creates the empty profile folder itself; the user never creates folders manually.
//   D28 [j01]: a newly added account is inserted as the NEXT pool entry, not appended.
//   D45 [j01]: the pool key is the nickname read from the logged-in DOM, not the folder name.
//   D19 [j01]: the manual login window is bounded at 5 minutes, success detected through the DOM.
//   R1 [j05:S2-2.3.3-CRUN-20261216_214735]: no relaunch after the user confirms login, and the captcha
//   forces PLAIN Chrome here because a CDP-attached launch trips the Aliyun WAF slider; the nickname is
//   reconciled lazily at the first production start instead.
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
    public static final String REASON_LOGIN = "login-timeout";
    public static final String REASON_DUPLICATE = "duplicate-nickname";
    public static final String REASON_INSERT = "pool-insert-failed";
    /** Phase A succeeded: plain Chrome is open; MainFrame shows the OK dialog, then calls finishAfterUserOk. */
    public static final String REASON_WAITING_OK = "waiting-user-ok";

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

    /** Phase B (R1): close the plain browser and register the account with a provisional dirName identity. */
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
        List<String> existing = new ArrayList<>();
        for (QwenProfilePool.QwenAccount account : pool.accounts()) existing.add(account.nickname());
        if (!nicknameAccepted(dirName, existing)) {
            AppLogger.warn("AddProfileFlow: provisional identity already in pool: " + dirName);
            return new Result(false, dirName, dirName, REASON_DUPLICATE);
        }
        if (!pool.insertAsNext(dirName, dirName)) {
            return new Result(false, dirName, dirName, REASON_INSERT);
        }
        pool.save();
        AppLogger.info("AddProfileFlow: account inserted as next, identity pending: " + dirName);
        return new Result(true, dirName, dirName, "");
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

    private void deleteSingletonLock(Path dir) {
        try {
            Files.deleteIfExists(dir.resolve("SingletonLock"));
        } catch (Exception e) {
            AppLogger.warn("AddProfileFlow: SingletonLock delete failed: " + e.getMessage());
        }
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
}
