
package com.freemaf.agent;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {

    @Test

    void loadsExistingFile() {

        Config config = new Config();

        assertNotNull(config.getWindowTitle());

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

        assertEquals(7, config.getInt("window.title", 7));

    }


    @Test

    void watchdogDefaultsPresent() {

        assertEquals("1800", Config.DEFAULTS.get("watchdog.script.timeout.seconds"));

        assertEquals("1000", Config.DEFAULTS.get("watchdog.script.check.interval.ms"));

        assertEquals("1200", Config.DEFAULTS.get("watchdog.script.warn.threshold.seconds"));

    }

    @Test
    void sessionKeysDefaultsPresent() {
        assertEquals("0", Config.DEFAULTS.get("session.lastManagedHwnd"));
        assertEquals("", Config.DEFAULTS.get("session.lastManagedTitle"));
        assertEquals("EXECUTOR", Config.DEFAULTS.get("session.lastPhase"));
        assertEquals("0", Config.DEFAULTS.get("session.lastReviewerHwnd"));
        assertEquals("", Config.DEFAULTS.get("session.lastReviewerTitle"));
    }

    @Test
    void sessionSettersRoundTrip() {
        Config config = new Config();
        config.setLastManagedHwnd(12345L);
        config.setLastManagedTitle("DeepSeek - test");
        config.setLastPhase("JUDGE");
        config.setLastReviewerHwnd(67890L);
        config.setLastReviewerTitle("DeepSeek - review");
        try {
            Config reread = new Config();
            assertEquals(12345L, reread.getLastManagedHwnd());
            assertEquals("DeepSeek - test", reread.getLastManagedTitle());
            assertEquals("JUDGE", reread.getLastPhase());
            assertEquals(67890L, reread.getLastReviewerHwnd());
            assertEquals("DeepSeek - review", reread.getLastReviewerTitle());
        } finally {
            config.setLastManagedHwnd(0L);
            config.setLastManagedTitle("");
            config.setLastPhase("EXECUTOR");
            config.setLastReviewerHwnd(0L);
            config.setLastReviewerTitle("");
        }
    }

    @Test
    void sessionExecutorMessageCounterDefaults() {
        assertEquals("0", Config.DEFAULTS.get("session.executorMessageCount"));
        assertEquals("", Config.DEFAULTS.get("session.ignoredHwnds"));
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
    void ignoredHwndsRoundTripFiltersNonPositive() {
        Config config = new Config();
        List<Long> previous = config.getIgnoredHwnds();
        config.setIgnoredHwnds(List.of(-1L, 0L, 1L, 2L, 3L));
        try {
            Config reread = new Config();
            assertEquals(List.of(1L, 2L, 3L), reread.getIgnoredHwnds());
        } finally {
            config.setIgnoredHwnds(previous);
        }
    }

    @Test
    void ignoredHwndsTrimsToLastTwenty() {
        Config config = new Config();
        List<Long> previous = config.getIgnoredHwnds();
        List<Long> input = new ArrayList<>();
        for (long i = 1L; i <= 25L; i++) input.add(i);
        config.setIgnoredHwnds(input);
        try {
            Config reread = new Config();
            List<Long> got = reread.getIgnoredHwnds();
            assertEquals(20, got.size());
            assertEquals(6L, got.get(0));
            assertEquals(25L, got.get(19));
        } finally {
            config.setIgnoredHwnds(previous);
        }
    }

    @Test
    void migratedV4ResetsOnlyCalibrationKeys() {
        Config config = new Config();
        config.setMigratedV4(false);
        config.set("session.lastManagedHwnd", "7777777");
        config.set("window.work.x", "777");
        config.set("window.work.y", "888");
        config.set("watchdog.script.timeout.seconds", "5000");
        config.set("timeout.script_ms", "999999");
        config.set("marker.retry.max_attempts", "42");
        config.set("marker.send.dx", "111");
        config.set("marker.regenerate.dx", "222");
        config.set("marker.input_area.dy_offset", "-333");
        try {
            config.migrate();
            assertEquals("7777777", config.get("session.lastManagedHwnd", ""));
            assertEquals("777", config.get("window.work.x", ""));
            assertEquals("888", config.get("window.work.y", ""));
            assertEquals("5000", config.get("watchdog.script.timeout.seconds", ""));
            assertEquals("999999", config.get("timeout.script_ms", ""));
            assertEquals("42", config.get("marker.retry.max_attempts", ""));
            for (String key : Config.CALIBRATION_KEYS) {
                String expected = Config.DEFAULTS.get(key);
                if (expected != null) {
                    assertEquals(expected, config.get(key, null), "key " + key + " should be reset");
                }
            }
            assertTrue(config.isMigratedV4());
        } finally {
            config.set("session.lastManagedHwnd", Config.DEFAULTS.get("session.lastManagedHwnd"));
            config.set("window.work.x", Config.DEFAULTS.get("window.work.x"));
            config.set("window.work.y", Config.DEFAULTS.get("window.work.y"));
            config.set("watchdog.script.timeout.seconds", Config.DEFAULTS.get("watchdog.script.timeout.seconds"));
            config.set("timeout.script_ms", Config.DEFAULTS.get("timeout.script_ms"));
            config.set("marker.retry.max_attempts", Config.DEFAULTS.get("marker.retry.max_attempts"));
            config.set("config.migrated.v4", Config.DEFAULTS.get("config.migrated.v4"));
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void setSystemScalePercentRespectsRange() {
        Config config = new Config();
        int previous = config.getSystemScalePercent();
        try {
            config.setSystemScalePercent(0);
            assertEquals(0, config.getSystemScalePercent());
            config.setSystemScalePercent(50);
            assertEquals(0, config.getSystemScalePercent());
            config.setSystemScalePercent(300);
            assertEquals(0, config.getSystemScalePercent());
            config.setSystemScalePercent(100);
            assertEquals(100, config.getSystemScalePercent());
            config.setSystemScalePercent(225);
            assertEquals(225, config.getSystemScalePercent());
        } finally {
            config.setSystemScalePercent(previous);
        }
    }

    @Test
    void migratedV4Idempotent() {
        Config config = new Config();
        config.setMigratedV4(false);
        config.set("marker.send.dx", "111");
        try {
            config.migrate();
            assertEquals("609", config.get("marker.send.dx", ""));
            assertTrue(config.isMigratedV4());
            config.set("marker.send.dx", "999");
            config.migrate();
            assertEquals("999", config.get("marker.send.dx", ""));
        } finally {
            config.set("config.migrated.v4", Config.DEFAULTS.get("config.migrated.v4"));
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void windowGrowthAndSizeMaxDefaultsPresentAndRoundTrip() {
        assertEquals("10", Config.DEFAULTS.get("window.growth.step.px"));
        assertEquals("0", Config.DEFAULTS.get("window.size.max.width"));
        assertEquals("0", Config.DEFAULTS.get("window.size.max.height"));

        Config config = new Config();
        int prevStep = config.getWindowGrowthStepPx();
        int prevMaxW = config.getWindowSizeMaxWidth();
        int prevMaxH = config.getWindowSizeMaxHeight();
        try {
            config.setWindowGrowthStepPx(15);
            config.setWindowSizeMaxWidth(1400);
            config.setWindowSizeMaxHeight(900);
            Config reread = new Config();
            assertEquals(15, reread.getWindowGrowthStepPx());
            assertEquals(1400, reread.getWindowSizeMaxWidth());
            assertEquals(900, reread.getWindowSizeMaxHeight());

            // negative step -> no-op, previous value preserved
            int before = config.getWindowGrowthStepPx();
            config.setWindowGrowthStepPx(0);
            assertEquals(before, config.getWindowGrowthStepPx());
            config.setWindowGrowthStepPx(-5);
            assertEquals(before, config.getWindowGrowthStepPx());

            // negative max width/height -> no-op
            int beforeW = config.getWindowSizeMaxWidth();
            int beforeH = config.getWindowSizeMaxHeight();
            config.setWindowSizeMaxWidth(-1);
            config.setWindowSizeMaxHeight(-1);
            assertEquals(beforeW, config.getWindowSizeMaxWidth());
            assertEquals(beforeH, config.getWindowSizeMaxHeight());
        } finally {
            config.setWindowGrowthStepPx(prevStep);
            config.setWindowSizeMaxWidth(prevMaxW);
            config.setWindowSizeMaxHeight(prevMaxH);
        }
    }

    @Test
    void deprecatedMarkerKeysRemainInDefaultsForMigrationCompat() {
        assertEquals("0", Config.DEFAULTS.get("marker.input_area.dy_offset"));
        assertTrue(Config.CALIBRATION_KEYS.contains("marker.input_area.dy_offset"));
        assertTrue(Config.CALIBRATION_KEYS.contains("marker.send.dx"));
        assertTrue(Config.CALIBRATION_KEYS.contains("marker.input_field.dx"));
        assertTrue(Config.CALIBRATION_KEYS.contains("marker.regenerate.dy"));
    }

    @Test
    void contextPackMaxCharsDefaultIs60000() {
        Config config = new Config();
        String previous = String.valueOf(config.getInt("context.pack.max.chars", 0));
        try {
            config.set("context.pack.max.chars", Config.DEFAULTS.get("context.pack.max.chars"));
            assertEquals(60000, config.getContextPackMaxChars());
        } finally {
            config.set("context.pack.max.chars", previous);
        }
    }

    @Test
    void contextPackMaxCharsRejectsLowValue() {
        Config config = new Config();
        config.set("context.pack.max.chars", "500");
        assertEquals(60000, config.getContextPackMaxChars());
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
    void migratedV7PromotesCdpEnabledForExistingProfiles() {
        Config config = new Config();
        String prevV7 = config.get("config.migrated.v7", "false");
        String prevCdp = config.get("cdp.enabled", "false");
        config.set("config.migrated.v7", "false");
        config.set("cdp.enabled", "false");
        try {
            config.migrate();
            assertEquals("true", config.get("cdp.enabled", ""));
            assertTrue(config.isMigratedV7());
        } finally {
            config.set("config.migrated.v7", prevV7);
            config.set("cdp.enabled", prevCdp);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void migratedV7DoesNotReapplyAfterFirstRun() {
        Config config = new Config();
        String prevV7 = config.get("config.migrated.v7", "false");
        String prevCdp = config.get("cdp.enabled", "false");
        config.set("config.migrated.v7", "true");
        config.set("cdp.enabled", "false");
        try {
            config.migrate();
            assertEquals("false", config.get("cdp.enabled", ""));
            assertTrue(config.isMigratedV7());
        } finally {
            config.set("config.migrated.v7", prevV7);
            config.set("cdp.enabled", prevCdp);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void migratedV7Idempotent() {
        Config config = new Config();
        String prevV7 = config.get("config.migrated.v7", "false");
        String prevCdp = config.get("cdp.enabled", "false");
        config.set("config.migrated.v7", "false");
        config.set("cdp.enabled", "false");
        try {
            config.migrate();
            assertEquals("true", config.get("cdp.enabled", ""));
            assertTrue(config.isMigratedV7());
            config.migrate();
            assertEquals("true", config.get("cdp.enabled", ""));
            assertTrue(config.isMigratedV7());
        } finally {
            config.set("config.migrated.v7", prevV7);
            config.set("cdp.enabled", prevCdp);
            try { config.save(); } catch (Exception ignored) { }
        }
    }



    @Test

    void migratedV8LowersDefaultCapTo12000() {

        Config config = new Config();

        String prevV8 = config.get("config.migrated.v8", "false");
        String prevV9 = config.get("config.migrated.v9", "false");

        String prevCap = config.get("context.pack.max.chars", "100000");

        config.set("config.migrated.v8", "false");
        config.set("config.migrated.v9", "true");

        config.set("context.pack.max.chars", "100000");

        try {

            config.migrate();

            assertEquals("12000", config.get("context.pack.max.chars", ""));

            assertTrue(config.isMigratedV8());

        } finally {

            config.set("config.migrated.v8", prevV8);
            config.set("config.migrated.v9", prevV9);

            config.set("context.pack.max.chars", prevCap);

            try { config.save(); } catch (Exception ignored) { }

        }

    }



    @Test

    void migratedV8PreservesUserValueBelowDefault() {

        Config config = new Config();

        String prevV8 = config.get("config.migrated.v8", "false");
        String prevV9 = config.get("config.migrated.v9", "false");

        String prevCap = config.get("context.pack.max.chars", "100000");

        config.set("config.migrated.v8", "false");
        config.set("config.migrated.v9", "true");

        config.set("context.pack.max.chars", "5000");

        try {

            config.migrate();

            assertEquals("5000", config.get("context.pack.max.chars", ""));

            assertTrue(config.isMigratedV8());

        } finally {

            config.set("config.migrated.v8", prevV8);
            config.set("config.migrated.v9", prevV9);

            config.set("context.pack.max.chars", prevCap);

            try { config.save(); } catch (Exception ignored) { }

        }

    }



    @Test

    void migratedV8Idempotent() {

        Config config = new Config();

        String prevV8 = config.get("config.migrated.v8", "false");
        String prevV9 = config.get("config.migrated.v9", "false");

        String prevCap = config.get("context.pack.max.chars", "100000");

        config.set("config.migrated.v8", "false");
        config.set("config.migrated.v9", "true");

        config.set("context.pack.max.chars", "50000");

        try {

            config.migrate();

            assertEquals("12000", config.get("context.pack.max.chars", ""));

            config.set("context.pack.max.chars", "8000");

            config.migrate();

            assertEquals("8000", config.get("context.pack.max.chars", ""));

            assertTrue(config.isMigratedV8());

        } finally {

            config.set("config.migrated.v8", prevV8);
            config.set("config.migrated.v9", prevV9);

            config.set("context.pack.max.chars", prevCap);

            try { config.save(); } catch (Exception ignored) { }

        }

    }

    @Test
    void migratedV9PromotesLegacyCoupledKeys() {
        Config config = new Config();
        String prevV9 = config.get("config.migrated.v9", "false");
        String prevCtx = config.get("context.pack.max.chars", "");
        String prevOut = config.get("ps.output.limit_chars", "");
        String prevGen = config.get("timeout.generation_ms", "");
        config.set("config.migrated.v9", "false");
        config.set("context.pack.max.chars", "12000");
        config.set("ps.output.limit_chars", "60000");
        config.set("timeout.generation_ms", "180000");
        try {
            config.migrate();
            assertEquals("60000", config.get("context.pack.max.chars", ""));
            assertEquals("50000", config.get("ps.output.limit_chars", ""));
            assertEquals("600000", config.get("timeout.generation_ms", ""));
            assertTrue(config.isMigratedV9());
        } finally {
            config.set("config.migrated.v9", prevV9);
            config.set("context.pack.max.chars", prevCtx);
            config.set("ps.output.limit_chars", prevOut);
            config.set("timeout.generation_ms", prevGen);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void migratedV9IdempotentAndPreservesLaterOverride() {
        Config config = new Config();
        String prevV9 = config.get("config.migrated.v9", "false");
        String prevCtx = config.get("context.pack.max.chars", "");
        String prevOut = config.get("ps.output.limit_chars", "");
        String prevGen = config.get("timeout.generation_ms", "");
        config.set("config.migrated.v9", "false");
        config.set("context.pack.max.chars", "12000");
        config.set("ps.output.limit_chars", "60000");
        config.set("timeout.generation_ms", "180000");
        try {
            config.migrate();
            assertEquals("60000", config.get("context.pack.max.chars", ""));
            assertTrue(config.isMigratedV9());
            config.set("context.pack.max.chars", "70000");
            config.migrate();
            assertEquals("70000", config.get("context.pack.max.chars", ""));
        } finally {
            config.set("config.migrated.v9", prevV9);
            config.set("context.pack.max.chars", prevCtx);
            config.set("ps.output.limit_chars", prevOut);
            config.set("timeout.generation_ms", prevGen);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void migratedV9AppliesWhenV8AlreadyTrue() {
        Config config = new Config();
        String prevV8 = config.get("config.migrated.v8", "false");
        String prevV9 = config.get("config.migrated.v9", "false");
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
            assertEquals("60000", config.get("context.pack.max.chars", ""));
            assertEquals("50000", config.get("ps.output.limit_chars", ""));
            assertEquals("600000", config.get("timeout.generation_ms", ""));
            assertTrue(config.isMigratedV9());
        } finally {
            config.set("config.migrated.v8", prevV8);
            config.set("config.migrated.v9", prevV9);
            config.set("context.pack.max.chars", prevCtx);
            config.set("ps.output.limit_chars", prevOut);
            config.set("timeout.generation_ms", prevGen);
            try { config.save(); } catch (Exception ignored) { }
        }
    }

    @Test
    void defaultsContainsMigratedV9FalseAndKeyCount113() {
        assertEquals("false", Config.DEFAULTS.get("config.migrated.v9"));
        assertEquals(113, Config.DEFAULTS.size());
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
}
