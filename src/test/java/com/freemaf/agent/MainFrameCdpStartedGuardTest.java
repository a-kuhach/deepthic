
package com.freemaf.agent;



import com.freemaf.agent.cdp.CdpBootstrap;

import org.junit.jupiter.api.Test;

import org.mockito.Mockito;



import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;



/**

 * Step 2.1.9 (N-38, N-44): narrow guard-helper test.

 * Note: helper's `b != null` is redundant (isRunning short-circuits on session != null);

 * duplication is harmless for testability and kept as documented in PLAN.

 */

class MainFrameCdpStartedGuardTest {



    @Test

    void evaluateCdpStartedGuardForTestReturnsFalseWhenNotRunning() {

        CdpBootstrap mockB = Mockito.mock(CdpBootstrap.class);

        Mockito.when(mockB.isRunning()).thenReturn(false);

        assertFalse(MainFrame.evaluateCdpStartedGuardForTest(mockB));

    }



    @Test

    void evaluateCdpStartedGuardForTestReturnsTrueWhenRunning() {

        CdpBootstrap mockB = Mockito.mock(CdpBootstrap.class);

        Mockito.when(mockB.isRunning()).thenReturn(true);

        assertTrue(MainFrame.evaluateCdpStartedGuardForTest(mockB));

    }



    @Test

    void evaluateCdpStartedGuardForTestNullIsFalse() {

        assertFalse(MainFrame.evaluateCdpStartedGuardForTest(null));

    }

    @Test
    void playDispatchPendingStartWins() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(true, true, true, true, true);
        assertEquals(MainFrame.PlayRoute.PENDING_START, MainFrame.evaluatePlayDispatch(s));
    }

    @Test
    void playDispatchTerminalRecoveryWins() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(false, true, true, true, true);
        assertEquals(MainFrame.PlayRoute.TERMINAL_RECOVERY, MainFrame.evaluatePlayDispatch(s));
    }

    @Test
    void playDispatchCooldownAddAccount() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(false, false, true, true, true);
        assertEquals(MainFrame.PlayRoute.COOLDOWN_ADD_ACCOUNT, MainFrame.evaluatePlayDispatch(s));
    }

    @Test
    void playDispatchResume() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(false, false, false, true, true);
        assertEquals(MainFrame.PlayRoute.RESUME, MainFrame.evaluatePlayDispatch(s));
    }

    @Test
    void playDispatchStop() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(false, false, false, false, true);
        assertEquals(MainFrame.PlayRoute.STOP, MainFrame.evaluatePlayDispatch(s));
    }

    @Test
    void playDispatchStart() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(false, false, false, false, false);
        assertEquals(MainFrame.PlayRoute.START, MainFrame.evaluatePlayDispatch(s));
    }

    @Test
    void playDispatchTerminalRecoveryTakesPriorityOverCooldown() {
        MainFrame.PlayDispatchState s = new MainFrame.PlayDispatchState(false, true, true, false, false);
        assertEquals(MainFrame.PlayRoute.TERMINAL_RECOVERY, MainFrame.evaluatePlayDispatch(s));
    }
}

