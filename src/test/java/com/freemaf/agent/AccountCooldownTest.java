package com.freemaf.agent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
/**
 * Step 2.5.1 unit tests for the pure 24 h cooldown rule (D18, R2-J).
 * The boundary is locked at one millisecond before 24 h versus exactly 24 h.
 */
class AccountCooldownTest {

    private static final long BASE = 1_700_000_000_000L;

    @Test
    void cooldownConstantIsExactlyTwentyFourHours() {
        assertEquals(86_400_000L, AccountCooldown.COOLDOWN_MS);
        assertEquals(24L * 60L * 60L * 1000L, AccountCooldown.COOLDOWN_MS);
    }

    @Test
    void neverClosedAccountIsReadyWithZeroRemaining() {
        assertTrue(AccountCooldown.ready(0L, BASE));
        assertEquals(0L, AccountCooldown.remainingMs(0L, BASE));
    }

    @Test
    void negativeClosedAtIsTreatedAsNeverClosed() {
        assertTrue(AccountCooldown.ready(-1L, BASE));
        assertEquals(0L, AccountCooldown.remainingMs(-1L, BASE));
    }

    @Test
    void notReadyOneMillisecondBeforeTwentyFourHours() {
        long now = BASE + AccountCooldown.COOLDOWN_MS - 1L;
        assertFalse(AccountCooldown.ready(BASE, now), "one millisecond short of 24 h must not be ready");
        assertEquals(1L, AccountCooldown.remainingMs(BASE, now));
    }

    @Test
    void readyAtExactlyTwentyFourHours() {
        long now = BASE + AccountCooldown.COOLDOWN_MS;
        assertTrue(AccountCooldown.ready(BASE, now), "exactly 24 h must be ready");
        assertEquals(0L, AccountCooldown.remainingMs(BASE, now));
    }

    @Test
    void readyAfterMoreThanTwentyFourHoursAndRemainingClampedAtZero() {
        long now = BASE + 2L * AccountCooldown.COOLDOWN_MS;
        assertTrue(AccountCooldown.ready(BASE, now));
        assertEquals(0L, AccountCooldown.remainingMs(BASE, now));
    }

    @Test
    void remainingIsTheFullPeriodAtClosureAndDecreasesMonotonically() {
        assertEquals(AccountCooldown.COOLDOWN_MS, AccountCooldown.remainingMs(BASE, BASE));
        long half = AccountCooldown.COOLDOWN_MS / 2L;
        assertEquals(half, AccountCooldown.remainingMs(BASE, BASE + half));
        assertEquals(1L, AccountCooldown.remainingMs(BASE, BASE + AccountCooldown.COOLDOWN_MS - 1L));
    }

    @Test
    void futureClosureIsNotReadyAndRemainingIsBoundedByTheFullPeriod() {
        assertFalse(AccountCooldown.ready(BASE + 5000L, BASE));
        assertEquals(AccountCooldown.COOLDOWN_MS, AccountCooldown.remainingMs(BASE + 5000L, BASE));
    }

    @Test
    void formatCountdownRendersHoursMinutesSeconds() {
        assertEquals("00:00:00", AccountCooldown.formatCountdown(0L));
        assertEquals("00:00:01", AccountCooldown.formatCountdown(1000L));
        assertEquals("00:01:01", AccountCooldown.formatCountdown(61_000L));
        assertEquals("01:01:01", AccountCooldown.formatCountdown(3_661_000L));
    }

    @Test
    void formatCountdownAllowsHoursAboveTwentyFour() {
        assertEquals("24:00:00", AccountCooldown.formatCountdown(AccountCooldown.COOLDOWN_MS));
        assertEquals("25:00:00", AccountCooldown.formatCountdown(25L * 3_600_000L));
        assertEquals("100:00:00", AccountCooldown.formatCountdown(100L * 3_600_000L));
    }

    @Test
    void formatCountdownTreatsNegativeAsZero() {
        assertEquals("00:00:00", AccountCooldown.formatCountdown(-5000L));
    }

    @Test
    void formatCountdownTruncatesTheSubSecondRemainder() {
        assertEquals("00:00:00", AccountCooldown.formatCountdown(999L));
        assertEquals("00:00:01", AccountCooldown.formatCountdown(1999L));
    }

    @Test
    void formatCountdownOfTheRemainingFullPeriodIsTwentyFourHours() {
        assertEquals("24:00:00", AccountCooldown.formatCountdown(AccountCooldown.remainingMs(BASE, BASE)));
    }

    @Test
    void readyAndRemainingAgreeAtEveryQuarterBoundary() {
        long step = AccountCooldown.COOLDOWN_MS / 4L;
        for (long delta = 0L; delta <= AccountCooldown.COOLDOWN_MS; delta += step) {
            long left = AccountCooldown.remainingMs(BASE, BASE + delta);
            boolean r = AccountCooldown.ready(BASE, BASE + delta);
            if (left == 0L) {
                assertTrue(r, "zero remaining must mean ready");
            } else {
                assertFalse(r, "positive remaining must mean not ready");
            }
        }
    }
}
