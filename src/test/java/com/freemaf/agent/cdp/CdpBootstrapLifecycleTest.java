
package com.freemaf.agent.cdp;



import com.freemaf.agent.Config;

import org.junit.jupiter.api.Test;

import org.mockito.InOrder;

import org.mockito.MockedStatic;

import org.mockito.Mockito;



import java.lang.reflect.Field;



import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.ArgumentMatchers.anyLong;

import static org.mockito.Mockito.doNothing;

import static org.mockito.Mockito.doReturn;

import static org.mockito.Mockito.inOrder;

import static org.mockito.Mockito.mockStatic;
import com.freemaf.agent.QwenProfilePool;
import org.junit.jupiter.api.AfterEach;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.verify;
import org.mockito.MockedConstruction;



/**

 * Step 2.1.9 unit tests for CdpBootstrap lifecycle changes (AUD-05/AUD-56/AUD-57).

 * Uses Mockito CALLS_REAL_METHODS so the real method body runs on a mock whose

 * constructor was bypassed. No live Chrome, no ChromeProcessLauncher spawn.

 */

class CdpBootstrapLifecycleTest {



    private static CdpBootstrap newRealMethodsMock() {

        return Mockito.mock(CdpBootstrap.class, Mockito.CALLS_REAL_METHODS);

    }



    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {

        Field f = owner.getDeclaredField(name);

        f.setAccessible(true);

        f.set(target, value);

    }



    private static void setBooleanField(Class<?> owner, Object target, String name, boolean value) throws Exception {

        Field f = owner.getDeclaredField(name);

        f.setAccessible(true);

        f.setBoolean(target, value);

    }



    private static void setLongField(Class<?> owner, Object target, String name, long value) throws Exception {

        Field f = owner.getDeclaredField(name);

        f.setAccessible(true);

        f.setLong(target, value);

    }



    @Test

    void ensureExecutorTabFreshClosesOldBeforeOpen() throws Exception {

        CdpBootstrap b = newRealMethodsMock();

        doReturn(true).doReturn(true).when(b).isExecutorTabOpen();

        doNothing().when(b).closeExecutor();

        doReturn(null).when(b).openExecutor();



        b.ensureExecutorTabFresh();



        InOrder io = inOrder(b);

        io.verify(b).closeExecutor();

        io.verify(b).openExecutor();

    }



    @Test

    void ensureExecutorTabFreshThrowsWhenOpenFails() throws Exception {

        CdpBootstrap b = newRealMethodsMock();

        doReturn(false).doReturn(false).when(b).isExecutorTabOpen();

        doNothing().when(b).closeExecutor();

        doReturn(null).when(b).openExecutor();



        assertThrows(IllegalStateException.class, () -> b.ensureExecutorTabFresh());

    }



    @Test

    void adoptedChromeStopClosesViaBrowserClose() throws Exception {

        CdpBootstrap b = newRealMethodsMock();

        doNothing().when(b).closeReviewer();

        doNothing().when(b).closeExecutor();



        CdpSession sessMock = Mockito.mock(CdpSession.class);

        Mockito.when(sessMock.waitForDisconnect(anyLong())).thenReturn(true);

        setField(CdpBootstrap.class, b, "session", sessMock);

        setBooleanField(CdpBootstrap.class, b, "chromeAdopted", true);

        setLongField(CdpBootstrap.class, b, "adoptedChromePid", 12345L);



        try (MockedStatic<ChromeProcessLauncher> cpl = mockStatic(ChromeProcessLauncher.class)) {

            b.stop();

            Mockito.verify(sessMock).browserClose();

            cpl.verify(() -> ChromeProcessLauncher.killPidTree(anyLong()), Mockito.never());

        }

    }



    @Test

