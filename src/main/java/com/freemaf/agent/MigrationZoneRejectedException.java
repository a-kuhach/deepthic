package com.freemaf.agent;
/**
 * Step 2.4.4 (R2-G, D43, D48): thrown when a response fails to parse inside the migration ban zone,
 * where regeneration is FORBIDDEN. The loop answers it with one rejection-plus-reminder send that
 * consumes a generation, or force-closes the session when the budget is already exhausted.
 */
// DECISION D43 [j01] + D48 [j01]: once the migration warning zone starts (generations 43-45), regeneration
//   is FORBIDDEN. Instead a rejection-plus-reminder send consumes the generation. This exception is thrown
//   when a parse fails inside the migration zone so the loop sends the reminder rather than clicking regenerate.
public class MigrationZoneRejectedException extends RuntimeException {
    public MigrationZoneRejectedException(String message) {
        super(message);
    }
}

