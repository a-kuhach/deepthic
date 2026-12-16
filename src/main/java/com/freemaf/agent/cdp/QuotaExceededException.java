package com.freemaf.agent.cdp;
/**
 * Thrown when the Qwen quota banner occupies the assistant slot and the generation limit
 * is reached. Extends IllegalStateException so existing banner-handling callers and tests
 * stay compatible; getValidResponse catches it to run the bounded R4 model fallback.
 */
public class QuotaExceededException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    public QuotaExceededException(String message) {
        super(message);
    }
}
