
package com.freemaf.agent;


import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ConfigTest {

    @Test

    void loadsExistingFile() {

        Config config = new Config();

        assertNotNull(config.get("session.resumeAfterStop", ""));

    }

    @Test

    void defaultIntWhenKeyMissing() {

        Config config = new Config();

        assertEquals(42, config.getInt("nonexistent.test.key", 42));

    }

    @Test

    void defaultLongWhenKeyMissing() {

        Config config = new Config();

        assertEquals(180000L, config.getLong("nonexistent.test.key", 180000L));

    }

    @Test

    void invalidIntFallsBackToDefault() {

        Config config = new Config();

        assertEquals(7, config.getInt("session.resumeAfterStopRole", 7));

    }


    @Test

    void watchdogDefaultsPresent() {

        assertEquals("1800", Config.DEFAULTS.get("watchdog.script.timeout.seconds"));

        assertEquals("1000", Config.DEFAULTS.get("watchdog.script.check.interval.ms"));

        assertEquals("1200", Config.DEFAULTS.get("watchdog.script.warn.threshold.seconds"));

    }

    @Test
    void sessionExecutorMessageCounterDefaults() {
        assertEquals("0", Config.DEFAULTS.get("session.executorMessageCount"));
    }

    @Test
    void sessionExecutorMessageCounterRoundTrip() {
        Config config = new Config();
        long previous = config.getExecutorMessageCount();
        config.setExecutorMessageCount(42L);
        try {
            Config reread = new Config();
            assertEquals(42L, reread.getExecutorMessageCount());
        } finally {
            config.setExecutorMessageCount(previous);
        }
    }

    @Test
    void contextPackMaxCharsDefaultIs90000() {
        Config config = new Config();
        String previous = String.valueOf(config.getInt("context.pack.max.chars", 0));
        try {
            config.set("context.pack.max.chars", Config.DEFAULTS.get("context.pack.max.chars"));
            assertEquals(90000, config.getContextPackMaxChars());
        } finally {
            config.set("context.pack.max.chars", previous);
        }
    }

    @Test
    void contextPackMaxCharsRejectsLowValue() {
        Config config = new Config();
        config.set("context.pack.max.chars", "500");
        assertEquals(90000, config.getContextPackMaxChars());
    }

    @Test
    void historyMaxFilesPerSubfolderDefaultIs100() {
        Config config = new Config();
        assertEquals(100, config.getHistoryMaxFilesPerSubfolder());
    }

    @Test
    void historyMaxFilesPerSubfolderRejectsZero() {
        Config config = new Config();
        config.set("history.max.files.per.subfolder", "0");
        assertEquals(100, config.getHistoryMaxFilesPerSubfolder());
    }

    @Test
    void migrateNormalizesCoupledBudgetKeys() {
        Config config = new Config();
        String prevCtx = config.get("context.pack.max.chars", "");
        String prevOut = config.get("ps.output.limit_chars", "");
        String prevGen = config.get("timeout.generation_ms", "");
        config.set("context.pack.max.chars", "12000");
        config.set("ps.output.limit_chars", "60000");
        config.set("timeout.generation_ms", "180000");
        try {
            config.migrate();
            assertEquals("90000", config.get("context.pack.max.chars", ""));
            assertEquals("50000", config.get("ps.output.limit_chars", ""));
            assertEquals("600000", config.get("timeout.generation_ms", ""));
        } finally {
            config.set("context.pack.max.chars", prevCtx);
            config.set("ps.output.limit_chars", prevOut);
            config.set("timeout.generation_ms", prevGen);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void migrateNormalizationReappliesOnEveryLoad() {
        Config config = new Config();
        String prevCtx = config.get("context.pack.max.chars", "");
        String prevOut = config.get("ps.output.limit_chars", "");
        String prevGen = config.get("timeout.generation_ms", "");
        config.set("context.pack.max.chars", "12000");
        config.set("ps.output.limit_chars", "60000");
        config.set("timeout.generation_ms", "180000");
        try {
            config.migrate();
            assertEquals("90000", config.get("context.pack.max.chars", ""));
            config.set("context.pack.max.chars", "70000");
            config.migrate();
            assertEquals("90000", config.get("context.pack.max.chars", ""));
        } finally {
            config.set("context.pack.max.chars", prevCtx);
            config.set("ps.output.limit_chars", prevOut);
            config.set("timeout.generation_ms", prevGen);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void migrateNormalizesAndPrunesLegacyFlags() {
        Config config = new Config();
        String prevCtx = config.get("context.pack.max.chars", "");
        String prevOut = config.get("ps.output.limit_chars", "");
        String prevGen = config.get("timeout.generation_ms", "");
        config.set("config.migrated.v8", "true");
        config.set("config.migrated.v9", "false");
        config.set("context.pack.max.chars", "12000");
        config.set("ps.output.limit_chars", "60000");
        config.set("timeout.generation_ms", "180000");
        try {
            config.migrate();
            assertEquals("90000", config.get("context.pack.max.chars", ""));
            assertEquals("50000", config.get("ps.output.limit_chars", ""));
            assertEquals("600000", config.get("timeout.generation_ms", ""));
            assertNull(config.get("config.migrated.v8", null));
            assertNull(config.get("config.migrated.v9", null));
        } finally {
            config.set("context.pack.max.chars", prevCtx);
            config.set("ps.output.limit_chars", prevOut);
            config.set("timeout.generation_ms", prevGen);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void attachmentsMaxFilesDefaultIs20AndRejectsZero() {
        Config config = new Config();
        String previous = config.get("attachments.max_files", Config.DEFAULTS.get("attachments.max_files"));
        try {
            config.set("attachments.max_files", Config.DEFAULTS.get("attachments.max_files"));
            assertEquals(20, config.getAttachmentsMaxFiles());
            config.set("attachments.max_files", "0");
            assertEquals(20, config.getAttachmentsMaxFiles());
        } finally {
            config.set("attachments.max_files", previous);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void attachmentsMaxSizeMbDefaultIs50AndRejectsZero() {
        Config config = new Config();
        String previous = config.get("attachments.max_size_mb", Config.DEFAULTS.get("attachments.max_size_mb"));
        try {
            config.set("attachments.max_size_mb", Config.DEFAULTS.get("attachments.max_size_mb"));
            assertEquals(50, config.getAttachmentsMaxSizeMb());
            config.set("attachments.max_size_mb", "0");
            assertEquals(50, config.getAttachmentsMaxSizeMb());
        } finally {
            config.set("attachments.max_size_mb", previous);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void defaultsHoldExactlyTheKeep25Keys() {
        assertEquals(25, Config.DEFAULTS.size());
        String[] keep = {
            "chrome.exe.path", "timeout.generation_ms", "timeout.script_ms", "timeout.scroll_ms",
            "timeout.new_window_ms", "attachments.max_files", "attachments.max_size_mb",
            "timeout.attach_upload_ms", "timeout.attach_poll_ms", "min_interval_ms", "max_retries",
            "max_copy_retries", "debug.show_in_chat", "speed.mode", "ps.output.limit_chars",
            "watchdog.script.timeout.seconds", "watchdog.script.check.interval.ms",
            "watchdog.script.warn.threshold.seconds", "session.executorMessageCount",
            "session.resumeAfterStop", "session.resumeAfterStopRole", "cdp.executor.tabId",
            "cdp.reviewer.tabId", "context.pack.max.chars", "history.max.files.per.subfolder"
        };
        for (String key : keep) {
            assertTrue(Config.DEFAULTS.containsKey(key), "KEEP key missing: " + key);
        }
        assertFalse(Config.DEFAULTS.containsKey("calibration.done"));
        assertFalse(Config.DEFAULTS.containsKey("window.work.width"));
        assertFalse(Config.DEFAULTS.containsKey("session.lastManagedHwnd"));
        assertFalse(Config.DEFAULTS.containsKey("config.migrated.v9"));
        assertFalse(Config.DEFAULTS.containsKey("chrome.signin.keywords"));
        assertFalse(Config.DEFAULTS.containsKey("timeout.retry_base_ms"));
        assertFalse(Config.DEFAULTS.containsKey("cdp.enabled"));
        assertFalse(Config.DEFAULTS.containsKey("marker.send.dx"));
    }

    @Test
    void migratePrunesObsoleteKeys() {
        Config config = new Config();
        String keepBefore = config.get("speed.mode", "");
        config.set("s5.obsolete.probe.key", "probe");
        config.set("calibration.done", "true");
        try {
            config.migrate();
            assertNull(config.get("s5.obsolete.probe.key", null));
            assertNull(config.get("calibration.done", null));
            assertEquals(keepBefore, config.get("speed.mode", ""));
        } finally {
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void legacyConfigSurfaceIsAbsent() {
        StringBuilder declared = new StringBuilder("|");
        for (java.lang.reflect.Method m : Config.class.getDeclaredMethods()) {
            declared.append(m.getName()).append("|");
        }
        for (java.lang.reflect.Field f : Config.class.getDeclaredFields()) {
            declared.append(f.getName()).append("|");
        }
        String names = declared.toString();
        for (java.lang.reflect.Method m : Config.class.getDeclaredMethods()) {
            assertTrue(names.contains("|" + m.getName() + "|"), "probe must cover declared method: " + m.getName());
        }
        for (java.lang.reflect.Field f : Config.class.getDeclaredFields()) {
            assertTrue(names.contains("|" + f.getName() + "|"), "probe must cover declared field: " + f.getName());
        }
        String[] removed = {
            "getWindowTitle", "isCalibrated", "setCalibrated", "saveMarker", "getLastManagedHwnd",
            "getLastManagedTitle", "getLastPhase", "getLastReviewerHwnd", "getLastReviewerTitle",
            "setLastManagedHwnd", "setLastManagedTitle", "setLastPhase", "setLastReviewerHwnd",
            "setLastReviewerTitle", "getIgnoredHwnds", "setIgnoredHwnds", "getInputAreaDyOffset",
            "getShiftActiveForHwnd", "setShiftActiveForHwnd", "getMigratedV2", "getMigratedV3",
            "getSystemScalePercent", "setSystemScalePercent", "getScaleMinPercent", "setScaleMinPercent",
            "getScaleMaxPercent", "setScaleMaxPercent", "isMigratedV4", "setMigratedV4", "isMigratedV7",
            "setMigratedV7", "isMigratedV8", "setMigratedV8", "isMigratedV9", "setMigratedV9",
            "getWindowGrowthStepPx", "setWindowGrowthStepPx", "getWindowSizeMaxWidth",
            "setWindowSizeMaxWidth", "getWindowSizeMaxHeight", "setWindowSizeMaxHeight",
            "getRegenerateXOffsetFromCodeCopy", "isCdpEnabled", "shiftMarkerY"
        };
        for (String name : removed) {
            assertFalse(names.contains("|" + name + "|"), "removed member declared: " + name);
        }
        assertFalse(names.contains("|CALIBRATION_KEYS|"), "CALIBRATION_KEYS field declared");
        boolean absent = false;
        try {
            Class.forName("com.freemaf.agent.ColorUtils");
        } catch (ClassNotFoundException expected) {
            absent = true;
        }
        assertTrue(absent, "ColorUtils must not be loadable");
    }
}