    void adoptedChromeStopFallsBackToKill() throws Exception {

        CdpBootstrap b = newRealMethodsMock();

        doNothing().when(b).closeReviewer();

        doNothing().when(b).closeExecutor();



        CdpSession sessMock = Mockito.mock(CdpSession.class);

        Mockito.when(sessMock.waitForDisconnect(anyLong())).thenReturn(false);

        setField(CdpBootstrap.class, b, "session", sessMock);

        setBooleanField(CdpBootstrap.class, b, "chromeAdopted", true);

        setLongField(CdpBootstrap.class, b, "adoptedChromePid", 12345L);



        try (MockedStatic<ChromeProcessLauncher> cpl = mockStatic(ChromeProcessLauncher.class)) {

            b.stop();

            Mockito.verify(sessMock).browserClose();

            cpl.verify(() -> ChromeProcessLauncher.killPidTree(12345L));

        }

    }



    @Test

    void isRunningReturnsTrueForAdoptedChrome() throws Exception {

        CdpBootstrap b = newRealMethodsMock();

        CdpSession sessMock = Mockito.mock(CdpSession.class);

        Mockito.when(sessMock.isConnected()).thenReturn(true);

        setField(CdpBootstrap.class, b, "session", sessMock);

        // chromeProcess left null (adopted-Chrome marker)



        assertTrue(b.isRunning());

    }



    @Test

    void isRunningReturnsFalseWhenSessionNotConnected() throws Exception {

        CdpBootstrap b = newRealMethodsMock();

        CdpSession sessMock = Mockito.mock(CdpSession.class);

        Mockito.when(sessMock.isConnected()).thenReturn(false);

        setField(CdpBootstrap.class, b, "session", sessMock);



        assertFalse(b.isRunning());

    }


    @Test
    void pauseForStopKeepsExecutorTabIdAndDoesNotCloseChrome() throws Exception {
        CdpBootstrap b = newRealMethodsMock();
        doNothing().when(b).closeReviewer();
        com.freemaf.agent.Config cfg = Mockito.mock(com.freemaf.agent.Config.class);
        Mockito.when(cfg.getCdpExecutorTabId()).thenReturn("tab-preserved-123");
        setField(CdpBootstrap.class, b, "config", cfg);
        CdpSession sessMock = Mockito.mock(CdpSession.class);
        setField(CdpBootstrap.class, b, "session", sessMock);

        b.pauseForStop();

        Mockito.verify(b, Mockito.never()).closeExecutor();
        Mockito.verify(cfg, Mockito.never()).setCdpExecutorTabId(Mockito.anyString());
        Mockito.verify(sessMock, Mockito.never()).browserClose();
        Mockito.verify(sessMock, Mockito.never()).close();
    }


    private static final List<Path> SCRATCH_ROOTS = new ArrayList<>();

