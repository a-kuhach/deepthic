package com.freemaf.agent.cdp;

import com.freemaf.agent.AgentConstants;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChromeProcessLauncherTest {

    @Test
    void resolveProfilePathIsAbsoluteAndNormalized() {
        Path p = ChromeProcessLauncher.resolveProfilePath();
        assertNotNull(p);
        assertTrue(p.isAbsolute(), "profile path must be absolute");
        assertEquals("cdp-profile", p.getFileName().toString());
    }

    @Test
    void headfulArgsEnforceWideWindowAndNoHif() {
        Path profile = Path.of("agent/cache/cdp-profile").toAbsolutePath().normalize();
        List<String> args = ChromeProcessLauncher.buildArgs(false, 9222, profile);
        assertTrue(args.contains("--window-size=1600,1000"), "headful must request a wide window: " + args);
        assertTrue(args.contains("--start-maximized"), "headful must maximize: " + args);
        assertTrue(args.contains("--no-startup-window"), "headful keeps no-startup-window: " + args);
        assertTrue(args.contains("--remote-debugging-port=9222"), "port preserved: " + args);
        assertTrue(args.contains("--user-data-dir=" + profile), "profile preserved: " + args);
        assertFalse(args.stream().anyMatch(a -> a.contains("--host-resolver-rules")), "HIF host-resolver removed: " + args);
        assertFalse(args.stream().anyMatch(a -> a.contains("hif-dliq")), "HIF host removed: " + args);
        assertFalse(args.contains("--headless=new"), "headful must not be headless: " + args);
    }

    @Test
    void headlessArgsUnchangedAndNoWideFlags() {
        Path profile = Path.of("agent/cache/cdp-profile").toAbsolutePath().normalize();
        List<String> args = ChromeProcessLauncher.buildArgs(true, 9223, profile);
        assertTrue(args.contains("--headless=new"), "headless path preserved: " + args);
        assertTrue(args.contains("--remote-debugging-port=9223"), "test port preserved: " + args);
        assertFalse(args.contains("--window-size=1600,1000"), "wide flags are headful-only: " + args);
        assertFalse(args.contains("--start-maximized"), "wide flags are headful-only: " + args);
        assertFalse(args.stream().anyMatch(a -> a.contains("--host-resolver-rules")), "HIF removed in headless too: " + args);
    }

    @Test
    void perProfileArgsCarrySuppliedProfileAndRuntimePort() {
        Path profile = Path.of("agent/cache/qwen-profiles/profile-01").toAbsolutePath().normalize();
        List<String> args = ChromeProcessLauncher.buildArgs(false, 9301, profile);
        assertTrue(args.contains("--remote-debugging-port=9301"), "runtime port must be used: " + args);
        assertTrue(args.contains("--user-data-dir=" + profile), "supplied profile must be used: " + args);
        assertFalse(args.contains("--user-data-dir=" + ChromeProcessLauncher.resolveProfilePath()), "no TEST profile leak");
    }

    @Test
    void resolveProfilePathOverloadIsAbsoluteAndNormalized() {
        Path raw = Path.of("agent/cache/qwen-profiles/../qwen-profiles/profile-02");
        Path resolved = ChromeProcessLauncher.resolveProfilePath(raw);
        assertTrue(resolved.isAbsolute(), "overload must be absolute");
        assertEquals(resolved.normalize(), resolved, "overload must be normalized");
        assertEquals("profile-02", resolved.getFileName().toString());
        assertEquals("cdp-profile", ChromeProcessLauncher.resolveProfilePath().getFileName().toString());
    }

    @Test
    void portBusyExceptionCarriesPort() {
        ChromeProcessLauncher.PortBusyException ex =
                new ChromeProcessLauncher.PortBusyException("busy", 9302, 4242L, "chrome.exe");
        assertEquals(9302, ex.port());
        assertEquals(4242L, ex.pid());
        assertEquals("busy", ex.getMessage());
        assertTrue(ex.commandLine().contains("chrome.exe"), "command line preserved");
    }

    @Test
    void plainArgsCarryRequiredFlagsAndUrlWithoutCdp() {
        Path profile = Path.of("agent/cache/qwen-profiles/profile-01").toAbsolutePath().normalize();
        List<String> args = ChromeProcessLauncher.buildPlainArgs(profile, "https://chat.qwen.ai/");
        assertTrue(args.contains("--user-data-dir=" + profile), "plain profile: " + args);
        assertTrue(args.contains("--no-first-run"), "plain no-first-run: " + args);
        assertTrue(args.contains("--no-default-browser-check"), "plain no-default-browser-check: " + args);
        assertTrue(args.contains("--disable-sync"), "plain disable-sync: " + args);
        assertTrue(args.contains("--disable-backgrounding-occluded-windows"), "plain occlusion: " + args);
        assertTrue(args.contains("--disable-renderer-backgrounding"), "plain renderer: " + args);
        assertTrue(args.contains("--disable-features=CalculateNativeWinOcclusion"), "plain native occlusion: " + args);
        assertTrue(args.contains("--hide-crash-restore-bubble"), "plain crash bubble: " + args);
        assertTrue(args.contains("--disable-session-crashed-bubble"), "plain session bubble: " + args);
        assertTrue(args.contains("--window-size=1600,1000"), "plain wide window: " + args);
        assertTrue(args.contains("--start-maximized"), "plain maximized: " + args);
        assertEquals("https://chat.qwen.ai/", args.get(args.size() - 1), "URL must be the positional argument");
    }

    @Test
    void plainArgsExcludeCdpAndAutomationFlags() {
        Path profile = Path.of("agent/cache/qwen-profiles/profile-01").toAbsolutePath().normalize();
        List<String> args = ChromeProcessLauncher.buildPlainArgs(profile, "https://chat.qwen.ai/");
        assertFalse(args.stream().anyMatch(a -> a.contains("--remote-debugging-port")), "no CDP port: " + args);
        assertFalse(args.stream().anyMatch(a -> a.contains("--remote-allow-origins")), "no allow-origins: " + args);
        assertFalse(args.contains("--no-startup-window"), "no startup-window suppression: " + args);
        assertFalse(args.stream().anyMatch(a -> a.contains("AutomationControlled")), "no automation flag: " + args);
        assertFalse(args.stream().anyMatch(a -> a.contains("--headless")), "plain launch is headful: " + args);
    }

    @Test
    void frameworkOwnershipMatchesStoreRootProfileWithQuotedPath() {
        Path instance = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-01").toAbsolutePath().normalize();
        Path other = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-02").toAbsolutePath().normalize();
        String cmd = "chrome.exe --remote-debugging-port=9301 --user-data-dir=\"" + other + "\" --no-first-run";
        assertTrue(ChromeProcessLauncher.isFrameworkChromeCommand(cmd, instance),
                "a leftover under the store root is framework-owned: " + cmd);
    }

    @Test
    void frameworkOwnershipMatchesTestProfile() {
        Path instance = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-01").toAbsolutePath().normalize();
        Path test = ChromeProcessLauncher.resolveProfilePath();
        String cmd = "chrome.exe --remote-debugging-port=9222 --user-data-dir=" + test;
        assertTrue(ChromeProcessLauncher.isFrameworkChromeCommand(cmd, instance), "TEST profile is framework-owned");
    }

    @Test
    void foreignCommandLineStaysForeign() {
        Path instance = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-01").toAbsolutePath().normalize();
        String cmd = "chrome.exe --user-data-dir=\"C:\\Users\\someone\\AppData\\Local\\Google\\Chrome\\User Data\"";
        assertFalse(ChromeProcessLauncher.isFrameworkChromeCommand(cmd, instance), "user Chrome must stay foreign");
    }

    @Test
    void nonChromeProcessIsNeverFrameworkOwned() {
        Path instance = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-01").toAbsolutePath().normalize();
        Path store = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-02").toAbsolutePath().normalize();
        String cmd = "java.exe --user-data-dir=" + store;
        assertFalse(ChromeProcessLauncher.isFrameworkChromeCommand(cmd, instance), "only chrome binaries qualify");
    }

    @Test
    void extractUserDataDirHandlesQuotedUnquotedAndWrapped() {
        Path p = Path.of(AgentConstants.PROFILE_STORE_DIR, "profile-01").toAbsolutePath().normalize();
        assertEquals(p.toString(), ChromeProcessLauncher.extractUserDataDir("chrome.exe --user-data-dir=" + p));
        assertEquals(p.toString(), ChromeProcessLauncher.extractUserDataDir("chrome.exe --user-data-dir=\"" + p + "\""));
        assertEquals("C:\\a b", ChromeProcessLauncher.extractUserDataDir("chrome.exe \"--user-data-dir=C:\\a b\""));
        assertNull(ChromeProcessLauncher.extractUserDataDir("chrome.exe --no-first-run"));
    }


    @Test
    void buildStoreKillScriptContainsStorePathAndTaskkill() {
        Path store = Path.of(AgentConstants.PROFILE_STORE_DIR).toAbsolutePath().normalize();
        String script = ChromeProcessLauncher.buildStoreKillScript(store);
        assertTrue(script.contains(store.toString()), "script must embed normalized store path: " + script);
        assertTrue(script.contains("taskkill /F /T /PID"), "script must use PID-tree kill: " + script);
        assertFalse(script.contains("/IM"), "no image-name kill: " + script);
        assertFalse(script.contains("Stop-Process"), "no PowerShell Stop-Process: " + script);
    }

    @Test
    void buildStoreKillScriptDoesNotRequireDebuggingPort() {
        Path store = Path.of(AgentConstants.PROFILE_STORE_DIR).toAbsolutePath().normalize();
        String script = ChromeProcessLauncher.buildStoreKillScript(store);
        assertFalse(script.contains("--remote-debugging-port"), "sweep must not require CDP port: " + script);
    }

    @Test
    void buildStoreKillScriptHandlesNullStoreRoot() {
        String script = ChromeProcessLauncher.buildStoreKillScript(null);
        assertEquals("", script, "null storeRoot yields empty script");
        int killed = ChromeProcessLauncher.killFrameworkStoreProcesses(null);
        assertEquals(0, killed, "null storeRoot yields zero kills");
    }

    // DECISION S8PV-ESC [j16:S8-POSTVERDICT-ESCFIX-20261223_015517] - locks apostrophe doubling in the generated sweep script.
    @Test
    void buildStoreKillScriptEscapesEmbeddedApostrophe() {
        Path store = Path.of("C:/Users/O'Brien/qwen-profiles");
        String raw = store.toAbsolutePath().normalize().toString();
        String script = ChromeProcessLauncher.buildStoreKillScript(store);
        assertTrue(raw.contains("'"), "fixture path must contain an apostrophe");
        assertTrue(script.contains(raw.replace("'", "''")), "store literal must embed the doubled-apostrophe path: " + script);
        assertTrue(script.contains("taskkill /F /T /PID"), "PID-tree kill preserved: " + script);
        assertFalse(script.contains("/IM"), "no image-name kill: " + script);
    }
}
