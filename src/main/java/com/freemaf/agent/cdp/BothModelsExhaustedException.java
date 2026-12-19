package com.freemaf.agent.cdp;

/**
 * Thrown when both Qwen4-Max and Qwen3.8-Max quotas are exhausted on the current account.
 * The pipeline must pause and request a new account; no further sends are attempted.
 * Carries the pool account nickname so the terminal message can name the exhausted account.
 */
// DECISION [j05:S2-2.3R10-AMEND-20261217_201622]: double model exhaustion is TERMINAL. When the quota
//   banner persists after the single Qwen3.8-Max fallback, or the account is already on the fallback model,
//   this exception is thrown instead of looping edit-resend. It carries the exhausted account nickname and
//   routes to the one-new-profile recovery; it extends QuotaExceededException.
public class BothModelsExhaustedException extends QuotaExceededException {
    private static final long serialVersionUID = 1L;
    private final String nickname;

    public BothModelsExhaustedException(String message, String nickname) {
        super(message);
        this.nickname = nickname == null ? "" : nickname;
    }

    public BothModelsExhaustedException(String message, String nickname, Throwable cause) {
        super(message);
        this.nickname = nickname == null ? "" : nickname;
        if (cause != null) {
            initCause(cause);
        }
    }

    public String nickname() {
        return nickname;
    }
}
