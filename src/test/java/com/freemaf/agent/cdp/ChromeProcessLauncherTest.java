package com.freemaf.agent.cdp;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
}
