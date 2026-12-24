
package com.freemaf.agent;



import com.freemaf.agent.cdp.CdpBootstrap;

import com.freemaf.agent.cdp.CdpQwen;

import org.junit.jupiter.api.Test;

import org.mockito.InOrder;

import org.mockito.Mockito;



import java.lang.reflect.Method;



import static org.mockito.Mockito.inOrder;

import static org.mockito.Mockito.times;



/**

 * Pure-unit tests for AutomationLoop CDP tab-lifecycle enforcement (S4 MASTER_PLAN)

 * and Step 2.1.6 performSessionMigration retry (AUD-53).

 * Uses Mockito.mock without MockitoExtension — mockito-junit-jupiter is not a

 * project dependency.

 */

class AutomationLoopTabLifecycleTest {



    private static AutomationLoop newLoop(AutomationLoop.Deps deps) {

        return newLoopWithStatus(deps);

    }



    private static AutomationLoop newLoopWithStatus(AutomationLoop.Deps deps) {

        return new AutomationLoop(deps);

    }



    @Test

    void switchToExecutorClosesReviewerInCdpMode() throws Exception {

        CdpBootstrap bootstrap = Mockito.mock(CdpBootstrap.class);

        Config config = Mockito.mock(Config.class);

        PromptQueue promptQueue = Mockito.mock(PromptQueue.class);

        AutomationLoop loop = newLoop(new AutomationLoop.Deps(Mockito.mock(ChatConsole.class), Mockito.mock(ConsolePanel.class), Mockito.mock(StatusMarker.class), promptQueue, Mockito.mock(QwenSession.class), Mockito.mock(PowerShellExecutor.class), config, bootstrap));



        Method m = AutomationLoop.class.getDeclaredMethod("switchToExecutor");

        m.setAccessible(true);

        m.invoke(loop);



        InOrder inOrder = inOrder(bootstrap);

        inOrder.verify(bootstrap).closeReviewer();

        inOrder.verify(bootstrap).activateExecutor();

    }



    @Test

    void openReviewerClosesPreviousInCdpMode() throws Exception {

        CdpBootstrap bootstrap = Mockito.mock(CdpBootstrap.class);

        Config config = Mockito.mock(Config.class);

        PromptQueue promptQueue = Mockito.mock(PromptQueue.class);

        AutomationLoop loop = newLoop(new AutomationLoop.Deps(Mockito.mock(ChatConsole.class), Mockito.mock(ConsolePanel.class), Mockito.mock(StatusMarker.class), promptQueue, Mockito.mock(QwenSession.class), Mockito.mock(PowerShellExecutor.class), config, bootstrap));



        Method m = AutomationLoop.class.getDeclaredMethod("openReviewerWindow", String.class);

        m.setAccessible(true);

        m.invoke(loop, "JUDGE");



        InOrder inOrder = inOrder(bootstrap);

        inOrder.verify(bootstrap).closeReviewer();

        inOrder.verify(bootstrap).openReviewer();

        inOrder.verify(bootstrap).activateReviewer();

    }