    @AfterEach
    void cleanupScratchRoots() throws Exception {
        for (Path root : SCRATCH_ROOTS) {
            if (Files.exists(root)) {
                try (var walk = Files.walk(root)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (Exception ignored) { }
                    });
                }
            }
        }
        SCRATCH_ROOTS.clear();
        Files.deleteIfExists(Path.of("agent/cache/cdp-9301.lock"));
        Files.deleteIfExists(Path.of("agent/cache/cdp-9302.lock"));
        Files.deleteIfExists(Path.of("agent/cache/cdp-0.lock"));
    }

    private static Object getField(Class<?> owner, Object target, String name) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static void setInst(Object inst, String name, Object value) throws Exception {
        setField(inst.getClass(), inst, name, value);
    }

    private static void setInstBoolean(Object inst, String name, boolean value) throws Exception {
        setBooleanField(inst.getClass(), inst, name, value);
    }

    private static Config cfg() {
        Config c = Mockito.mock(Config.class);
        Mockito.when(c.getCdpExecutorTabId()).thenReturn("");
        Mockito.when(c.getCdpReviewerTabId()).thenReturn("");
        return c;
    }

    private static QwenProfilePool scratchPool(String name) throws IOException {
        Path root = Path.of("agent/cache/_/s232" + name + System.nanoTime());
        SCRATCH_ROOTS.add(root);
        return new QwenProfilePool(root);
    }

    private static QwenProfilePool twoAccountPool() throws IOException {
        QwenProfilePool pool = scratchPool("two");
        pool.insertAsNext("Exec", "profile-01");
        pool.insertAsNext("Rev", "profile-02");
        pool.save();
        return pool;
    }

    private static CdpBootstrap newProductionMock(Config cfg, QwenProfilePool pool) throws Exception {
        CdpBootstrap b = Mockito.mock(CdpBootstrap.class, Mockito.CALLS_REAL_METHODS);
        setField(CdpBootstrap.class, b, "config", cfg);
        setBooleanField(CdpBootstrap.class, b, "productionTopology", true);
        setField(CdpBootstrap.class, b, "poolForTest", pool);
        return b;
    }

    @Test
    void productionConstructorSucceedsOnEmptyPoolAndStartRefuses() throws Exception {
        Config cfg = cfg();
        CdpBootstrap b = assertDoesNotThrow(() -> new CdpBootstrap(cfg));
        QwenProfilePool pool = scratchPool("empty");
        setField(CdpBootstrap.class, b, "poolForTest", pool);
        assertThrows(IOException.class, () -> b.start(false, true, true));
    }

    @Test
    void twoInstancesResolveDifferentAccountsAndProfileDirs() throws Exception {
        CdpBootstrap b = newProductionMock(cfg(), twoAccountPool());
        doNothing().when(b).launchExecutorInstance();
        b.start(false, true, true);
        Object ex = getField(CdpBootstrap.class, b, "executorInstance");
        Object rev = getField(CdpBootstrap.class, b, "reviewerInstance");
        assertTrue(ex != null && rev != null && ex != rev);
        assertEquals(9301, ((Integer) getField(ex.getClass(), ex, "port")).intValue());
        assertEquals(9302, ((Integer) getField(rev.getClass(), rev, "port")).intValue());
        Path exProfile = (Path) getField(ex.getClass(), ex, "profilePath");
        Path revProfile = (Path) getField(rev.getClass(), rev, "profilePath");
        assertEquals("profile-01", exProfile.getFileName().toString());
        assertEquals("profile-02", revProfile.getFileName().toString());
        assertNotEquals(exProfile, revProfile);
    }

    @Test
    void reviewerInstanceNotStartedUntilFirstReviewerCall() throws Exception {
        CdpBootstrap b = newProductionMock(cfg(), twoAccountPool());
        doNothing().when(b).launchExecutorInstance();
        b.start(false, true, true);
        Object rev = getField(CdpBootstrap.class, b, "reviewerInstance");
        assertTrue(getField(rev.getClass(), rev, "session") == null);
        assertTrue(getField(rev.getClass(), rev, "chromeProcess") == null);
        verify(b, never()).launchReviewerInstance();
        doThrow(new IOException("lazy-reviewer")).when(b).launchReviewerInstance();
        assertThrows(IOException.class, () -> b.openReviewer());
        verify(b).launchReviewerInstance();
    }

    @Test
    void executorTabIdIsNeverAdoptedOnReviewerInstance() throws Exception {
        Config cfg = cfg();
        CdpBootstrap b = newProductionMock(cfg, twoAccountPool());
        doNothing().when(b).launchExecutorInstance();
        b.start(false, true, true);
        Object ex = getField(CdpBootstrap.class, b, "executorInstance");
        Object rev = getField(CdpBootstrap.class, b, "reviewerInstance");
        CdpSession exSession = Mockito.mock(CdpSession.class);
        CdpSession revSession = Mockito.mock(CdpSession.class);
        CdpTabInfo execTab = new CdpTabInfo("exec-tab", "", "", "");
        Mockito.when(exSession.listTabs()).thenReturn(List.of(execTab));
        Mockito.when(revSession.listTabs()).thenReturn(List.of());
        setInst(ex, "session", exSession);
        setInst(rev, "session", revSession);
        Mockito.when(cfg.getCdpReviewerTabId()).thenReturn(execTab.id());
        doNothing().when(b).launchReviewerInstance();
        CdpTabInfo newTab = new CdpTabInfo("rev-tab", "", "", "");
        try (MockedConstruction<CdpQwen> ignored = mockConstruction(CdpQwen.class, (m, ctx) -> {
            Mockito.when(m.activeTabInfo()).thenReturn(newTab);
            Mockito.when(m.ensureModel(anyString())).thenReturn(true);
        })) {
            b.openReviewer();
        }
        CdpTabInfo revTab = (CdpTabInfo) getField(rev.getClass(), rev, "reviewerTabInfo");
        assertNotEquals(execTab.id(), revTab.id());
        assertEquals(newTab.id(), revTab.id());
    }

    @Test
    void reviewerCallNeverCreatesTabOnExecutorInstance() throws Exception {
        CdpBootstrap b = newProductionMock(cfg(), twoAccountPool());
        doNothing().when(b).launchExecutorInstance();
        b.start(false, true, true);
        Object ex = getField(CdpBootstrap.class, b, "executorInstance");
        Object rev = getField(CdpBootstrap.class, b, "reviewerInstance");
        CdpSession exSession = Mockito.mock(CdpSession.class);
        CdpSession revSession = Mockito.mock(CdpSession.class);
        Mockito.when(exSession.listTabs()).thenReturn(List.of());
        Mockito.when(revSession.listTabs()).thenReturn(List.of());
        setInst(ex, "session", exSession);
        setInst(rev, "session", revSession);
        doNothing().when(b).launchReviewerInstance();
        CdpTabInfo newTab = new CdpTabInfo("rev-tab", "", "", "");
        try (MockedConstruction<CdpQwen> ignored = mockConstruction(CdpQwen.class, (m, ctx) -> {
            Mockito.when(m.activeTabInfo()).thenReturn(newTab);
            Mockito.when(m.ensureModel(anyString())).thenReturn(true);
        })) {
            b.openReviewer();
        }
        assertTrue(getField(ex.getClass(), ex, "reviewerTabInfo") == null);
        assertTrue(getField(ex.getClass(), ex, "reviewer") == null);
        assertTrue(getField(rev.getClass(), rev, "executor") == null);
        assertTrue(getField(rev.getClass(), rev, "executorTabInfo") == null);
    }

    @Test
    void pauseForStopClosesReviewerInstanceAndKeepsExecutor() throws Exception {
        Config cfg = cfg();
        Mockito.when(cfg.getCdpExecutorTabId()).thenReturn("exec-tab");
        CdpBootstrap b = newProductionMock(cfg, twoAccountPool());
        doNothing().when(b).launchExecutorInstance();
        b.start(false, true, true);
        Object ex = getField(CdpBootstrap.class, b, "executorInstance");
        Object rev = getField(CdpBootstrap.class, b, "reviewerInstance");
        CdpSession exSession = Mockito.mock(CdpSession.class);
        CdpSession revSession = Mockito.mock(CdpSession.class);
        Mockito.when(revSession.waitForDisconnect(anyLong())).thenReturn(true);
        setInst(ex, "session", exSession);
        setInst(rev, "session", revSession);
        setInstBoolean(rev, "chromeAdopted", true);
        setInst(rev, "adoptedChromePid", 12345L);
        b.pauseForStop();
        Mockito.verify(revSession).browserClose();
        Mockito.verify(exSession, never()).browserClose();
        Mockito.verify(exSession, never()).close();
        Mockito.verify(cfg, never()).setCdpExecutorTabId(anyString());
    }

    @Test
    void portRecoveryKillsFrameworkOwnerAndReturnsWhenFree() throws Exception {
        Path profile = ChromeProcessLauncher.resolveProfilePath();
        ChromeProcessLauncher.PortOwner busy = ChromeProcessLauncher.PortOwner.framework(4242L, "chrome.exe");
        ChromeProcessLauncher.PortOwner free = ChromeProcessLauncher.PortOwner.free();
        try (var ms = mockStatic(ChromeProcessLauncher.class)) {
            ms.when(() -> ChromeProcessLauncher.inspectPort(9301, profile)).thenReturn(busy, free);
            ms.when(() -> ChromeProcessLauncher.killPidTree(4242L)).thenAnswer(inv -> null);
            CdpBootstrap.ensurePortAssignable(9301, profile);
            ms.verify(() -> ChromeProcessLauncher.killPidTree(4242L), times(1));
        }
    }

    @Test
    void portRecoveryThrowsNamedErrorForForeignOwnerWithoutKilling() {
        Path profile = ChromeProcessLauncher.resolveProfilePath();
        ChromeProcessLauncher.PortOwner foreign = ChromeProcessLauncher.PortOwner.foreign(9999L, "chrome.exe");
        try (var ms = mockStatic(ChromeProcessLauncher.class)) {
            ms.when(() -> ChromeProcessLauncher.inspectPort(9301, profile)).thenReturn(foreign);
            IOException ex = assertThrows(IOException.class,
                    () -> CdpBootstrap.ensurePortAssignable(9301, profile));
            assertTrue(ex.getMessage().contains("9301"), "named error carries the port: " + ex.getMessage());
            ms.verify(() -> ChromeProcessLauncher.killPidTree(anyLong()), never());
        }
    }

    @Test
    void portRecoveryIsBoundedWhenFrameworkOwnerSurvives() {
        Path profile = ChromeProcessLauncher.resolveProfilePath();
        ChromeProcessLauncher.PortOwner busy = ChromeProcessLauncher.PortOwner.framework(4242L, "chrome.exe");
        try (var ms = mockStatic(ChromeProcessLauncher.class)) {
            ms.when(() -> ChromeProcessLauncher.inspectPort(9301, profile)).thenReturn(busy);
            long start = System.currentTimeMillis();
            assertThrows(IOException.class, () -> CdpBootstrap.ensurePortAssignable(9301, profile));
            long elapsed = System.currentTimeMillis() - start;
            assertTrue(elapsed < 15000L, "recovery must stay bounded, elapsed=" + elapsed);
            ms.verify(() -> ChromeProcessLauncher.killPidTree(4242L), atMost(3));
        }
    }

    @Test
    void relaunchExecutorRefusesCompatibilityTopology() {
        Config cfg = Mockito.mock(Config.class);
        CdpBootstrap boot = new CdpBootstrap(cfg, 9222);
        IOException ex = assertThrows(IOException.class, boot::relaunchExecutorOnCurrentProfile);
        assertTrue(ex.getMessage().contains("production topology"), ex.getMessage());
    }

    @Test
    void relaunchExecutorRefusesWhenReviewerAccountIsNotDistinct() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        Config cfg = Mockito.mock(Config.class);
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount solo = new QwenProfilePool.QwenAccount("Solo", "profile-01", 0, 0, 0L);
        Mockito.when(pool.current()).thenReturn(solo);
        Mockito.when(pool.nextAccount()).thenReturn(solo);
        setField(CdpBootstrap.class, boot, "config", cfg);
        setBooleanField(CdpBootstrap.class, boot, "productionTopology", true);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        IOException ex = assertThrows(IOException.class, boot::relaunchExecutorOnCurrentProfile);
        assertTrue(ex.getMessage().contains("different accounts"), ex.getMessage());
    }

    @Test
    void relaunchExecutorStopsGracefullyBeforeLaunchOnNewProfile() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        Config cfg = Mockito.mock(Config.class);
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount fresh = new QwenProfilePool.QwenAccount("Fresh", "profile-03", 0, 0, 0L);
        QwenProfilePool.QwenAccount rev = new QwenProfilePool.QwenAccount("Rev", "profile-02", 0, 0, 0L);
        Mockito.when(pool.current()).thenReturn(fresh);
        Mockito.when(pool.nextAccount()).thenReturn(rev);
        Path oldDir = Path.of("agent/cache/_/s2r10old");
        Path newDir = Path.of("agent/cache/_/s2r10new");
        Path revDir = Path.of("agent/cache/_/s2r10rev");
        Mockito.when(pool.profileDir(fresh)).thenReturn(newDir);
        Class<?> instClass = Class.forName("com.freemaf.agent.cdp.CdpBootstrap$Instance");
        java.lang.reflect.Constructor<?> ctor = instClass.getDeclaredConstructor(int.class, boolean.class);
        ctor.setAccessible(true);
        Object exec = ctor.newInstance(9301, true);
        Object revInst = ctor.newInstance(9302, false);
        setField(instClass, exec, "profilePath", oldDir);
        setBooleanField(instClass, exec, "chromeAdopted", true);
        setLongField(instClass, exec, "adoptedChromePid", 4242L);
        setField(instClass, revInst, "profilePath", revDir);
        setField(CdpBootstrap.class, boot, "config", cfg);
        setBooleanField(CdpBootstrap.class, boot, "productionTopology", true);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        setField(CdpBootstrap.class, boot, "executorInstance", exec);
        setField(CdpBootstrap.class, boot, "reviewerInstance", revInst);
        Mockito.doNothing().when(boot).stopExecutorForRelaunch();
        Mockito.doNothing().when(boot).launchExecutorInstance();
        boot.relaunchExecutorOnCurrentProfile();
        InOrder order = inOrder(boot);
        order.verify(boot).stopExecutorForRelaunch();
        order.verify(boot).launchExecutorInstance();
        Field pp = instClass.getDeclaredField("profilePath");
        pp.setAccessible(true);
        assertEquals(newDir, pp.get(exec));
        assertEquals(revDir, pp.get(revInst));
        Field adopted = instClass.getDeclaredField("chromeAdopted");
        adopted.setAccessible(true);
        assertFalse(adopted.getBoolean(exec));
        Field pid = instClass.getDeclaredField("adoptedChromePid");
        pid.setAccessible(true);
        assertEquals(0L, pid.getLong(exec));
        verify(cfg, times(1)).setCdpExecutorTabId("");
    }

    @Test
    void nextExecutorAccountSkipsTheReviewerAccount() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount a = new QwenProfilePool.QwenAccount("A", "profile-01", 0, 0, 0L);
        QwenProfilePool.QwenAccount b = new QwenProfilePool.QwenAccount("B", "profile-02", 0, 0, 0L);
        QwenProfilePool.QwenAccount c = new QwenProfilePool.QwenAccount("C", "profile-03", 0, 0, 0L);
        Mockito.when(pool.isEmpty()).thenReturn(false);
        Mockito.when(pool.accounts()).thenReturn(java.util.List.of(a, b, c));
        Mockito.when(pool.currentIndex()).thenReturn(0);
        Mockito.when(pool.reviewerIndex()).thenReturn(1);
        Mockito.when(pool.reviewerAccount()).thenReturn(b);
        Mockito.when(pool.makeCurrent("profile-03")).thenReturn(true);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        assertEquals("C", boot.nextExecutorAccount().nickname());
        assertTrue(boot.rotateExecutorToNextAccount());
        verify(pool, times(1)).makeCurrent("profile-03");
    }

    @Test
    void nextExecutorAccountIsNullWithOnlyTwoAccounts() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount a = new QwenProfilePool.QwenAccount("A", "profile-01", 0, 0, 0L);
        QwenProfilePool.QwenAccount b = new QwenProfilePool.QwenAccount("B", "profile-02", 0, 0, 0L);
        Mockito.when(pool.isEmpty()).thenReturn(false);
        Mockito.when(pool.accounts()).thenReturn(java.util.List.of(a, b));
        Mockito.when(pool.currentIndex()).thenReturn(0);
        Mockito.when(pool.reviewerIndex()).thenReturn(1);
        Mockito.when(pool.reviewerAccount()).thenReturn(b);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        org.junit.jupiter.api.Assertions.assertNull(boot.nextExecutorAccount());
        assertFalse(boot.rotateExecutorToNextAccount());
        verify(pool, never()).makeCurrent(anyString());
    }

    @Test
    void resetAccountQuotaZeroesBothCountersAndClosedAt() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        boot.resetAccountQuota("Thirty");
        verify(pool, times(1)).setExecutorGenerations("Thirty", 0);
        verify(pool, times(1)).setReviewerGenerations("Thirty", 0);
        verify(pool, times(1)).setClosedAt("Thirty", 0L);
    }

    @Test
    void relaunchReviewerStopsGracefullyBeforeLaunchAndKeepsExecutorUntouched() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        Config cfg = Mockito.mock(Config.class);
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount exec = new QwenProfilePool.QwenAccount("Exec", "profile-01", 0, 0, 0L);
        QwenProfilePool.QwenAccount rev2 = new QwenProfilePool.QwenAccount("Rev2", "profile-03", 0, 0, 0L);
        Mockito.when(pool.reviewerAccount()).thenReturn(rev2);
        Mockito.when(pool.current()).thenReturn(exec);
        Path execDir = Path.of("agent/cache/_/s248exec");
        Path oldRevDir = Path.of("agent/cache/_/s248oldrev");
        Path newRevDir = Path.of("agent/cache/_/s248newrev");
        Mockito.when(pool.profileDir(rev2)).thenReturn(newRevDir);
        Class<?> instClass = Class.forName("com.freemaf.agent.cdp.CdpBootstrap$Instance");
        java.lang.reflect.Constructor<?> ctor = instClass.getDeclaredConstructor(int.class, boolean.class);
        ctor.setAccessible(true);
        Object execInst = ctor.newInstance(9301, true);
        Object revInst = ctor.newInstance(9302, false);
        setField(instClass, execInst, "profilePath", execDir);
        setField(instClass, revInst, "profilePath", oldRevDir);
        setBooleanField(instClass, revInst, "chromeAdopted", true);
        setLongField(instClass, revInst, "adoptedChromePid", 4242L);
        setField(CdpBootstrap.class, boot, "config", cfg);
        setBooleanField(CdpBootstrap.class, boot, "productionTopology", true);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        setField(CdpBootstrap.class, boot, "executorInstance", execInst);
        setField(CdpBootstrap.class, boot, "reviewerInstance", revInst);
        Mockito.doNothing().when(boot).stopReviewerForRelaunch();
        Mockito.doNothing().when(boot).launchReviewerInstance();
        boot.relaunchReviewerOnCurrentProfile();
        InOrder order = inOrder(boot);
        order.verify(boot).stopReviewerForRelaunch();
        order.verify(boot).launchReviewerInstance();
        Field pp = instClass.getDeclaredField("profilePath");
        pp.setAccessible(true);
        assertEquals(newRevDir, pp.get(revInst));
        assertEquals(execDir, pp.get(execInst));
        Field adopted = instClass.getDeclaredField("chromeAdopted");
        adopted.setAccessible(true);
        assertFalse(adopted.getBoolean(revInst));
        Field pid = instClass.getDeclaredField("adoptedChromePid");
        pid.setAccessible(true);
        assertEquals(0L, pid.getLong(revInst));
        verify(cfg, times(1)).setCdpReviewerTabId("");
        verify(cfg, never()).setCdpExecutorTabId(anyString());
        verify(boot, never()).relaunchExecutorOnCurrentProfile();
        verify(boot, never()).stopExecutorForRelaunch();
        verify(boot, never()).launchExecutorInstance();
    }

    @Test
    void rotateReviewerToNextAccountSignalsWhenNoThirdAccountExists() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        Mockito.when(pool.isEmpty()).thenReturn(false);
        Mockito.when(pool.advanceReviewer()).thenReturn(false);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        assertFalse(boot.rotateReviewerToNextAccount());
        Mockito.when(pool.advanceReviewer()).thenReturn(true);
        assertTrue(boot.rotateReviewerToNextAccount());
        verify(pool, times(2)).advanceReviewer();
        CdpBootstrap bare = newRealMethodsMock();
        assertFalse(bare.rotateReviewerToNextAccount());
    }

    @Test
    void nextReviewerAccountPeeksTheAdvanceTargetWithoutRotating() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount a = new QwenProfilePool.QwenAccount("A", "profile-01", 0, 0, 0L);
        QwenProfilePool.QwenAccount b = new QwenProfilePool.QwenAccount("B", "profile-02", 0, 0, 0L);
        QwenProfilePool.QwenAccount c = new QwenProfilePool.QwenAccount("C", "profile-03", 0, 0, 0L);
        Mockito.when(pool.isEmpty()).thenReturn(false);
        Mockito.when(pool.accounts()).thenReturn(java.util.List.of(a, b, c));
        Mockito.when(pool.currentIndex()).thenReturn(0);
        Mockito.when(pool.reviewerIndex()).thenReturn(1);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        assertEquals("C", boot.nextReviewerAccount().nickname());
        verify(pool, never()).advanceReviewer();
        verify(pool, never()).makeCurrent(anyString());
    }

    @Test
    void nextReviewerAccountIsNullBelowThreeAccountsOrWithoutPool() throws Exception {
        CdpBootstrap boot = newRealMethodsMock();
        QwenProfilePool pool = Mockito.mock(QwenProfilePool.class);
        QwenProfilePool.QwenAccount a = new QwenProfilePool.QwenAccount("A", "profile-01", 0, 0, 0L);
        QwenProfilePool.QwenAccount b = new QwenProfilePool.QwenAccount("B", "profile-02", 0, 0, 0L);
        Mockito.when(pool.isEmpty()).thenReturn(false);
        Mockito.when(pool.accounts()).thenReturn(java.util.List.of(a, b));
        Mockito.when(pool.currentIndex()).thenReturn(0);
        Mockito.when(pool.reviewerIndex()).thenReturn(1);
        setField(CdpBootstrap.class, boot, "activePool", pool);
        org.junit.jupiter.api.Assertions.assertNull(boot.nextReviewerAccount());
        CdpBootstrap bare = newRealMethodsMock();
        org.junit.jupiter.api.Assertions.assertNull(bare.nextReviewerAccount());
    }

    @Test
    void recordGenerationFreezesAtBudgetAndCloses() throws Exception {
        Path scratch = Files.createDirectories(Path.of("agent/cache/_", "s6fixG1-" + System.nanoTime()));
        try {
            QwenProfilePool pool = new QwenProfilePool(scratch);
            pool.load();
            pool.insertAsNext("A", "profile-01");
            pool.insertAsNext("B", "profile-02");
            pool.setReviewerGenerations("B", 45);
            CdpBootstrap boot = new CdpBootstrap(new Config());
            Field f = CdpBootstrap.class.getDeclaredField("activePool");
            f.setAccessible(true);
            f.set(boot, pool);
            assertEquals(45, boot.recordGeneration(true));
            assertEquals(45, pool.reviewerAccount().reviewerGenerations());
            assertTrue(pool.reviewerAccount().closedAtMs() > 0L, "an exhausted account must carry a closure timestamp");
        } finally {
            try (var walk = Files.walk(scratch)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    @Test
    void alignPhaseClosesAccountAtBudgetEnd() throws Exception {
        Path scratch = Files.createDirectories(Path.of("agent/cache/_", "s6fixE2-" + System.nanoTime()));
        try {
            QwenProfilePool pool = new QwenProfilePool(scratch);
            pool.load();
            pool.insertAsNext("A", "profile-01");
            pool.insertAsNext("B", "profile-02");
            pool.setReviewerGenerations("B", 12);
            CdpBootstrap boot = new CdpBootstrap(new Config());
            Field f = CdpBootstrap.class.getDeclaredField("activePool");
            f.setAccessible(true);
            f.set(boot, pool);
            boot.alignPhase(true, 45);
            assertEquals(45, pool.reviewerAccount().reviewerGenerations());
            assertTrue(pool.reviewerAccount().closedAtMs() > 0L, "alignment to the budget end must close the account");
        } finally {
            try (var walk = Files.walk(scratch)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }

    @Test
    void recordGenerationDoesNotIncrementPastBudget() throws Exception {
        Path scratch = Files.createDirectories(Path.of("agent/cache/_", "s6fixG2-" + System.nanoTime()));
        try {
            QwenProfilePool pool = new QwenProfilePool(scratch);
            pool.load();
            pool.insertAsNext("A", "profile-01");
            pool.insertAsNext("B", "profile-02");
            pool.setReviewerGenerations("B", 45);
            pool.setClosedAt("B", 12345L);
            CdpBootstrap boot = new CdpBootstrap(new Config());
            Field f = CdpBootstrap.class.getDeclaredField("activePool");
            f.setAccessible(true);
            f.set(boot, pool);
            assertEquals(45, boot.recordGeneration(true));
            assertEquals(45, pool.reviewerAccount().reviewerGenerations());
            assertEquals(12345L, pool.reviewerAccount().closedAtMs());
        } finally {
            try (var walk = Files.walk(scratch)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }
}

