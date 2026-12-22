package com.freemaf.agent.cdp;

/**
 * Thrown when all three Qwen model tiers (Qwen4-Max, Qwen3.8-Max, Qwen3.8-Omni-Flash)
 * quotas are exhausted on the current account.
 * The pipeline must pause and request a new account; no further sends are attempted.
 * Carries the pool account nickname so the terminal message can name the exhausted account.
 */
// DECISION D-b [j14:A14-DEFAULTS-ACCEPTED-20261221] - renamed from BothModelsExhaustedException
//   to AllModelsExhaustedException for the S7 three-tier policy. The old two-model name was
//   incorrect once the third tier (Qwen3.8-Omni-Flash, generations 31-45) was added.
//   Extends QuotaExceededException; carries the exhausted account nickname.
public class AllModelsExhaustedException extends QuotaExceededException {
    private static final long serialVersionUID = 1L;
    private final String nickname;

    public AllModelsExhaustedException(String message, String nickname) {
        super(message);
        this.nickname = nickname == null ? "" : nickname;
    }

    public AllModelsExhaustedException(String message, String nickname, Throwable cause) {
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
