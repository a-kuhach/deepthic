
package com.freemaf.agent;

import java.io.IOException;

import java.io.Reader;

import java.io.Writer;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;

import java.nio.file.Path;

import java.util.LinkedHashMap;

import java.util.Map;

import java.util.Properties;

public final class Config {

    private static final Path FILE = Path.of("agent", "config.properties");

    static final Map<String, String> DEFAULTS = new LinkedHashMap<>();

    static {

        DEFAULTS.put("chrome.exe.path", "");

        DEFAULTS.put("timeout.generation_ms", "600000");

        DEFAULTS.put("timeout.script_ms", "120000");

        DEFAULTS.put("timeout.scroll_ms", "30000");

        DEFAULTS.put("timeout.new_window_ms", "45000");

        DEFAULTS.put("attachments.max_files", "20");

        DEFAULTS.put("attachments.max_size_mb", "50");

        DEFAULTS.put("timeout.attach_upload_ms", "120000");

        DEFAULTS.put("timeout.attach_poll_ms", "500");

        // DECISION P18-3 [j18:P18-3] - KEEP-25 frozen; wire the literal to AgentConstants so MIN_INTERVAL_MS stays live.
        DEFAULTS.put("min_interval_ms", String.valueOf(AgentConstants.MIN_INTERVAL_MS));

        DEFAULTS.put("max_retries", "3");

        DEFAULTS.put("max_copy_retries", "3");

        DEFAULTS.put("debug.show_in_chat", "true");

        DEFAULTS.put("speed.mode", "INSTANT");

        DEFAULTS.put("ps.output.limit_chars", String.valueOf(AgentConstants.PS_OUTPUT_LIMIT_CHARS));
        DEFAULTS.put("watchdog.script.timeout.seconds", "1800");
        DEFAULTS.put("watchdog.script.check.interval.ms", "1000");
        DEFAULTS.put("watchdog.script.warn.threshold.seconds", "1200");
        // DECISION R5-N [j10:S5-CHUNK2-PLAN-ISSUED-20261219_111427]: KEEP-25 is frozen. This key and
        //   its accessors stay even though the S2 engine no longer reads them; the legacy 100-counter
        //   path is gone. Removing them is out of scope for this epic.
        DEFAULTS.put("session.executorMessageCount", "0");
        DEFAULTS.put("session.resumeAfterStop", "false");
        DEFAULTS.put("session.resumeAfterStopRole", "EXECUTOR");
        DEFAULTS.put("cdp.executor.tabId", "");
        DEFAULTS.put("cdp.reviewer.tabId", "");
        DEFAULTS.put("context.pack.max.chars", String.valueOf(AgentConstants.CONTEXT_PACK_MAX_CHARS));
        DEFAULTS.put("history.max.files.per.subfolder", "100");

    }

    private final Properties props = new Properties();

    public Config() {

        for (Map.Entry<String, String> e : DEFAULTS.entrySet()) {

            props.setProperty(e.getKey(), e.getValue());

        }

        if (Files.exists(FILE)) {

            try (Reader reader = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {

                props.load(reader);

                AppLogger.info("Config loaded from " + FILE.toAbsolutePath());

                migrate();

            } catch (IOException e) {

                AppLogger.warn("Config load failed: " + e.getMessage());

            }

        } else {

            AppLogger.info("Config not found, creating default at " + FILE.toAbsolutePath());

            try { save(); } catch (IOException e) {

                AppLogger.warn("Failed to create default config: " + e.getMessage());

            }

        }

    }

    void migrate() {
        boolean changed = false;

        // S5.4: the v2..v9 schema-flag chain is removed. The three coupled budget keys are
        // normalized unconditionally and idempotently on every load (supersedes the v9 promotion).
        changed |= normalizeKey("context.pack.max.chars", String.valueOf(AgentConstants.CONTEXT_PACK_MAX_CHARS));
        changed |= normalizeKey("ps.output.limit_chars", String.valueOf(AgentConstants.PS_OUTPUT_LIMIT_CHARS));
        changed |= normalizeKey("timeout.generation_ms", String.valueOf(AgentConstants.GENERATION_TIMEOUT_MS));

java.util.List<String> obsolete = new java.util.ArrayList<>();
        for (Object rawKey : props.keySet()) {
            String key = String.valueOf(rawKey);
            if (!DEFAULTS.containsKey(key)) obsolete.add(key);
        }
        if (!obsolete.isEmpty()) {
            for (String key : obsolete) props.remove(key);
            AppLogger.info("Config: removed obsolete keys (" + obsolete.size() + "): " + obsolete);
            changed = true;
        }

        if (changed) {
            try { save(); }
            catch (IOException e) { AppLogger.warn("Config: failed to persist migration: " + e.getMessage()); }
        }
    }

    // DECISION R5-M [j10:S5-CHUNK2-PLAN-ISSUED-20261219_111427]: the three coupled keys are
    //   normalized on EVERY load, idempotently, overwriting user-customised values. This
    //   SUPERSEDES the S3 promotes-once clause. Values come from AgentConstants, not from here.
    //   Bitwise OR assignment is required so all three always run; a short-circuit OR skips keys.
    private boolean normalizeKey(String key, String target) {
        String current = props.getProperty(key);
        if (target.equals(current)) return false;
        props.setProperty(key, target);
        AppLogger.info("Config: normalized " + key + " " + current + " to " + target);
        return true;
    }

    public int getInt(String key, int defaultValue) {

        String value = props.getProperty(key);

        if (value == null || value.isBlank()) return defaultValue;

        try { return Integer.parseInt(value.trim()); }

        catch (NumberFormatException e) {

            AppLogger.warn("Invalid int config " + key + ": " + value);

            return defaultValue;

        }

    }

    public long getLong(String key, long defaultValue) {

        String value = props.getProperty(key);

        if (value == null || value.isBlank()) return defaultValue;

        try { return Long.parseLong(value.trim()); }

        catch (NumberFormatException e) {

            AppLogger.warn("Invalid long config " + key + ": " + value);

            return defaultValue;

        }

    }

    public boolean getBoolean(String key, boolean defaultValue) {

        String value = props.getProperty(key);

        if (value == null || value.isBlank()) return defaultValue;

        return Boolean.parseBoolean(value.trim());

    }

    public String get(String key, String defaultValue) { return props.getProperty(key, defaultValue); }

    public void set(String key, String value) { props.setProperty(key, value); }

    public void save() throws IOException {

        Path parent = FILE.getParent();

        if (parent != null) Files.createDirectories(parent);

        try (Writer writer = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8)) {

            props.store(writer, "Deepthic config");

        }

    }


