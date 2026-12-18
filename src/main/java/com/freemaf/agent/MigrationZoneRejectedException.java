package com.freemaf.agent;
/**
 * Step 2.4.4 (R2-G, D43, D48): thrown when a response fails to parse inside the migration ban zone,
 * where regeneration is FORBIDDEN. The loop answers it with one rejection-plus-reminder send that
 * consumes a generation, or force-closes the session when the budget is already exhausted.
 */
public class MigrationZoneRejectedException extends RuntimeException {
    public MigrationZoneRejectedException(String message) {
        super(message);
    }
}
