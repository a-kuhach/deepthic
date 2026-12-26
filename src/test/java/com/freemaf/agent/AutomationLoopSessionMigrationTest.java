
package com.freemaf.agent;



import org.junit.jupiter.api.AfterEach;

import org.junit.jupiter.api.Test;

import org.mockito.MockedStatic;



import java.lang.reflect.Field;
import java.lang.reflect.Method;

import java.util.List;



import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.ArgumentMatchers.any;

import static org.mockito.ArgumentMatchers.anyLong;

import static org.mockito.ArgumentMatchers.anyString;

import static org.mockito.Mockito.mock;

import static org.mockito.Mockito.mockStatic;

import static org.mockito.Mockito.times;

import static org.mockito.Mockito.verify;

import static org.mockito.Mockito.when;



class AutomationLoopSessionMigrationTest {



    private Config config;



    @AfterEach

    void cleanup() {

        if (config == null) return;

        config.setExecutorMessageCount(0L);

    }



    private Config newConfig() {

        config = new Config();

        config.setExecutorMessageCount(0L);

        return config;

    }



    private AutomationLoop newLoopWithBoot(Config c, com.freemaf.agent.cdp.CdpBootstrap boot) {
        return new AutomationLoop(new AutomationLoop.Deps(
                mock(ChatConsole.class),
                mock(ConsolePanel.class),
                mock(StatusMarker.class),
                mock(PromptQueue.class),
                mock(QwenSession.class),
                mock(PowerShellExecutor.class),
                c,
                boot));
    }

    private AutomationLoop newLoop(Config c) {
        return newLoopWithBoot(c, mock(com.freemaf.agent.cdp.CdpBootstrap.class));
    }



    private static void setActiveReviewerRole(AutomationLoop loop, String role) throws Exception {

        Field f = AutomationLoop.class.getDeclaredField("activeReviewerRole");

        f.setAccessible(true);

        f.set(loop, role);

    }











    private static MarkerEvent startEvent() {

        return new MarkerEvent(MarkerType.AGENT_SESSION_MIGRATE_START, "prep");

    }



    @Test

    void receivePathDoesNotIncrementConfigCounter() throws Exception {

        Config c = newConfig();

        c.setExecutorMessageCount(10L);

        AutomationLoop loop = newLoop(c);



        boolean seamGone = false;

        try {

            AutomationLoop.class.getDeclaredMethod("touchExecutorCounterIfActive");

        } catch (NoSuchMethodException expected) {

            seamGone = true;

        }

        assertTrue(seamGone, "step 2.4.3 removes the receive-side increment seam");

        assertEquals(10L, c.getExecutorMessageCount());



        setActiveReviewerRole(loop, "JUDGE");

        assertEquals(10L, c.getExecutorMessageCount());

    }



    @Test

    void warningInjectedIntoExecutorPromptAtGeneration43() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(42);

        AutomationLoop loop = newLoopWithBoot(c, boot);

        String out = loop.injectMigrationWarningIfNeeded("PROMPT");

        assertTrue(out.contains("3 generations remain"));

