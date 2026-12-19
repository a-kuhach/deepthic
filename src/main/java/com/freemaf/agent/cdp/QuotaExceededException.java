package com.freemaf.agent.cdp;
/**
 * Thrown when the Qwen quota banner occupies the assistant slot and the generation limit
 * is reached. Extends IllegalStateException so existing banner-handling callers and tests
 * stay compatible; getValidResponse catches it to run the bounded R4 model fallback.
 */
// DECISION R4 [j05:S2-2.3.3-CRUN-20261216_214735]: on a quota banner the framework does NOT pause; it
//   switches to Qwen3.8-Max and edit-resends the last own message, at most ONE fallback per call. This
//   exception signals that quota state so getValidResponse can run the bounded fallback, then a named error,
//   never a pause loop.
public class QuotaExceededException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    public QuotaExceededException(String message) {
        super(message);
    }
}
