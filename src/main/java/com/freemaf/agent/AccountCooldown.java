package com.freemaf.agent;
import java.util.Locale;
/**
 * Pure 24 h account-cooldown arithmetic (S2 chunk 2, step 2.5.1).
 * D18 and R2-J: the cooldown is exactly 24 h measured from the stored closedAtMs of the account.
 * The site-published reset time is never an authority and is never read here.
 * Step 2.5.2 consults ONLY the next account through these statics; this class holds no state,
 * performs no I/O and has no Config, Swing or CDP dependency.
 */
// DECISION D18 + D42 [j01]: the cooldown is exactly 24 h measured from the stored closure timestamp
//   of the account; only the NEXT account is checked; the site-published reset time is never used.
//   D42 supersedes D37. The pause countdown shown in the UI is derived from this remaining time.
public final class AccountCooldown {

    public static final long COOLDOWN_MS = 86_400_000L;

    private AccountCooldown() {}

    /**
     * Milliseconds left until the account may be adopted again, clamped at zero.
     * closedAtMs at or below zero means the account was never closed. A closure timestamp in the
     * future (clock skew) is bounded by the full period instead of returning more than 24 h.
     */
    public static long remainingMs(long closedAtMs, long nowMs) {
        if (closedAtMs <= 0L) return 0L;
        long elapsed = nowMs - closedAtMs;
        if (elapsed < 0L) return COOLDOWN_MS;
        if (elapsed >= COOLDOWN_MS) return 0L;
        return COOLDOWN_MS - elapsed;
    }

    /** True when the account may be adopted: never closed, or a full 24 h has elapsed since closure. */
    public static boolean ready(long closedAtMs, long nowMs) {
        if (closedAtMs <= 0L) return true;
        return nowMs - closedAtMs >= COOLDOWN_MS;
    }

    /** HH:MM:SS with hours allowed above 24; negative input is treated as zero. Locale-fixed digits. */
    public static String formatCountdown(long ms) {
        long seconds = Math.max(0L, ms) / 1000L;
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, secs);
    }
}