    public long getScriptTimeoutSeconds() {
        return getLong("watchdog.script.timeout.seconds", 1800L);
    }

    public long getScriptCheckIntervalMs() {
        return getLong("watchdog.script.check.interval.ms", 1000L);
    }

        public long getScriptWarnThresholdSeconds() {

        return getLong("watchdog.script.warn.threshold.seconds", 1200L);

    }



    public void persist() {

        try {

            save();

        } catch (IOException e) {

            AppLogger.warn("Config persist failed: " + e.getMessage());

        }

    }


    public long getExecutorMessageCount() {
        long value = getLong("session.executorMessageCount", 0L);
        return value < 0 ? 0L : value;
    }

    public void setExecutorMessageCount(long count) {
        props.setProperty("session.executorMessageCount", String.valueOf(count < 0 ? 0L : count));
        persist();
    }

    public boolean getResumeAfterStop() {
        return getBoolean("session.resumeAfterStop", false);
    }

    public void setResumeAfterStop(boolean value) {
        props.setProperty("session.resumeAfterStop", String.valueOf(value));
        persist();
    }




    public String getResumeAfterStopRole() {

        String v = get("session.resumeAfterStopRole", "EXECUTOR");

        return (v == null || v.isBlank()) ? "EXECUTOR" : v;

    }



    public void setResumeAfterStopRole(String role) {

        props.setProperty("session.resumeAfterStopRole", (role == null || role.isBlank()) ? "EXECUTOR" : role);

        persist();

    }


    public String getCdpExecutorTabId() { return get("cdp.executor.tabId", ""); }
    public void setCdpExecutorTabId(String tabId) { props.setProperty("cdp.executor.tabId", tabId == null ? "" : tabId); persist(); }
    public String getCdpReviewerTabId() { return get("cdp.reviewer.tabId", ""); }
    public void setCdpReviewerTabId(String tabId) { props.setProperty("cdp.reviewer.tabId", tabId == null ? "" : tabId); persist(); }

    public int getContextPackMaxChars() {
        int v = getInt("context.pack.max.chars", AgentConstants.CONTEXT_PACK_MAX_CHARS);
        return v >= 1000 ? v : AgentConstants.CONTEXT_PACK_MAX_CHARS;
    }

    public int getHistoryMaxFilesPerSubfolder() {
        int v = getInt("history.max.files.per.subfolder", 100);
        return v >= 1 ? v : 100;
    }

    public int getAttachmentsMaxFiles() {
        int v = getInt("attachments.max_files", AgentConstants.ATTACHMENTS_MAX_FILES);
        return v >= 1 ? v : AgentConstants.ATTACHMENTS_MAX_FILES;
    }

    public int getAttachmentsMaxSizeMb() {
        int v = getInt("attachments.max_size_mb", AgentConstants.ATTACHMENTS_MAX_SIZE_MB);
        return v >= 1 ? v : AgentConstants.ATTACHMENTS_MAX_SIZE_MB;
    }

}