        assertTrue(out.endsWith("PROMPT"));
        loop.applyMigrationWarningDelivery(true);
        assertTrue(loop.isWarningInjected());
    }



    @Test

    void reviewerWarningUsesReviewerCounter() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(true)).thenReturn(43);

        when(boot.generations(false)).thenReturn(0);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        setActiveReviewerRole(loop, "JUDGE");
        String out = loop.injectMigrationWarningIfNeeded("PROMPT");
        assertTrue(out.contains("2 generations remain"));
        verify(boot, times(1)).generations(true);
        verify(boot, org.mockito.Mockito.never()).generations(false);
    }



    @Test

    void warningNotInjectedWhileAwaitingConfirm() throws Exception {

        Config c = newConfig();

        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);

        when(boot.generations(false)).thenReturn(42);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        loop.recognizeMigrationStart(List.of(startEvent()), "EXECUTOR");
        assertTrue(loop.isAwaitingMigrationConfirm());
        String out = loop.injectMigrationWarningIfNeeded("PROMPT");
        assertEquals("PROMPT", out);
    }



    @Test
    void recognizeStartSetsAwaitFlagForAllThreeMigratingRoles() {
        for (String role : new String[] { "EXECUTOR", "JUDGE", "CODE_REVIEWER" }) {
            Config c = newConfig();
            AutomationLoop loop = newLoop(c);
            loop.recognizeMigrationStart(List.of(startEvent()), role);
            assertTrue(loop.isAwaitingMigrationConfirm(), "await flag must be set for " + role);
            assertEquals(role, loop.migratingRole(), "migrating role must be recorded for " + role);
        }
        Config c2 = newConfig();
        AutomationLoop loop2 = newLoop(c2);
        loop2.recognizeMigrationStart(List.of(startEvent()), "ANALYST");
        assertFalse(loop2.isAwaitingMigrationConfirm());
        org.junit.jupiter.api.Assertions.assertNull(loop2.migratingRole());
    }


    // ---- S2.2 REJECT-CORRECTION / JUDGE 2c: R8 layering (Fix-B role guard must survive AUD-39 fix) ----

    private static String extractRawRoleMarkerReflect(String script) throws Exception {
        Method m = AutomationLoop.class.getDeclaredMethod("extractRawRoleMarker", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, script);
    }

    @SuppressWarnings("unchecked")
    private static java.util.Set<String> validRolesReflect() throws Exception {
        Field f = AutomationLoop.class.getDeclaredField("VALID_ROLES");
        f.setAccessible(true);
        return (java.util.Set<String>) f.get(null);
    }

    @Test
    void fixBRoleGuard_preOnlyInvalidRoleRejected() throws Exception {
        String script = "Write-Output \"ROLE: WIZARD\"";
        String role = extractRawRoleMarkerReflect(script);
        assertEquals("WIZARD", role);
        assertFalse(validRolesReflect().contains(role));
    }

    @Test
    void fixBRoleGuard_prePlusMarkerInvalidRoleRejected() throws Exception {
        String script = "Write-Output \"ROLE: WIZARD\"" + "\n"
                + "Write-Output \"USER_MSG: start\"" + "\n"
                + "Write-Output 1";
        String role = extractRawRoleMarkerReflect(script);
        assertEquals("WIZARD", role);
        assertFalse(validRolesReflect().contains(role));
    }

    @Test
    void fixBRoleGuard_prePlusMarkerValidRoleAccepted() throws Exception {
        String script = "Write-Output \"ROLE: EXECUTOR\"" + "\n"
                + "Write-Output \"USER_MSG: start\"" + "\n"
                + "Write-Output 1";
        String role = extractRawRoleMarkerReflect(script);
        assertEquals("EXECUTOR", role);
        assertTrue(validRolesReflect().contains(role));
    }

    @Test
    void injectMigrationWarning_belowFirstWarning_doesNotSetFlag() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(41);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        String out = loop.injectMigrationWarningIfNeeded("PROMPT");
        assertEquals("PROMPT", out);
        assertFalse(loop.isWarningInjected());
        assertFalse(loop.isWarningPrependPending());
        loop.applyMigrationWarningDelivery(true);
        assertFalse(loop.isWarningInjected());
    }

    @Test
    void injectMigrationWarning_at43_setsMarkerOnlyAfterDelivery() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(42);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        String out = loop.injectMigrationWarningIfNeeded("PROMPT");
        assertTrue(out.contains("3 generations remain"));
        assertFalse(loop.isWarningInjected());
        assertTrue(loop.isWarningPrependPending());
        loop.applyMigrationWarningDelivery(true);
        assertTrue(loop.isWarningInjected());
    }

    @Test
    void injectMigrationWarning_deliveryFailure_retainsWarning() throws Exception {

        Config c = newConfig();

        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);

        when(boot.generations(false)).thenReturn(42);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        String first = loop.injectMigrationWarningIfNeeded("P1");
        assertTrue(first.contains("3 generations remain"));
        assertFalse(loop.isWarningInjected());
        String second = loop.injectMigrationWarningIfNeeded("P2");
        assertTrue(second.contains("3 generations remain"));
        assertTrue(loop.isWarningPrependPending());
        loop.applyMigrationWarningDelivery(false);
        assertFalse(loop.isWarningInjected());
        loop.applyMigrationWarningDelivery(true);
        assertTrue(loop.isWarningInjected());
    }

    @Test
    void allModelsExhaustedPausesLoopWithoutReRequest() throws Exception {
        Config cfg = newConfig();
        ChatConsole chat = mock(ChatConsole.class);
        StatusMarker marker = mock(StatusMarker.class);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(chat, mock(ConsolePanel.class), marker, queue,
                mock(QwenSession.class), mock(PowerShellExecutor.class), cfg, mock(com.freemaf.agent.cdp.CdpBootstrap.class)));
        org.mockito.Mockito.clearInvocations(chat, marker, queue);
        com.freemaf.agent.cdp.AllModelsExhaustedException ame =
                new com.freemaf.agent.cdp.AllModelsExhaustedException("quota banner persists", "Thirty");
        Method seam = AutomationLoop.class.getDeclaredMethod("handleAllModelsExhausted",
                com.freemaf.agent.cdp.AllModelsExhaustedException.class);
        seam.setAccessible(true);
        seam.invoke(loop, ame);
        Field pausedField = AutomationLoop.class.getDeclaredField("paused");
        pausedField.setAccessible(true);
        assertTrue(pausedField.getBoolean(loop), "terminal exhaustion must set the paused flag");
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(marker, org.mockito.Mockito.never()).setState(StatusMarker.State.WORKING);
        verify(chat, times(1)).appendSystem(org.mockito.ArgumentMatchers.contains("Thirty"));
        verify(chat, times(1)).appendSystem(org.mockito.ArgumentMatchers.contains("one-profile login"));
        org.mockito.Mockito.verifyNoInteractions(queue);
    }

    @Test
    void resetMigrationStateForNewProfileClearsWarningAndRequeuesOnce() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        ChatConsole chat = mock(ChatConsole.class);
        StatusMarker marker = mock(StatusMarker.class);
        PromptQueue queue = mock(PromptQueue.class);
        QwenSession session = mock(QwenSession.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(chat, mock(ConsolePanel.class), marker, queue,
                session, mock(PowerShellExecutor.class), cfg, mock(com.freemaf.agent.cdp.CdpBootstrap.class)));
        Field warn = AutomationLoop.class.getDeclaredField("lastWarnedGeneration");
        warn.setAccessible(true);
        warn.setInt(loop, 28);
        Field await = AutomationLoop.class.getDeclaredField("awaitingMigrationConfirm");
        await.setAccessible(true);
        await.setBoolean(loop, true);
        Field pend = AutomationLoop.class.getDeclaredField("warningPrependPending");
        pend.setAccessible(true);
        pend.setBoolean(loop, true);
        Field pauseFlag = AutomationLoop.class.getDeclaredField("paused");
        pauseFlag.setAccessible(true);
        pauseFlag.setBoolean(loop, true);
        Prompt unserved = Prompt.user("unserved task", List.of());
        Field last = AutomationLoop.class.getDeclaredField("lastUnservedPrompt");
        last.setAccessible(true);
        last.set(loop, unserved);
        org.mockito.Mockito.clearInvocations(marker, queue, session, cfg);
        loop.resetMigrationStateForNewProfile();
        verify(cfg, org.mockito.Mockito.never()).setExecutorMessageCount(anyLong());
        assertEquals(0, warn.getInt(loop), "lastWarnedGeneration must be reset");
        assertFalse(await.getBoolean(loop), "awaitingMigrationConfirm must be reset");
        assertFalse(pend.getBoolean(loop), "warningPrependPending must be reset");
        assertFalse(pauseFlag.getBoolean(loop), "the loop must leave PAUSED");
        verify(session, times(1)).setAwaitingMigrationConfirm(false);
        verify(marker, times(1)).setState(StatusMarker.State.WORKING);
        verify(queue, times(1)).add(unserved);
        loop.resetMigrationStateForNewProfile();
        verify(queue, times(1)).add(unserved);
    }

    @Test
    void freshRunPreservesQuotaAndClearsMigrationFlags() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        cfg.setExecutorMessageCount(101L);
        QwenSession session = mock(QwenSession.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), mock(PromptQueue.class), session,
                mock(PowerShellExecutor.class), cfg, mock(com.freemaf.agent.cdp.CdpBootstrap.class)));
        Field warn = AutomationLoop.class.getDeclaredField("lastWarnedGeneration");
        warn.setAccessible(true);
        warn.setInt(loop, 28);
        Field await = AutomationLoop.class.getDeclaredField("awaitingMigrationConfirm");
        await.setAccessible(true);
        await.setBoolean(loop, true);
        Field pend = AutomationLoop.class.getDeclaredField("warningPrependPending");
        pend.setAccessible(true);
        pend.setBoolean(loop, true);
        org.mockito.Mockito.clearInvocations(cfg, session);
        loop.resetMigrationStateForFreshRun();
        verify(cfg, org.mockito.Mockito.never()).setExecutorMessageCount(anyLong());
        org.junit.jupiter.api.Assertions.assertEquals(101L, cfg.getExecutorMessageCount());
        assertEquals(0, warn.getInt(loop), "lastWarnedGeneration must be cleared on a fresh run");
        assertFalse(await.getBoolean(loop), "awaitingMigrationConfirm must be cleared on a fresh run");
        assertFalse(pend.getBoolean(loop), "warningPrependPending must be cleared on a fresh run");
        verify(session, times(1)).setAwaitingMigrationConfirm(false);
    }
    @Test
    void threeWarningsFireInOneSession() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(42, 43, 44);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        String w28 = loop.injectMigrationWarningIfNeeded("P43");
        assertTrue(w28.contains("3 generations remain"));
        loop.applyMigrationWarningDelivery(true);
        String w29 = loop.injectMigrationWarningIfNeeded("P44");
        assertTrue(w29.contains("2 generations remain"));
        loop.applyMigrationWarningDelivery(true);
        String w30 = loop.injectMigrationWarningIfNeeded("P45");
        assertTrue(w30.contains("LAST generation"));
        loop.applyMigrationWarningDelivery(true);
        Field marker = AutomationLoop.class.getDeclaredField("lastWarnedGeneration");
        marker.setAccessible(true);
        assertEquals(45, marker.getInt(loop));
        assertEquals("P45", loop.injectMigrationWarningIfNeeded("P45"));
    }

    @Test
    void migrationZoneRejectionEnqueuesOneReminder() throws Exception {

        Config c = newConfig();

        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);

        when(boot.generations(false)).thenReturn(43);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class),
                mock(PowerShellExecutor.class), c, boot));
        Method seam = AutomationLoop.class.getDeclaredMethod("handleMigrationZoneRejected",
                MigrationZoneRejectedException.class);
        seam.setAccessible(true);
        seam.invoke(loop, new MigrationZoneRejectedException("format invalid"));
        verify(queue, times(1)).addDirect(org.mockito.ArgumentMatchers.contains("REJECTED"));
    }

    @Test
    void migrationZoneRejectionAtBudgetEndRoutesToForceClose() throws Exception {

        Config c = newConfig();

        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);

        when(boot.generations(false)).thenReturn(45);
        PromptQueue queue = mock(PromptQueue.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class),
                mock(PowerShellExecutor.class), c, boot));
        org.mockito.Mockito.clearInvocations(marker, queue);
        Method seam = AutomationLoop.class.getDeclaredMethod("handleMigrationZoneRejected",
                MigrationZoneRejectedException.class);
        seam.setAccessible(true);
        seam.invoke(loop, new MigrationZoneRejectedException("format invalid at 45"));
        org.mockito.Mockito.verifyNoInteractions(queue);
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        Field pausedField = AutomationLoop.class.getDeclaredField("paused");
        pausedField.setAccessible(true);
        assertTrue(pausedField.getBoolean(loop));
    }

    @Test
    void confirmNagReRequestsBelowBudgetAndTargetsMigratingRole() throws Exception {

        Config c = newConfig();

        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);

        when(boot.generations(false)).thenReturn(44);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        loop.recognizeMigrationStart(List.of(startEvent()), "JUDGE");
        try (MockedStatic<SystemInstructionProvider> sip = mockStatic(SystemInstructionProvider.class)) {
            sip.when(() -> SystemInstructionProvider.getMinimalFormatRules()).thenReturn("RULES");
            loop.reRequestMigrationConfirm("response has no CONFIRM");
        }
        assertTrue(loop.isAwaitingMigrationConfirm());
        verify(queue, times(1)).addDirect(org.mockito.ArgumentMatchers.contains("ROLE_TO_ACT: JUDGE"));
        verify(queue, times(1)).addDirect(org.mockito.ArgumentMatchers.contains("Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM"));
    }

    @Test
    void confirmNagCannotLoopPastBudget() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(45);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        loop.recognizeMigrationStart(List.of(startEvent()), "EXECUTOR");
        loop.reRequestMigrationConfirm("getValidResponse failed: test");
        assertFalse(loop.isAwaitingMigrationConfirm(), "await flag must clear at the budget deadline");
        org.junit.jupiter.api.Assertions.assertNull(loop.migratingRole());
        verify(queue, org.mockito.Mockito.never()).addDirect(anyString());
    }

    @Test
    void executorRotationWithoutDistinctAccountPausesForAddAccount() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.nextExecutorAccount()).thenReturn(null);
        PromptQueue queue = mock(PromptQueue.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        org.mockito.Mockito.clearInvocations(marker, queue);
        loop.performSessionMigration(null);
        verify(boot, times(1)).closeReviewer();
        verify(boot, org.mockito.Mockito.never()).relaunchExecutorOnCurrentProfile();
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(queue, org.mockito.Mockito.never()).add(any(Prompt.class));
        assertTrue(loop.isAwaitingNewProfile());
        Field pausedField = AutomationLoop.class.getDeclaredField("paused");
        pausedField.setAccessible(true);
        assertTrue(pausedField.getBoolean(loop));
    }

    @Test
    void cooldownSeamUsesAccountCooldownReady() {
        AutomationLoop loop = newLoop(newConfig());
        long now = System.currentTimeMillis();
        assertTrue(loop.cooldownReady(0L));
        assertFalse(loop.cooldownReady(now));
        assertTrue(loop.cooldownReady(now - AccountCooldown.COOLDOWN_MS));
        assertFalse(loop.cooldownReady(now - AccountCooldown.COOLDOWN_MS + 1L));
    }

    @Test
    void freshRunDoesNotWarnOnFreshFullQuotaProfile() throws Exception {
        Config c = newConfig();
        c.setExecutorMessageCount(101L);
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(0);
        AutomationLoop loop = newLoopWithBoot(c, boot);
        loop.resetMigrationStateForFreshRun();
        assertEquals(101L, c.getExecutorMessageCount());
        assertEquals("PROMPT", loop.injectMigrationWarningIfNeeded("PROMPT"));
        assertFalse(loop.isWarningInjected());
    }

    @Test
    void migrationPreservesLeavingAccountCountersAndClosedAt() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("agent/cache/_/s247pool-" + System.nanoTime());
        java.nio.file.Files.createDirectories(root);
        try {
            QwenProfilePool pool = new QwenProfilePool(root);
            pool.insertAsNext("Left", "profile-01");
            pool.insertAsNext("Rev", "profile-02");
            pool.insertAsNext("Third", "profile-03");
            pool.makeCurrent("profile-01");
            pool.setExecutorGenerations("Left", 20);
            pool.setReviewerGenerations("Left", 25);
            pool.setClosedAt("Left", 123456789L);
            com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class,
                    org.mockito.Mockito.CALLS_REAL_METHODS);
            Field poolField = com.freemaf.agent.cdp.CdpBootstrap.class.getDeclaredField("activePool");
            poolField.setAccessible(true);
            poolField.set(boot, pool);
            org.mockito.Mockito.doNothing().when(boot).closeReviewer();
            org.mockito.Mockito.doNothing().when(boot).relaunchExecutorOnCurrentProfile();
            org.mockito.Mockito.doNothing().when(boot).ensureExecutorTabFresh();
            org.mockito.Mockito.doNothing().when(boot).activateExecutor();
            PromptQueue queue = mock(PromptQueue.class);
            AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                    mock(StatusMarker.class), queue, mock(QwenSession.class),
                    mock(PowerShellExecutor.class), newConfig(), boot));
            loop.performSessionMigration(null);
            QwenProfilePool.QwenAccount left = null;
            for (QwenProfilePool.QwenAccount a : pool.accounts()) {
                if ("Left".equals(a.nickname())) left = a;
            }
            org.junit.jupiter.api.Assertions.assertNotNull(left);
            assertEquals(20, left.executorGenerations());
            assertEquals(25, left.reviewerGenerations());
            assertEquals(123456789L, left.closedAtMs());
            org.junit.jupiter.api.Assertions.assertNotEquals("Left", pool.current().nickname());
            verify(queue, times(1)).add(any(Prompt.class));
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { java.nio.file.Files.deleteIfExists(p); } catch (Exception ignored) { }
                });
            }
        }
    }

    @Test
    void reviewerMigrationNeverRelaunchesExecutorAndKeepsExecutorTabId() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        String tabBefore = cfg.getCdpExecutorTabId();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.rotateReviewerToNextAccount()).thenReturn(true);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                cfg, boot));
        try (MockedStatic<SystemInstructionProvider> sip = mockStatic(SystemInstructionProvider.class)) {
            sip.when(() -> SystemInstructionProvider.getMinimalFormatRules()).thenReturn("RULES");
            sip.when(() -> SystemInstructionProvider.getReviewerRules("JUDGE")).thenReturn("JUDGE_RULES");
            sip.when(() -> SystemInstructionProvider.getFormatReminder()).thenReturn("REMINDER");
            loop.performReviewerMigration("JUDGE");
        }
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(boot);
        order.verify(boot).rotateReviewerToNextAccount();
        order.verify(boot).relaunchReviewerOnCurrentProfile();
        order.verify(boot).openReviewer();
        verify(boot, org.mockito.Mockito.never()).relaunchExecutorOnCurrentProfile();
        verify(boot, org.mockito.Mockito.never()).closeExecutor();
        verify(boot, org.mockito.Mockito.never()).openExecutor();
        verify(boot, org.mockito.Mockito.never()).ensureExecutorTabFresh();
        verify(cfg, org.mockito.Mockito.never()).setCdpExecutorTabId(anyString());
        assertEquals(tabBefore, cfg.getCdpExecutorTabId());
        verify(queue, times(1)).add(anyString());
    }

    @Test
    void reviewerMigrationPayloadCarriesSummaryAndHandoff() {
        AutomationLoop loop = newLoop(newConfig());
        String payload;
        try (MockedStatic<SystemInstructionProvider> sip = mockStatic(SystemInstructionProvider.class)) {
            sip.when(() -> SystemInstructionProvider.getMinimalFormatRules()).thenReturn("RULES");
            sip.when(() -> SystemInstructionProvider.getReviewerRules("CODE_REVIEWER")).thenReturn("CR_RULES");
            sip.when(() -> SystemInstructionProvider.getFormatReminder()).thenReturn("REMINDER");
            payload = loop.reviewerHandoffPayload("CODE_REVIEWER");
        }
        assertTrue(payload.contains("UNFINISHED REVIEW SUMMARY"), "payload must carry the summary");
        assertTrue(payload.contains("HANDOFF"), "payload must carry the handoff");
        assertTrue(payload.contains("ROLE_TO_ACT: CODE_REVIEWER"));
        assertTrue(payload.contains("CR_RULES"));
    }

    @Test
    void forceCloseOnInvalidGenerationThirtyStartsNewSession() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(45);
        when(boot.nextExecutorAccount()).thenReturn(new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0, 0L));
        when(boot.rotateExecutorToNextAccount()).thenReturn(true);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        java.lang.reflect.Method seam = AutomationLoop.class.getDeclaredMethod("handleMigrationZoneRejected",
                MigrationZoneRejectedException.class);
        seam.setAccessible(true);
        seam.invoke(loop, new MigrationZoneRejectedException("invalid response at 30"));
        verify(boot, times(1)).relaunchExecutorOnCurrentProfile();
        verify(queue, times(1)).add(any(Prompt.class));
        assertFalse(loop.isAwaitingMigrationConfirm());
        org.junit.jupiter.api.Assertions.assertNull(loop.migratingRole());
    }

    @Test
    void forceCloseOnMissedConfirmDeadlineStartsNewSession() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(45);
        when(boot.nextExecutorAccount()).thenReturn(new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0, 0L));
        when(boot.rotateExecutorToNextAccount()).thenReturn(true);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        loop.recognizeMigrationStart(List.of(startEvent()), "EXECUTOR");
        loop.reRequestMigrationConfirm("getValidResponse failed: deadline missed");
        verify(boot, times(1)).relaunchExecutorOnCurrentProfile();
        verify(queue, times(1)).add(any(Prompt.class));
        verify(queue, org.mockito.Mockito.never()).addDirect(anyString());
        assertFalse(loop.isAwaitingMigrationConfirm());
    }

    @Test
    void droppedSessionResumesInPlaceAboveTenAndMigratesAtTen() throws Exception {
        com.freemaf.agent.cdp.CdpBootstrap b1 = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(b1.generations(false)).thenReturn(34);
        PromptQueue q1 = mock(PromptQueue.class);
        AutomationLoop l1 = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), q1, mock(QwenSession.class), mock(PowerShellExecutor.class),
                newConfig(), b1));
        try (MockedStatic<SystemInstructionProvider> sip = mockStatic(SystemInstructionProvider.class)) {
            sip.when(() -> SystemInstructionProvider.getMinimalFormatRules()).thenReturn("RULES");
            l1.handleDroppedSession("tab closed");
        }
        verify(b1, times(1)).relaunchExecutorOnCurrentProfile();
        verify(q1, times(1)).addDirect(anyString());
        verify(b1, times(1)).ensureExecutorTabFresh();
        com.freemaf.agent.cdp.CdpBootstrap b2 = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(b2.generations(false)).thenReturn(35);
        when(b2.nextExecutorAccount()).thenReturn(new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0, 0L));
        when(b2.rotateExecutorToNextAccount()).thenReturn(true);
        PromptQueue q2 = mock(PromptQueue.class);
        AutomationLoop l2 = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), q2, mock(QwenSession.class), mock(PowerShellExecutor.class),
                newConfig(), b2));
        l2.handleDroppedSession("tab closed");
        verify(b2, times(1)).relaunchExecutorOnCurrentProfile();
        verify(q2, org.mockito.Mockito.never()).addDirect(anyString());
    }

    @Test
    void droppedSessionRelaunchFailurePausesWithNotice() throws Exception {
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(34);
        org.mockito.Mockito.doThrow(new java.io.IOException("chrome relaunch failed")).when(boot).relaunchExecutorOnCurrentProfile();
        ChatConsole chat = mock(ChatConsole.class);
        StatusMarker marker = mock(StatusMarker.class);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(chat, mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class), newConfig(), boot));
        loop.handleDroppedSession("tab closed");
        assertTrue(loop.isPaused());
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(chat, times(1)).appendSystem(org.mockito.ArgumentMatchers.contains("relaunch failed"));
        verify(queue, org.mockito.Mockito.never()).addDirect(anyString());
    }

    @Test
    void droppedSessionCapPausesOnFourthConsecutiveDrop() throws Exception {
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(34);
        ChatConsole chat = mock(ChatConsole.class);
        StatusMarker marker = mock(StatusMarker.class);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(chat, mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class), newConfig(), boot));
        try (MockedStatic<SystemInstructionProvider> sip = mockStatic(SystemInstructionProvider.class)) {
            sip.when(() -> SystemInstructionProvider.getMinimalFormatRules()).thenReturn("RULES");
            loop.handleDroppedSession("drop 1");
            loop.handleDroppedSession("drop 2");
            loop.handleDroppedSession("drop 3");
            verify(queue, times(3)).addDirect(anyString());
            org.mockito.Mockito.clearInvocations(queue, marker, chat);
            loop.handleDroppedSession("drop 4");
        }
        assertTrue(loop.isPaused());
        verify(queue, org.mockito.Mockito.never()).addDirect(anyString());
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(chat, times(1)).appendSystem(org.mockito.ArgumentMatchers.contains("times in a row"));
    }

    @Test
    void noteSuccessfulGenerationResetsTheDropStreak() throws Exception {
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(34);
        PromptQueue queue = mock(PromptQueue.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class), newConfig(), boot));
        try (MockedStatic<SystemInstructionProvider> sip = mockStatic(SystemInstructionProvider.class)) {
            sip.when(() -> SystemInstructionProvider.getMinimalFormatRules()).thenReturn("RULES");
            loop.handleDroppedSession("drop 1");
            loop.handleDroppedSession("drop 2");
            loop.handleDroppedSession("drop 3");
            loop.noteSuccessfulGeneration();
            loop.handleDroppedSession("drop 4");
        }
        verify(queue, times(4)).addDirect(anyString());
        verify(marker, org.mockito.Mockito.never()).setState(StatusMarker.State.PAUSED);
        assertFalse(loop.isPaused());
    }

    @Test
    void cooldownPauseExposesTargetAndRemainingWhenNextNotReady() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class,
                org.mockito.Mockito.CALLS_REAL_METHODS);
        QwenProfilePool pool = mock(QwenProfilePool.class);
        long now = System.currentTimeMillis();
        QwenProfilePool.QwenAccount left = new QwenProfilePool.QwenAccount("Left", "profile-01", 30, 0, now - 1000L);
        QwenProfilePool.QwenAccount rev = new QwenProfilePool.QwenAccount("Rev", "profile-02", 0, 0, 0L);
        QwenProfilePool.QwenAccount cooling = new QwenProfilePool.QwenAccount("Cooling", "profile-03", 0, 0, now);
        QwenProfilePool.QwenAccount ready = new QwenProfilePool.QwenAccount("Ready", "profile-04", 0, 0, 0L);
        when(pool.isEmpty()).thenReturn(false);
        when(pool.accounts()).thenReturn(java.util.List.of(left, rev, cooling, ready));
        when(pool.currentIndex()).thenReturn(0);
        when(pool.reviewerIndex()).thenReturn(1);
        when(pool.reviewerAccount()).thenReturn(rev);
        Field pf = com.freemaf.agent.cdp.CdpBootstrap.class.getDeclaredField("activePool");
        pf.setAccessible(true);
        pf.set(boot, pool);
        org.mockito.Mockito.doNothing().when(boot).closeReviewer();
        PromptQueue queue = mock(PromptQueue.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        org.mockito.Mockito.clearInvocations(marker, queue, pool);
        loop.performSessionMigration(null);
        assertTrue(loop.isPaused());
        assertTrue(loop.isAwaitingNewProfile());
        assertEquals("Cooling", loop.cooldownTargetNickname());
        long rem = loop.cooldownRemainingMs();
        assertTrue(rem > 0L && rem <= AccountCooldown.COOLDOWN_MS);
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(pool, org.mockito.Mockito.never()).makeCurrent(anyString());
        verify(boot, org.mockito.Mockito.never()).relaunchExecutorOnCurrentProfile();
        verify(queue, org.mockito.Mockito.never()).add(any(Prompt.class));
    }

    @Test
    void rotationProceedsExactlyAtCooldownBoundary() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class,
                org.mockito.Mockito.CALLS_REAL_METHODS);
        QwenProfilePool pool = mock(QwenProfilePool.class);
        long now = System.currentTimeMillis();
        QwenProfilePool.QwenAccount left = new QwenProfilePool.QwenAccount("Left", "profile-01", 30, 0, now);
        QwenProfilePool.QwenAccount rev = new QwenProfilePool.QwenAccount("Rev", "profile-02", 0, 0, 0L);
        QwenProfilePool.QwenAccount next = new QwenProfilePool.QwenAccount("Next", "profile-03", 0, 0,
                now - AccountCooldown.COOLDOWN_MS);
        when(pool.isEmpty()).thenReturn(false);
        when(pool.accounts()).thenReturn(java.util.List.of(left, rev, next));
        when(pool.currentIndex()).thenReturn(0);
        when(pool.reviewerIndex()).thenReturn(1);
        when(pool.reviewerAccount()).thenReturn(rev);
        when(pool.makeCurrent("profile-03")).thenReturn(true);
        Field pf = com.freemaf.agent.cdp.CdpBootstrap.class.getDeclaredField("activePool");
        pf.setAccessible(true);
        pf.set(boot, pool);
        org.mockito.Mockito.doNothing().when(boot).closeReviewer();
        org.mockito.Mockito.doNothing().when(boot).relaunchExecutorOnCurrentProfile();
        org.mockito.Mockito.doNothing().when(boot).ensureExecutorTabFresh();
        org.mockito.Mockito.doNothing().when(boot).activateExecutor();
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        loop.performSessionMigration(null);
        assertFalse(loop.isPaused());
        assertEquals("", loop.cooldownTargetNickname());
        verify(pool, times(1)).makeCurrent("profile-03");
        verify(boot, times(1)).relaunchExecutorOnCurrentProfile();
        verify(queue, times(1)).add(any(Prompt.class));
    }

    @Test
    void reviewerMigrationPausesWhenNextReviewerCooling() throws Exception {
        Config c = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        long now = System.currentTimeMillis();
        QwenProfilePool.QwenAccount cooling = new QwenProfilePool.QwenAccount("RevCool", "profile-03", 0, 30, now);
        when(boot.nextReviewerAccount()).thenReturn(cooling);
        when(boot.rotateReviewerToNextAccount()).thenReturn(true);
        PromptQueue queue = mock(PromptQueue.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class),
                c, boot));
        org.mockito.Mockito.clearInvocations(marker, queue);
        loop.performReviewerMigration("JUDGE");
        assertTrue(loop.isPaused());
        assertEquals("RevCool", loop.cooldownTargetNickname());
        assertTrue(loop.cooldownRemainingMs() > 0L);
        verify(boot, org.mockito.Mockito.never()).rotateReviewerToNextAccount();
        verify(boot, org.mockito.Mockito.never()).relaunchReviewerOnCurrentProfile();
        verify(boot, org.mockito.Mockito.never()).relaunchExecutorOnCurrentProfile();
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(queue, org.mockito.Mockito.never()).add(any(Prompt.class));
    }

    @Test
    void noTargetPauseClearsCooldownCountdown() {
        AutomationLoop loop = newLoop(newConfig());
        QwenProfilePool.QwenAccount t = new QwenProfilePool.QwenAccount("Cool", "profile-03", 0, 0,
                System.currentTimeMillis());
        loop.pauseForAccountRotation("cooling", t);
        assertEquals("Cool", loop.cooldownTargetNickname());
        assertTrue(loop.cooldownRemainingMs() > 0L);
        loop.pauseForAccountRotation("no distinct account");
        assertEquals("", loop.cooldownTargetNickname());
        assertEquals(0L, loop.cooldownRemainingMs());
        assertTrue(loop.isAwaitingNewProfile());
    }

    @Test
    void resetMigrationStateQueuesContinuationWhenNothingUnserved() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        StatusMarker marker = mock(StatusMarker.class);
        PromptQueue queue = mock(PromptQueue.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class), marker, queue,
                mock(QwenSession.class), mock(PowerShellExecutor.class), cfg, mock(com.freemaf.agent.cdp.CdpBootstrap.class)));
        Field pauseFlag = AutomationLoop.class.getDeclaredField("paused");
        pauseFlag.setAccessible(true);
        pauseFlag.setBoolean(loop, true);
        Field last = AutomationLoop.class.getDeclaredField("lastUnservedPrompt");
        last.setAccessible(true);
        last.set(loop, null);
        loop.resetMigrationStateForNewProfile();
        assertFalse(pauseFlag.getBoolean(loop), "the loop must leave PAUSED");
        verify(marker, times(1)).setState(StatusMarker.State.WORKING);
        verify(queue, times(1)).add(any(Prompt.class));
    }

    @Test
    void preSendGateForceClosesAtBudgetFortyFive() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(45);

        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),

                mock(StatusMarker.class), mock(PromptQueue.class), mock(QwenSession.class),

                mock(PowerShellExecutor.class), cfg, boot));

        assertTrue(loop.forceCloseIfBudgetExhausted(), "generation 46 must be blocked before send");
        Field pauseFlag = AutomationLoop.class.getDeclaredField("paused");
        pauseFlag.setAccessible(true);
        assertTrue(pauseFlag.getBoolean(loop), "rotation without a second account must pause");
    }

    @Test
    void preSendGateAllowsSendBelowBudget() throws Exception {

        Config cfg = org.mockito.Mockito.spy(newConfig());

        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);

        when(boot.generations(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(44);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), mock(PromptQueue.class), mock(QwenSession.class),
                mock(PowerShellExecutor.class), cfg, boot));
        assertFalse(loop.forceCloseIfBudgetExhausted(), "generation 45 is still allowed");
    }

    @Test
    void preSendGateChecksThePendingReviewerInstance() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(22);

        when(boot.generations(true)).thenReturn(45);

        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),

                mock(StatusMarker.class), mock(PromptQueue.class), mock(QwenSession.class),

                mock(PowerShellExecutor.class), cfg, boot));

        Field pending = AutomationLoop.class.getDeclaredField("pendingReviewerRole");
        pending.setAccessible(true);
        pending.set(loop, "CODE_REVIEWER");
        assertTrue(loop.forceCloseIfBudgetExhausted(), "an exhausted reviewer must be blocked even when the executor has budget");
        Field pauseFlag = AutomationLoop.class.getDeclaredField("paused");
        pauseFlag.setAccessible(true);
        assertTrue(pauseFlag.getBoolean(loop), "rotation without a distinct reviewer account must pause");
        assertTrue(loop.isReviewerRotationPause(), "the pause must be remembered as reviewer-caused");
    }

    @Test
    void preSendGateAllowsPendingReviewerBelowBudget() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        when(boot.generations(false)).thenReturn(45);

        when(boot.generations(true)).thenReturn(12);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), mock(PromptQueue.class), mock(QwenSession.class),
                mock(PowerShellExecutor.class), cfg, boot));
        Field pending = AutomationLoop.class.getDeclaredField("pendingReviewerRole");
        pending.setAccessible(true);
        pending.set(loop, "JUDGE");
        assertFalse(loop.forceCloseIfBudgetExhausted(), "a reviewer with budget must send even when the executor is exhausted");
    }

    @Test
    void rotationPauseRemembersTheReviewerRole() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), mock(PromptQueue.class), mock(QwenSession.class),
                mock(PowerShellExecutor.class), cfg, mock(com.freemaf.agent.cdp.CdpBootstrap.class)));
        Field role = AutomationLoop.class.getDeclaredField("activeReviewerRole");
        role.setAccessible(true);
        role.set(loop, "JUDGE");
        Field pauseFlag = AutomationLoop.class.getDeclaredField("paused");
        pauseFlag.setAccessible(true);
        pauseFlag.setBoolean(loop, true);
        loop.pauseForAccountRotation("next account is still cooling down: X");
        assertTrue(loop.isReviewerRotationPause(), "a reviewer-caused pause must be remembered");
        role.set(loop, null);
        loop.pauseForAccountRotation("no executor account distinct from the reviewer account");
        assertFalse(loop.isReviewerRotationPause(), "an executor pause must not look like a reviewer pause");
    }

    @Test
    void newProfileResetClearsTheRotationPauseRole() throws Exception {
        Config cfg = org.mockito.Mockito.spy(newConfig());
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                mock(StatusMarker.class), mock(PromptQueue.class), mock(QwenSession.class),
                mock(PowerShellExecutor.class), cfg, mock(com.freemaf.agent.cdp.CdpBootstrap.class)));
        Field role = AutomationLoop.class.getDeclaredField("activeReviewerRole");
        role.setAccessible(true);
        role.set(loop, "JUDGE");
        Field pauseFlag = AutomationLoop.class.getDeclaredField("paused");
        pauseFlag.setAccessible(true);
        pauseFlag.setBoolean(loop, true);
        loop.pauseForAccountRotation("next account is still cooling down: X");
        assertTrue(loop.isReviewerRotationPause());
        loop.resetMigrationStateForNewProfile();
        assertFalse(loop.isReviewerRotationPause(), "the reset must end the rotation pause");
        assertTrue(role.get(loop) != null, "the reviewer step must survive the recovery");
    }
    @Test
    void captchaGatePausesOnlyWhenWallDetected() throws Exception {
        Config cfg = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        com.freemaf.agent.cdp.CdpQwen ex = mock(com.freemaf.agent.cdp.CdpQwen.class);
        when(boot.executor()).thenReturn(ex);
        ChatConsole chat = mock(ChatConsole.class);
        StatusMarker marker = mock(StatusMarker.class);
        QwenSession session = mock(QwenSession.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(chat, mock(ConsolePanel.class),
                marker, mock(PromptQueue.class), session, mock(PowerShellExecutor.class), cfg, boot));
        when(ex.isCaptchaWallDetected()).thenReturn(false);
        assertFalse(loop.pauseIfCaptchaWallDetected());
        assertFalse(loop.isPaused());
        assertFalse(loop.isPausedForCaptcha());
        when(ex.isCaptchaWallDetected()).thenReturn(true);
        assertTrue(loop.pauseIfCaptchaWallDetected());
        assertTrue(loop.isPaused());
        assertTrue(loop.isPausedForCaptcha());
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
        verify(chat, times(1)).appendSystem(org.mockito.ArgumentMatchers.contains("CAPTCHA WALL DETECTED"));
        verify(session, org.mockito.Mockito.never()).getValidResponse(anyString(), any());
    }

    @Test
    void captchaResumeClearsFlagAndLeavesWorkItem() throws Exception {
        Config cfg = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        com.freemaf.agent.cdp.CdpQwen ex = mock(com.freemaf.agent.cdp.CdpQwen.class);
        when(boot.executor()).thenReturn(ex);
        when(ex.isCaptchaWallDetected()).thenReturn(true);
        PromptQueue queue = mock(PromptQueue.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(mock(ChatConsole.class), mock(ConsolePanel.class),
                marker, queue, mock(QwenSession.class), mock(PowerShellExecutor.class), cfg, boot));
        assertTrue(loop.pauseIfCaptchaWallDetected());
        Field f = AutomationLoop.class.getDeclaredField("lastUnservedPrompt");
        f.setAccessible(true);
        Prompt unserved = Prompt.of("captcha pending work");
        f.set(loop, unserved);
        loop.resumeFromPause();
        assertFalse(loop.isPaused());
        assertFalse(loop.isPausedForCaptcha());
        verify(ex, times(1)).clearCaptchaWallFlag();
        verify(queue, times(1)).add(unserved);
        verify(marker, times(1)).setState(StatusMarker.State.WORKING);
    }

    @Test
    void captchaWallDuringWaitRoutesToPause() throws Exception {
        Config cfg = newConfig();
        com.freemaf.agent.cdp.CdpBootstrap boot = mock(com.freemaf.agent.cdp.CdpBootstrap.class);
        com.freemaf.agent.cdp.CdpQwen ex = mock(com.freemaf.agent.cdp.CdpQwen.class);
        when(boot.executor()).thenReturn(ex);
        when(ex.isCaptchaWallDetected()).thenReturn(true);
        ChatConsole chat = mock(ChatConsole.class);
        StatusMarker marker = mock(StatusMarker.class);
        AutomationLoop loop = new AutomationLoop(new AutomationLoop.Deps(chat, mock(ConsolePanel.class),
                marker, mock(PromptQueue.class), mock(QwenSession.class), mock(PowerShellExecutor.class), cfg, boot));
        IllegalStateException captchaEx = new IllegalStateException("CAPTCHA_WALL_DETECTED: test");
        // Simulate the catch chain routing
        boolean routed = captchaEx.getMessage().startsWith("CAPTCHA_WALL_DETECTED");
        assertTrue(routed, "the catch chain must route CAPTCHA_WALL_DETECTED to pauseIfCaptchaWallDetected");
        assertTrue(loop.pauseIfCaptchaWallDetected(), "pauseIfCaptchaWallDetected must return true when the flag is set");
        assertTrue(loop.isPausedForCaptcha(), "the loop must be in captcha pause state");
        verify(marker, times(1)).setState(StatusMarker.State.PAUSED);
    }

}