    @Test
    void performSessionMigrationRotatesAndRelaunchesInCdpMode() throws Exception {
        CdpBootstrap bootstrap = Mockito.mock(CdpBootstrap.class);
        Config config = Mockito.mock(Config.class);
        PromptQueue promptQueue = Mockito.mock(PromptQueue.class);
        QwenProfilePool.QwenAccount target = new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0, 0L);
        Mockito.when(bootstrap.nextExecutorAccount()).thenReturn(target);
        Mockito.when(bootstrap.rotateExecutorToNextAccount()).thenReturn(true);
        AutomationLoop loop = newLoop(new AutomationLoop.Deps(Mockito.mock(ChatConsole.class), Mockito.mock(ConsolePanel.class), Mockito.mock(StatusMarker.class), promptQueue, Mockito.mock(QwenSession.class), Mockito.mock(PowerShellExecutor.class), config, bootstrap));
        loop.performSessionMigration(null);
        InOrder inOrder = inOrder(bootstrap);
        inOrder.verify(bootstrap).closeReviewer();
        inOrder.verify(bootstrap).nextExecutorAccount();
        inOrder.verify(bootstrap).rotateExecutorToNextAccount();
        inOrder.verify(bootstrap).relaunchExecutorOnCurrentProfile();
        inOrder.verify(bootstrap).ensureExecutorTabFresh();
        inOrder.verify(bootstrap).activateExecutor();
        Mockito.verify(bootstrap, Mockito.never()).resetAccountQuota(Mockito.anyString());
    }



    // ----- Step 2.1.6 retry coverage (AUD-53) -----



    @Test
    void performSessionMigrationRetriesOnFailure() throws Exception {
        CdpBootstrap bootstrap = Mockito.mock(CdpBootstrap.class);
        Config config = Mockito.mock(Config.class);
        PromptQueue promptQueue = Mockito.mock(PromptQueue.class);
        StatusMarker statusMarker = Mockito.mock(StatusMarker.class);
        QwenProfilePool.QwenAccount target = new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0, 0L);
        Mockito.when(bootstrap.nextExecutorAccount()).thenReturn(target);
        Mockito.when(bootstrap.rotateExecutorToNextAccount()).thenReturn(true);
        Mockito.doThrow(new java.io.IOException("first fails")).doNothing()
                .when(bootstrap).relaunchExecutorOnCurrentProfile();
        AutomationLoop loop = newLoopWithStatus(new AutomationLoop.Deps(Mockito.mock(ChatConsole.class), Mockito.mock(ConsolePanel.class), statusMarker, promptQueue, Mockito.mock(QwenSession.class), Mockito.mock(PowerShellExecutor.class), config, bootstrap));
        long t0 = System.currentTimeMillis();
        loop.performSessionMigration(null);
        long elapsed = System.currentTimeMillis() - t0;
        Mockito.verify(bootstrap, times(1)).closeReviewer();
        Mockito.verify(bootstrap, times(1)).rotateExecutorToNextAccount();
        Mockito.verify(bootstrap, times(2)).relaunchExecutorOnCurrentProfile();
        Mockito.verify(bootstrap, times(1)).ensureExecutorTabFresh();
        Mockito.verify(bootstrap, times(1)).activateExecutor();
        Mockito.verify(bootstrap, Mockito.atLeastOnce()).isExecutorTabOpen();
        Mockito.verify(statusMarker, Mockito.never()).setState(StatusMarker.State.PAUSED);
        assert elapsed < 5000L : "bounded state poll must replace the fixed backoff, observed " + elapsed;
    }



    @Test
    void performSessionMigrationPausesAfterExhaustion() throws Exception {
        CdpBootstrap bootstrap = Mockito.mock(CdpBootstrap.class);
        Config config = Mockito.mock(Config.class);
        PromptQueue promptQueue = Mockito.mock(PromptQueue.class);
        StatusMarker statusMarker = Mockito.mock(StatusMarker.class);
        QwenProfilePool.QwenAccount target = new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0, 0L);
        Mockito.when(bootstrap.nextExecutorAccount()).thenReturn(target);
        Mockito.when(bootstrap.rotateExecutorToNextAccount()).thenReturn(true);
        Mockito.doThrow(new java.io.IOException("always fails"))
                .when(bootstrap).relaunchExecutorOnCurrentProfile();
        AutomationLoop loop = newLoopWithStatus(new AutomationLoop.Deps(Mockito.mock(ChatConsole.class), Mockito.mock(ConsolePanel.class), statusMarker, promptQueue, Mockito.mock(QwenSession.class), Mockito.mock(PowerShellExecutor.class), config, bootstrap));
        long t0 = System.currentTimeMillis();
        loop.performSessionMigration(null);
        long elapsed = System.currentTimeMillis() - t0;
        Mockito.verify(bootstrap, times(1)).closeReviewer();
        Mockito.verify(bootstrap, times(3)).relaunchExecutorOnCurrentProfile();
        Mockito.verify(bootstrap, Mockito.never()).ensureExecutorTabFresh();
        Mockito.verify(bootstrap, Mockito.never()).activateExecutor();
        Mockito.verify(statusMarker, times(1)).setState(StatusMarker.State.PAUSED);
        assert elapsed < 10000L : "bounded state polls must replace the fixed backoffs, observed " + elapsed;
    }

}

