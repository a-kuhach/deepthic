package com.freemaf.agent;

public final class AgentConstants {

    public static final long GENERATION_TIMEOUT_MS = 600_000L;
    public static final long SCRIPT_TIMEOUT_MS = 120_000L;
    public static final long MIN_INTERVAL_MS = 1000L;

    // S3 derived prompt budgets: site cap D44, frozen stage values D52, WIP compaction threshold D46.
    public static final int QWEN_REQUEST_CAP_CHARS = 131_072;
    public static final int PROMPT_SAFE_CAP_CHARS = 120_000;
    public static final int CONTEXT_PACK_MAX_CHARS = 60_000;
    public static final int PS_OUTPUT_LIMIT_CHARS = 50_000;
    public static final int WIP_COMPACTION_THRESHOLD_CHARS = 50_000;
    public static final int ATTACHMENTS_MAX_FILES = 20;
    public static final int ATTACHMENTS_MAX_SIZE_MB = 50;

    public static final int DIVIDER_THICKNESS_PX = 3;
    public static final double BOTTOM_ROW_WEIGHT = 1.0;
    public static final int STATUS_INDICATOR_SIZE_PX = 15;
    public static final int ROW1_BUTTON_MIN_HEIGHT_PX = 40;

    // S2 runtime topology: executor and reviewer instances plus the add-profile transient instance.
    public static final int EXECUTOR_PORT = 9301;
    public static final int REVIEWER_PORT = 9302;
    public static final int ADD_PROFILE_PORT = 9303;

    public static final String PROFILE_STORE_DIR = "agent/cache/qwen-profiles";
    public static final String POOL_STATE_FILE = "agent/cache/qwen-profiles/pool.json";

    public static final long ADD_PROFILE_LOGIN_WAIT_MS = 300_000L;
    public static final long ADD_PROFILE_POLL_MS = 500L;

    private AgentConstants() {}

}
