package com.freemaf.agent.cdp;
import com.freemaf.agent.AgentConstants;
import com.freemaf.agent.AppLogger;
import com.freemaf.agent.Config;
import com.freemaf.agent.QwenProfilePool;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import com.freemaf.agent.cdp.ChromeProcessLauncher.PortBusyException;
import com.freemaf.agent.cdp.ChromeProcessLauncher.PortOwner;
import com.freemaf.agent.GenerationBudget;

public final class CdpBootstrap {

    public static final int DEFAULT_PORT = 9222;
    private static final long PORT_WAIT_MS = 30_000L;
    private static final long LOGIN_WAIT_MS = 2L * 60L * 1000L;
    private static final long INPUT_WAIT_MS = 10_000L;
    private static final long PORT_FREE_WAIT_MS = 5_000L;
    private static final int PORT_FREE_ATTEMPTS = 3;
    private static final long PORT_FREE_POLL_MS = 150L;
    private static final String QWEN_HOST = "qwen.ai";
    private static final String ACTIVE_PIDS_FILE = "agent/cache/active_pids.txt";

    private final Config config;
    private final int port;
    private final boolean productionTopology;

    // Legacy reflection-injection bridges for CdpBootstrapLifecycleTest (private fields set by name).
    // They are not production state; instance() imports them once into the compatibility instance.
    private CdpSession session;
    private boolean chromeAdopted;
    private long adoptedChromePid;

    private Instance executorInstance;
    private Instance reviewerInstance;
    private QwenProfilePool poolForTest;
    private QwenProfilePool activePool;
    private boolean startHeadless;
    private boolean startEnsureLogin;
    private volatile java.util.function.Consumer<String> statusSink = null;

    // DECISION D56 [j05:S2-CHUNK1-PLAN-AMEND-D56-20261216]: instance 1 hosts ONLY the EXECUTOR role;
    //   only JUDGE and CODE_REVIEWER share instance 2. Distinct accounts and profile dirs are
    //   required, and Play is BLOCKED below two accounts. Instances are created LAZILY at start(),
    //   never in a constructor, because MainFrame builds this class at startup on an empty pool.
    //   D5 + D16 [j01]: one counter per instance plus account; two tabs in one instance share it.
    private static final class Instance {
        final int port;
        final boolean executorRole;
        Path profilePath;
        Process chromeProcess;
        CdpSession session;
        CdpQwen executor;
        CdpQwen reviewer;
        CdpTabInfo executorTabInfo;
        CdpTabInfo reviewerTabInfo;
        CdpTabInfo loginProbeTab;
        LoginFallbackHandler loginHandler;
        FileChannel lockChannel;
        FileLock lock;
        boolean allowReuseSession;
        long adoptedChromePid;
        boolean chromeAdopted;
        Instance(int port, boolean executorRole) {
            this.port = port;
            this.executorRole = executorRole;
        }
    }

    public CdpBootstrap(Config config) { this(config, AgentConstants.EXECUTOR_PORT, true); }

    public CdpBootstrap(Config config, int port) { this(config, port, false); }

    private CdpBootstrap(Config config, int port, boolean productionTopology) {
        if (config == null) throw new IllegalArgumentException("config is null");
        if (port <= 0) throw new IllegalArgumentException("port must be > 0");
        this.config = config;
        this.port = port;
        this.productionTopology = productionTopology;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            releaseLock();
        }, "cdp-shutdown"));
    }

    public void setStatusSink(java.util.function.Consumer<String> sink) { this.statusSink = sink; }

    private void emitStatus(String message) {
        java.util.function.Consumer<String> s = this.statusSink;
        if (s == null) return;
        try { s.accept(message); } catch (Exception ignored) { }
    }

    public Config config() { return config; }
    public int port() { return port; }

    private Instance instance() {
        if (executorInstance == null) {
            executorInstance = new Instance(port, true);
        }
        if (session != null) { executorInstance.session = session; session = null; }
        if (chromeAdopted) { executorInstance.chromeAdopted = true; chromeAdopted = false; }
        if (adoptedChromePid != 0L) { executorInstance.adoptedChromePid = adoptedChromePid; adoptedChromePid = 0L; }
        return executorInstance;
    }

    private Instance exec() {
        if (productionTopology) return executorInstance;
        return instance();
    }

    private Instance rev() {
        if (productionTopology) return reviewerInstance;
        return instance();
    }

    private synchronized void registerActivePid(long pid) {
        try {
            java.nio.file.Path path = java.nio.file.Path.of(ACTIVE_PIDS_FILE);
            java.nio.file.Files.createDirectories(path.getParent());
            java.util.Set<String> lines = new java.util.HashSet<>();
            if (java.nio.file.Files.exists(path)) lines.addAll(java.nio.file.Files.readAllLines(path));
            lines.add(String.valueOf(pid));
            java.nio.file.Files.write(path, lines);
        } catch (Exception e) { AppLogger.warn("registerActivePid failed: " + e.getMessage()); }
    }

    private synchronized void unregisterActivePid(long pid) {
        try {
            java.nio.file.Path path = java.nio.file.Path.of(ACTIVE_PIDS_FILE);
            if (!java.nio.file.Files.exists(path)) return;
            java.util.Set<String> lines = new java.util.HashSet<>(java.nio.file.Files.readAllLines(path));
            lines.remove(String.valueOf(pid));
            if (lines.isEmpty()) java.nio.file.Files.deleteIfExists(path);
            else java.nio.file.Files.write(path, lines);
        } catch (Exception e) { AppLogger.warn("unregisterActivePid failed: " + e.getMessage()); }
    }

    public synchronized void start(boolean headless) throws IOException { start(headless, false, false); }

    public synchronized void start(boolean headless, boolean ensureLogin) throws IOException { start(headless, ensureLogin, false); }

    public synchronized void start(boolean headless, boolean ensureLogin, boolean allowReuse) throws IOException {
        startHeadless = headless;
        startEnsureLogin = ensureLogin;
        if (productionTopology) {
            QwenProfilePool pool = poolForTest != null ? poolForTest : QwenProfilePool.production();
            pool.load();
            activePool = pool;
            AppLogger.info("CdpBootstrap.start: pool accounts=" + pool.accounts().size()
                    + " currentIndex=" + pool.currentIndex()
                    + " nicknames=" + pool.accounts().stream().map(a -> a.nickname()).collect(java.util.stream.Collectors.joining(",")));
            if (pool.accounts().size() < 2) {
                throw new IOException("CdpBootstrap.start: at least two Qwen accounts are required");
            }
            QwenProfilePool.QwenAccount execAcc = pool.current();
            QwenProfilePool.QwenAccount revAcc = pool.nextAccount();
            if (execAcc == null || revAcc == null) {
                throw new IOException("CdpBootstrap.start: pool current/next account is missing");
            }
            if (execAcc.nickname().equals(revAcc.nickname()) || execAcc.dirName().equals(revAcc.dirName())) {
                throw new IOException("CdpBootstrap.start: executor and reviewer must use different accounts and profiles");
            }
            if (executorInstance == null) executorInstance = new Instance(AgentConstants.EXECUTOR_PORT, true);
            if (reviewerInstance == null) reviewerInstance = new Instance(AgentConstants.REVIEWER_PORT, false);
            executorInstance.profilePath = pool.profileDir(execAcc);
            reviewerInstance.profilePath = pool.profileDir(revAcc);
            executorInstance.allowReuseSession = allowReuse;
            reviewerInstance.allowReuseSession = allowReuse;
            launchExecutorInstance();
            return;
        }
        Instance i = instance();
        i.profilePath = ChromeProcessLauncher.resolveProfilePath(Path.of("agent/cache/cdp-profile"));
        i.allowReuseSession = allowReuse;
        startInstance(i, headless, ensureLogin, allowReuse, config.getCdpExecutorTabId());
    }

    void launchExecutorInstance() throws IOException {
        Instance i = executorInstance;
        if (i == null) throw new IOException("CdpBootstrap: executor instance is not prepared");
        if (isInstanceRunning(i)) return;
        startInstance(i, startHeadless, startEnsureLogin, i.allowReuseSession, config.getCdpExecutorTabId());
    }

    void launchReviewerInstance() throws IOException {
        if (!productionTopology) return;
        Instance i = reviewerInstance;
        if (i == null) throw new IOException("CdpBootstrap: reviewer instance is not prepared");
        if (isInstanceRunning(i)) return;
        startInstance(i, startHeadless, startEnsureLogin, i.allowReuseSession, config.getCdpReviewerTabId());
    }

    private void startInstance(Instance i, boolean headless, boolean ensureLogin, boolean allowReuse, String storedTabId)
            throws IOException {
        i.allowReuseSession = allowReuse;
        if (i.chromeProcess != null && i.chromeProcess.isAlive()) return;
        if (i.lock == null) acquireLock(i);
        if (ensureLogin) emitStatus("Checking Qwen session...");
        try { doStart(i, headless, ensureLogin, allowReuse, storedTabId); }
        catch (IOException ex) { releaseLock(i); throw ex; }
    }

    private void doStart(Instance i, boolean headless, boolean ensureLogin, boolean allowReuse, String storedTabId)
            throws IOException {
        Path profile = i.profilePath;
        boolean hasStored = storedTabId != null && !storedTabId.isEmpty();
        PortOwner owner = ChromeProcessLauncher.inspectPort(i.port, profile);
        AppLogger.info("CdpBootstrap.doStart: port=" + i.port + " owner=" + owner.kind()
                + " pid=" + owner.pid() + " cmd=" + owner.commandLine());
        if (allowReuse && hasStored && owner.kind() == PortOwner.Kind.FRAMEWORK) {
            CdpTabInfo storedTab = findTabOnPort(i, storedTabId);
            AppLogger.info("CdpBootstrap.doStart: storedTabId=" + storedTabId
                    + " found=" + (storedTab != null) + " port=" + i.port);
            if (storedTab != null && probeAdoptedLogin(i, storedTab)) {
                AppLogger.info("CdpBootstrap.start: reusing existing framework Chrome on port " + i.port);
                i.chromeProcess = null;
                i.session = new CdpSession(i.port);
                i.loginHandler = new LoginFallbackHandler(i.port, profile.toString());
                i.adoptedChromePid = owner.pid();
                i.chromeAdopted = true;
                ChromeProcessLauncher.killFrameworkChromiumProcesses(profile, owner.pid());
                return;
            }
            if (storedTab != null) AppLogger.info("CdpBootstrap.start: adopted Chrome not logged in; restarting fresh");
            if (i.executorRole) config.setCdpExecutorTabId("");
            else config.setCdpReviewerTabId("");
        }
        i.adoptedChromePid = 0L;
        i.chromeAdopted = false;
        int killed = ChromeProcessLauncher.killFrameworkChromiumProcesses(profile, 0L);
        if (killed > 0) AppLogger.info("CdpBootstrap.start: killed " + killed + " orphan framework chrome process(es)");
        ensurePortAssignable(i.port, profile);
        i.chromeProcess = ChromeProcessLauncher.start(headless, i.port, profile);
        CdpHttpClient http = new CdpHttpClient(i.port);
        if (!http.waitForPort(PORT_WAIT_MS)) {
            throw new IOException("CDP port " + i.port + " did not open within " + PORT_WAIT_MS + " ms");
        }
        i.session = new CdpSession(i.port);
        i.loginHandler = new LoginFallbackHandler(i.port, profile.toString());
        if (ensureLogin && !isTestMode()) {
            if (headless) ensureLoggedInOrRelogin(i);
            else ensureLoggedInHeadful(i);
        }
    }

    /**
     * R2 (step 2.3R.1): automatic port-conflict recovery, no user dialog.
     * A framework-owned leftover is killed by PID tree and the port is polled until it is free.
     * A genuinely foreign process is never killed: a named IOException reaches showStartError.
     * Bounded: at most PORT_FREE_ATTEMPTS kill attempts inside PORT_FREE_WAIT_MS.
     */
    // DECISION R2 [j05:S2-2.3.3-CRUN-20261216_214735]: never show a port-busy YES/NO dialog. A
    //   framework-owned leftover is killed by PID tree and the port polled until free; only a
    //   genuinely foreign owner raises a named error. Ownership matches the profile store root.
    static void ensurePortAssignable(int port, Path profile) throws IOException {
        long deadline = System.currentTimeMillis() + PORT_FREE_WAIT_MS;
        long slice = PORT_FREE_WAIT_MS / PORT_FREE_ATTEMPTS;
        for (int attempt = 1; attempt <= PORT_FREE_ATTEMPTS; attempt++) {
            PortOwner owner = ChromeProcessLauncher.inspectPort(port, profile);
            AppLogger.info("CdpBootstrap.ensurePortAssignable: port=" + port + " owner=" + owner.kind()
                    + " pid=" + owner.pid() + " attempt=" + attempt + " cmd=" + owner.commandLine());
            if (owner.kind() == PortOwner.Kind.FREE) return;
            if (owner.kind() == PortOwner.Kind.FOREIGN) throw foreignPort(port, owner);
            ChromeProcessLauncher.killPidTree(owner.pid());
            long until = System.currentTimeMillis() + slice;
            if (until > deadline) until = deadline;
            while (System.currentTimeMillis() < until) {
                try {
                    Thread.sleep(PORT_FREE_POLL_MS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Port recovery interrupted on port " + port);
                }
                PortOwner after = ChromeProcessLauncher.inspectPort(port, profile);
                if (after.kind() == PortOwner.Kind.FREE) {
                    AppLogger.info("CdpBootstrap.ensurePortAssignable: port " + port
                            + " free after kill attempt " + attempt);
                    return;
                }
                if (after.kind() == PortOwner.Kind.FOREIGN) throw foreignPort(port, after);
            }
        }
        PortOwner last = ChromeProcessLauncher.inspectPort(port, profile);
        throw new PortBusyException("Port " + port + " stayed busy after " + PORT_FREE_ATTEMPTS
                + " framework-owned kill attempts (PID " + last.pid() + ")", port, last.pid(), last.commandLine());
    }

    private static PortBusyException foreignPort(int port, PortOwner owner) {
        return new PortBusyException("Port " + port + " is held by a non-framework process (PID "
                + owner.pid() + "). Close that process and press Play again.",
                port, owner.pid(), owner.commandLine());
    }

    private CdpTabInfo findTabOnPort(Instance i, String id) {
        if (id == null || id.isEmpty()) return null;
        try {
            CdpHttpClient http = new CdpHttpClient(i.port);
            for (CdpTabInfo t : http.list()) {
                if (id.equals(t.id())) return t;
            }
        } catch (Exception e) { AppLogger.warn("CdpBootstrap.findTabOnPort: " + e.getMessage()); }
        return null;
    }

    private boolean probeAdoptedLogin(Instance i, CdpTabInfo tab) {
        CdpSession probeSession = null;
        CdpQwen probe = null;
        try {
            probeSession = new CdpSession(i.port);
            probe = new CdpQwen(probeSession, null, tab);
            return probe.checkLoggedIn();
        } catch (Exception e) {
            AppLogger.warn("CdpBootstrap.probeAdoptedLogin: " + e.getMessage());
            return false;
        } finally {
            if (probe != null) {
                TabSession ts = probe.activeTab();
                if (ts != null) { try { ts.close(); } catch (Exception ignored) { } }
            }
            if (probeSession != null) { try { probeSession.close(); } catch (Exception ignored) { } }
        }
    }

    private void ensureLoggedInHeadful(Instance i) throws IOException {
        try {
            CdpQwen probe = new CdpQwen(i.session, i.loginHandler);
            try { probe.open(); } catch (Exception ex) {
                AppLogger.info("CdpBootstrap(headful): probe.open failed (expected when login is required): "
                        + ex.getMessage());
            }
            boolean loggedIn = false;
            try { loggedIn = probe.checkLoggedIn(); } catch (Exception ignored) { }
            if (loggedIn) {
                AppLogger.info("CdpBootstrap(headful): session valid");
                emitStatus("Qwen session is active.");
                // DECISION D69 [j13:S6-6.3.2-DEVIATION] - keep the fully validated probe tab for
                //   openRole instead of closing it; the close-then-reopen pair was the measured tab
                //   churn. Supersedes the S6 no-Java-edit wording (user approval 2026-12-20).
                i.loginProbeTab = probe.activeTabInfo();
                return;
            }
            AppLogger.info("CdpBootstrap(headful): not logged in; user must log in via visible window");
            emitStatus("Qwen login window is open. Please log in. Do not close the window while working.");
            long deadline = System.currentTimeMillis() + LOGIN_WAIT_MS;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(5_000L);
                if (probe.checkLoggedIn()) {
                    AppLogger.info("CdpBootstrap(headful): login detected, continuing");
                    emitStatus("Authorization successful.");
                    // DECISION D69 [j13:S6-6.3.2-DEVIATION] - after a manual login open() never
                    //   validated this page, so close the probe and let openRole open one fresh tab.
                    try { probe.closeActiveTab(); } catch (Exception ignored) { }
                    return;
                }
            }
            throw new IOException("Qwen login was not completed within 2 minutes. Press Play to retry.");
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            try { stopChromeAndSession(i); } catch (Exception ignored) { }
            throw new IOException("Login flow interrupted");
        }
    }

    private synchronized void ensureLoggedInOrRelogin(Instance i) throws IOException {
        try {
            CdpQwen probe = new CdpQwen(i.session, i.loginHandler);
            boolean loggedIn = false;
            try {
                probe.open();
                loggedIn = probe.checkLoggedIn();
            } catch (Exception probeEx) {
                AppLogger.info("CdpBootstrap: headless probe.open failed (expected when login is required): "
                        + probeEx.getMessage());
                try { loggedIn = probe.checkLoggedIn(); } catch (Exception ignored) { }
            }
            try { probe.closeActiveTab(); } catch (Exception ignored) { }
            if (loggedIn) {
                AppLogger.info("CdpBootstrap: session valid, no relogin needed");
                emitStatus("Qwen session is active.");
                return;
            }
            AppLogger.info("CdpBootstrap: session missing, restarting headful Chrome for login (port " + i.port + ")");
            emitStatus("Please wait, the Qwen login window is opening. Please log in.");
            stopChromeAndSession(i);
            PortOwner preHeadfulOwner = ChromeProcessLauncher.inspectPort(i.port, i.profilePath);
            AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: port owner before headful = "
                    + preHeadfulOwner.kind() + " pid=" + preHeadfulOwner.pid());
            int hfKilled = ChromeProcessLauncher.killFrameworkChromiumProcesses(i.profilePath, 0L);
            if (hfKilled > 0) AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: extra kill before headful = " + hfKilled);
            AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: starting headful Chrome (port " + i.port + ")");
            i.chromeProcess = ChromeProcessLauncher.start(false, i.port, i.profilePath);
            CdpHttpClient http = new CdpHttpClient(i.port);
            if (!http.waitForPort(PORT_WAIT_MS)) throw new IOException("Headful Chrome did not open on port " + i.port);
            i.session = new CdpSession(i.port);
            CdpQwen headfulProbe = new CdpQwen(i.session, i.loginHandler);
            try {
                headfulProbe.open();
            } catch (Exception headfulOpenEx) {
                AppLogger.info("CdpBootstrap: headfulProbe.open failed (expected when login is required): "
                        + headfulOpenEx.getMessage());
            }
            try {
                Thread.sleep(2000L);
                String headfulUrl = headfulProbe.evaluate("String(location.href)");
                AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: headful URL after open = " + headfulUrl);
                if (headfulUrl == null || !headfulUrl.contains(QWEN_HOST)) {
                    AppLogger.warn("CdpBootstrap.ensureLoggedInOrRelogin: headful tab not on Qwen; forcing navigate");
                    try { headfulProbe.navigate("https://chat.qwen.ai/"); } catch (Exception ignored) { }
                    Thread.sleep(3000L);
                    String afterNav = headfulProbe.evaluate("String(location.href)");
                    AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: headful URL after forced navigate = " + afterNav);
                }
            } catch (Exception headfulEx) {
                AppLogger.warn("CdpBootstrap.ensureLoggedInOrRelogin: headful URL check failed: " + headfulEx.getMessage());
            }
            long deadline = System.currentTimeMillis() + LOGIN_WAIT_MS;
            long lastLog = System.currentTimeMillis();
            boolean loggedInAfterWait = false;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(5_000L);
                boolean stillOk = headfulProbe.checkLoggedIn();
                if (stillOk) { loggedInAfterWait = true; break; }
                long now = System.currentTimeMillis();
                if (now - lastLog >= 5_000L) {
                    AppLogger.info("CdpBootstrap: still waiting for login (port " + i.port + ") loggedIn=" + stillOk);
                    lastLog = now;
                }
            }
            stopChromeAndSession(i);
            if (!loggedInAfterWait) {
                emitStatus("Login was not completed within 2 minutes. The login window is closed. Press Play to retry.");
                throw new IOException("Qwen login was not completed within 2 minutes. Press Play to retry.");
            }
            AppLogger.info("CdpBootstrap: login restored, restarting headless Chrome (port " + i.port + ")");
            emitStatus("Authorization successful.");
            PortOwner preHeadlessOwner = ChromeProcessLauncher.inspectPort(i.port, i.profilePath);
            AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: port owner before headless restore = "
                    + preHeadlessOwner.kind() + " pid=" + preHeadlessOwner.pid());
            int hlKilled = ChromeProcessLauncher.killFrameworkChromiumProcesses(i.profilePath, 0L);
            if (hlKilled > 0) {
                AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: extra kill before headless restore = " + hlKilled);
            }
            AppLogger.info("CdpBootstrap.ensureLoggedInOrRelogin: starting headless restore (port " + i.port + ")");
            i.chromeProcess = ChromeProcessLauncher.start(true, i.port, i.profilePath);
            http = new CdpHttpClient(i.port);
            if (!http.waitForPort(PORT_WAIT_MS)) throw new IOException("Headless restart did not open port " + i.port);
            i.session = new CdpSession(i.port);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            try { stopChromeAndSession(i); } catch (Exception ignored) { }
            throw new IOException("Login flow interrupted");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            try { stopChromeAndSession(i); } catch (Exception ignored) { }
            throw new IOException("Login flow failed: " + e.getMessage(), e);
        }
    }

    private void stopChromeAndSession(Instance i) {
        long deadPid = 0L;
        try { if (i.chromeProcess != null) deadPid = i.chromeProcess.pid(); } catch (Exception ignored) { }
        boolean browserCloseSent = false;
        if (i.session != null) {
            try {
                i.session.browserClose();
                browserCloseSent = true;
                AppLogger.info("CdpBootstrap.stopChromeAndSession: Browser.close sent");
            } catch (Exception e) {
                AppLogger.warn("CdpBootstrap.stopChromeAndSession: Browser.close failed: " + e.getMessage());
            }
        }
        if (i.chromeProcess != null) {
            boolean gracefulExit = false;
            try {
                gracefulExit = i.chromeProcess.waitFor(5, TimeUnit.SECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            if (gracefulExit) {
                AppLogger.info("CdpBootstrap.stopChromeAndSession: chrome graceful exit confirmed (pid=" + deadPid + ")");
            } else if (browserCloseSent) {
                AppLogger.warn("CdpBootstrap.stopChromeAndSession: chrome still alive 5 s after Browser.close (pid="
                        + deadPid + "); forcing stop");
            }
        }
        try { if (i.session != null) i.session.close(); } catch (Exception ignored) { }
        i.session = null;
        try {
            if (i.chromeProcess != null && i.chromeProcess.isAlive()) {
                ChromeProcessLauncher.stop(i.chromeProcess);
            }
        } catch (Exception ignored) { }
        i.chromeProcess = null;
        int remaining = ChromeProcessLauncher.killFrameworkChromiumProcesses(i.profilePath, 0L);
        if (remaining > 0) {
            AppLogger.info("CdpBootstrap.stopChromeAndSession: killed " + remaining
                    + " leftover chrome process(es) after stop (launcher pid=" + deadPid + ")");
        } else {
            AppLogger.info("CdpBootstrap.stopChromeAndSession: no leftover framework chrome (launcher pid=" + deadPid + ")");
        }
        Path lockPath = i.profilePath.resolve("SingletonLock");
        if (Files.exists(lockPath)) {
            AppLogger.info("CdpBootstrap.stopChromeAndSession: SingletonLock present before sleep; forcing delete");
            try { Files.deleteIfExists(lockPath); } catch (Exception ex) {
                AppLogger.warn("stopChromeAndSession: SingletonLock delete failed: " + ex.getMessage());
            }
        } else {
            AppLogger.info("CdpBootstrap.stopChromeAndSession: SingletonLock clean");
        }
        try { Thread.sleep(2000L); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }

    public synchronized CdpQwen openExecutor() throws Exception {
        Instance i = exec();
        ensureStarted(i);
        String stored = config.getCdpExecutorTabId();
        if (i.allowReuseSession && !stored.isEmpty()) {
            CdpTabInfo existing = findTabById(i, stored);
            if (existing != null) {
                AppLogger.info("CdpBootstrap.openExecutor: adopting stored tab " + stored);
                i.executor = new CdpQwen(i.session, i.loginHandler, existing);
                ensureModelGate(i.executor, "openExecutor(adopt)");
                reconcileInstanceIdentity(i, i.executor);
                i.executorTabInfo = existing;
                return i.executor;
            }
            config.setCdpExecutorTabId("");
        }
        if (i.executor != null || i.executorTabInfo != null) closeExecutor();
        i.executor = openRole(i);
        i.executorTabInfo = i.executor.activeTabInfo();
        if (i.executorTabInfo != null) {
            config.setCdpExecutorTabId(i.executorTabInfo.id());
        }
        return i.executor;
    }

    public synchronized CdpQwen openReviewer() throws Exception {
        if (productionTopology) launchReviewerInstance();
        Instance i = rev();
        ensureStarted(i);
        String stored = config.getCdpReviewerTabId();
        if (i.allowReuseSession && !stored.isEmpty()) {
            CdpTabInfo existing = findTabById(i, stored);
            if (existing != null) {
                AppLogger.info("CdpBootstrap.openReviewer: adopting stored tab " + stored);
                i.reviewer = new CdpQwen(i.session, i.loginHandler, existing);
                ensureModelGate(i.reviewer, "openReviewer(adopt)");
                reconcileInstanceIdentity(i, i.reviewer);
                i.reviewerTabInfo = existing;
                return i.reviewer;
            }
            config.setCdpReviewerTabId("");
        }
        if (i.reviewer != null || i.reviewerTabInfo != null) closeReviewer();
        i.reviewer = openRole(i);
        i.reviewerTabInfo = i.reviewer.activeTabInfo();
        if (i.reviewerTabInfo != null) {
            config.setCdpReviewerTabId(i.reviewerTabInfo.id());
        }
        return i.reviewer;
    }

    private CdpTabInfo findTabById(Instance i, String id) {
        if (i == null || id == null || id.isEmpty() || i.session == null) return null;
        for (CdpTabInfo t : i.session.listTabs()) if (id.equals(t.id())) return t;
        return null;
    }

    /**
     * R1 (step 2.3R.2): add-profile inserts a provisional dirName key because the nickname is only
     * readable after a production login. Reconcile it here, once the session is confirmed.
     */
    private void reconcileInstanceIdentity(Instance i, CdpQwen ds) {
        if (!productionTopology || activePool == null || i == null || i.profilePath == null || ds == null) return;
        String dirName = i.profilePath.getFileName().toString();
        String nickname;
        try {
            nickname = ds.readNickname();
        } catch (Exception e) {
            AppLogger.warn("CdpBootstrap.reconcileIdentity: readNickname failed for " + dirName
                    + ": " + e.getMessage());
            return;
        }
        if (nickname == null || nickname.trim().isEmpty()) {
            AppLogger.warn("CdpBootstrap.reconcileIdentity: blank nickname for " + dirName
                    + "; provisional key kept");
            return;
        }
        boolean applied = activePool.reconcileIdentity(dirName, nickname.trim());
        AppLogger.info("CdpBootstrap.reconcileIdentity: dir=" + dirName + " nickname=" + nickname.trim()
                + " applied=" + applied);
    }

    private void ensureModelGate(CdpQwen ds, String context) {
        if (!ds.ensureModel(QwenSelectors.MODEL_NAME_QWEN4_MAX)) {
            throw new IllegalStateException("CdpBootstrap." + context + ": model gate failed, "
                    + QwenSelectors.MODEL_NAME_QWEN4_MAX + " could not be selected");
        }
    }

    // DECISION D69 [j13:S6-6.3.2-DEVIATION] - the login probe already opened a fully validated
    //   fresh-chat tab; closing it and opening another one was pointless churn measured in the C
    //   run (ensureLoggedInHeadful open, then openRole open). Adopt it instead of recreating it.
    //   Supersedes the S6 no-Java-edit wording (user approval 2026-12-20).
    private CdpQwen openRole(Instance i) throws Exception {
        CdpTabInfo probeTab = i.loginProbeTab;
        i.loginProbeTab = null;
        CdpQwen ds;
        if (probeTab != null && findTabById(i, probeTab.id()) != null) {
            AppLogger.info("CdpBootstrap.openRole: adopting the login-probe tab " + probeTab.id());
            ds = new CdpQwen(i.session, i.loginHandler, probeTab);
        } else {
            ds = new CdpQwen(i.session, i.loginHandler);
            ds.open();
        }
        ds.waitForInput(INPUT_WAIT_MS);
        ensureModelGate(ds, "openRole");
        reconcileInstanceIdentity(i, ds);
        return ds;
    }

    public synchronized void closeExecutor() {
        Instance i = exec();
        if (i == null) { config.setCdpExecutorTabId(""); return; }
        CdpTabInfo tab = i.executorTabInfo; i.executorTabInfo = null;
        CdpQwen ex = i.executor; i.executor = null;
        if (tab != null && i.session != null) { try { i.session.closeTab(tab); } catch (Exception ignored) { } }
        if (ex != null) { try { ex.closeActiveTab(); } catch (Exception ignored) { } }
        config.setCdpExecutorTabId("");
    }

    public synchronized void closeReviewer() {
        Instance i = rev();
        if (i == null) { config.setCdpReviewerTabId(""); return; }
        CdpTabInfo tab = i.reviewerTabInfo; i.reviewerTabInfo = null;
        CdpQwen rev = i.reviewer; i.reviewer = null;
        if (tab != null && i.session != null) { try { i.session.closeTab(tab); } catch (Exception ignored) { } }
        if (rev != null) { try { rev.closeActiveTab(); } catch (Exception ignored) { } }
        config.setCdpReviewerTabId("");
    }

    public synchronized void stopAndClose() {
        try { closeReviewer(); } catch (Exception ignored) { }
        try { closeExecutor(); } catch (Exception ignored) { }
        if (productionTopology) {
            stopInstance(reviewerInstance);
            stopInstance(executorInstance);
        } else {
            stopInstance(instance());
        }
    }

    private void stopInstance(Instance i) {
        if (i == null) return;
        try {
            if (i.session != null && i.chromeProcess != null) {
                CdpHttpClient http = new CdpHttpClient(i.port);
                int forcedClosed = 0;
                List<CdpTabInfo> remaining = http.list();
                for (CdpTabInfo t : remaining) {
                    String url = t.url() == null ? "" : t.url();
                    if (url.contains(QWEN_HOST)) { if (http.closeTab(t.id())) forcedClosed++; }
                }
                if (forcedClosed > 0) {
                    AppLogger.info("CdpBootstrap.stop: force-closed " + forcedClosed + " leftover qwen tab(s)");
                } else {
                    AppLogger.info("CdpBootstrap.stop: no leftover qwen tabs");
                }
            } else if (i.session != null) {
                AppLogger.info("CdpBootstrap.stop: adopted Chrome left running (no owned process)");
            }
        } catch (Exception e) {
            AppLogger.warn("CdpBootstrap.stop: leftover scan failed: " + e.getMessage());
        }
        if (i.chromeProcess != null) {
            stopChromeAndSession(i);
        } else {
            if (i.chromeAdopted && i.session != null) {
                try {
                    i.session.browserClose();
                    AppLogger.info("CdpBootstrap.stop: Browser.close sent for adopted Chrome pid=" + i.adoptedChromePid);
                } catch (Exception e) {
                    AppLogger.warn("CdpBootstrap.stop: Browser.close failed for adopted Chrome: " + e.getMessage());
                }
                if (!i.session.waitForDisconnect(5000L)) {
                    try {
                        ChromeProcessLauncher.killPidTree(i.adoptedChromePid);
                        AppLogger.warn("CdpBootstrap.stop: adopted Chrome pid=" + i.adoptedChromePid
                                + " did not exit within 5s; killed");
                    } catch (Exception e) {
                        AppLogger.warn("CdpBootstrap.stop: fallback kill failed: " + e.getMessage());
                    }
                }
            }
            if (i.session != null) { try { i.session.close(); } catch (Exception ignored) { } i.session = null; }
        }
        i.adoptedChromePid = 0L;
        i.chromeAdopted = false;
        releaseLock(i);
    }

    public synchronized void pauseForStop() {
        try { closeReviewer(); } catch (Exception ignored) { }
        if (productionTopology) {
            try { stopInstance(reviewerInstance); } catch (Exception ignored) { }
        }
        String tabId = "";
        try { tabId = (config != null) ? config.getCdpExecutorTabId() : ""; } catch (Exception ignored) { }
        AppLogger.info("CdpBootstrap.pauseForStop: reviewer closed, executor preserved (tabId=" + tabId + ")");
    }

    public synchronized void stop() { stopAndClose(); }

    public void releaseOnExit() {
        releaseLock();
    }

    public synchronized boolean isReviewerTabOpen() {
        Instance i = rev();
        if (i == null || i.reviewerTabInfo == null || i.session == null) return false;
        String id = i.reviewerTabInfo.id();
        for (CdpTabInfo t : i.session.listTabs()) if (id.equals(t.id())) return true;
        return false;
    }

    public synchronized boolean isExecutorTabOpen() {
        Instance i = exec();
        if (i == null || i.executorTabInfo == null || i.session == null) return false;
        String id = i.executorTabInfo.id();
        for (CdpTabInfo t : i.session.listTabs()) if (id.equals(t.id())) return true;
        return false;
    }

    public synchronized void activateExecutor() {
        // A1-noop-activateTab-marker
    }

    public synchronized void activateReviewer() {
        // A1-noop-activateTab-marker
    }

    public synchronized void ensureExecutorTabFresh() throws Exception {
        Instance i = exec();
        if (i != null && i.session != null && !isInstanceRunning(i)) {
            relaunchExecutorOnCurrentProfile();
        }
        try {
            if (isExecutorTabOpen()) { closeExecutor(); }
        } catch (Exception e) {
            AppLogger.warn("ensureExecutorTabFresh: close old executor failed: " + e.getMessage());
        }
        openExecutor();
        if (!isExecutorTabOpen()) {
            throw new IllegalStateException("ensureExecutorTabFresh: executor tab not opened");
        }
    }

    /**
     * Step 2.3R10.2: graceful executor stop seam for the one-new-profile recovery. Closes the
     * executor tab, then the Browser.close-first Chrome shutdown, then the per-port lock.
     */
    void stopExecutorForRelaunch() {
        Instance i = executorInstance;
        if (i == null) return;
        closeExecutor();
        stopChromeAndSession(i);
        releaseLock(i);
    }

    /**
     * Step 2.3R10.2: relaunch the EXECUTOR instance on the pool CURRENT profile after a
     * one-new-profile recovery. The reviewer instance and its account are never touched (D56).
     */
    public synchronized void relaunchExecutorOnCurrentProfile() throws IOException {
        if (!productionTopology) {
            throw new IOException("CdpBootstrap.relaunchExecutor: production topology required");
        }
        if (activePool == null) {
            throw new IOException("CdpBootstrap.relaunchExecutor: no active pool");
        }
        activePool.load();
        QwenProfilePool.QwenAccount execAcc = activePool.current();
        QwenProfilePool.QwenAccount revAcc = activePool.nextAccount();
        if (execAcc == null || revAcc == null) {
            throw new IOException("CdpBootstrap.relaunchExecutor: pool current/next account is missing");
        }
        if (execAcc.nickname().equals(revAcc.nickname()) || execAcc.dirName().equals(revAcc.dirName())) {
            throw new IOException("CdpBootstrap.relaunchExecutor: executor and reviewer need different accounts");
        }
        Instance i = executorInstance;
        if (i == null || i.profilePath == null) {
            throw new IOException("CdpBootstrap.relaunchExecutor: executor instance is not prepared");
        }
        AppLogger.info("CdpBootstrap.relaunchExecutor: port=" + i.port + " oldProfile="
                + i.profilePath.getFileName() + " newProfile=" + execAcc.dirName());
        stopExecutorForRelaunch();
        i.profilePath = activePool.profileDir(execAcc);
        i.chromeAdopted = false;
        i.adoptedChromePid = 0L;
        config.setCdpExecutorTabId("");
        launchExecutorInstance();
    }

    /**
     * Step 2.4.7: next executor account distinct from the reviewer account (D59 O2, R2-I). Returns
     * null when no distinct target exists, which is the cooldown-pause and add-account signal.
     */
    public synchronized QwenProfilePool.QwenAccount nextExecutorAccount() {
        if (activePool == null || activePool.isEmpty()) return null;
        java.util.List<QwenProfilePool.QwenAccount> all = activePool.accounts();
        int size = all.size();
        if (size < 2) return null;
        int cur = activePool.currentIndex();
        int rev = activePool.reviewerIndex();
        QwenProfilePool.QwenAccount revAcc = activePool.reviewerAccount();
        for (int step = 1; step < size; step++) {
            int idx = (cur + step) % size;
            if (idx == rev) continue;
            QwenProfilePool.QwenAccount acc = all.get(idx);
            if (revAcc != null && acc.dirName().equals(revAcc.dirName())) continue;
            return acc;
        }
        return null;
    }

    /** Step 2.4.7: rotate the executor position onto the resolved next account. */
    public synchronized boolean rotateExecutorToNextAccount() {
        QwenProfilePool.QwenAccount target = nextExecutorAccount();
        if (target == null) return false;
        return activePool.makeCurrent(target.dirName());
    }

    /**
     * D59: when a cooled-down account becomes ready and is adopted, its 24 h quota period restarts,
     * so BOTH per-instance counters and closedAtMs of THAT account are zeroed. The account being
     * left is never touched: step 2.4.7 preserves its accounting across migration and restart.
     */
    // DECISION D59 [j06:S2-CHUNK2-2.4.1-20261218_062325]: closedAtMs is written when the counter of
    //   EITHER instance reaches the 45-generation budget, because one account shares all three
    //   model-tier quotas. When a cooled-down account is adopted, BOTH its counters and its
    //   closedAtMs reset, restarting its 24 h period.
    //   S7 [j15:S7-7.1-OPEN-20261221_195123, j14:A14-DEFAULTS-ACCEPTED-20261221]: budget 45, three tiers.
    public synchronized void resetAccountQuota(String nickname) {
        if (activePool == null || nickname == null || nickname.isEmpty()) return;
        activePool.setExecutorGenerations(nickname, 0);
        activePool.setReviewerGenerations(nickname, 0);
        activePool.setClosedAt(nickname, 0L);
        AppLogger.info("CdpBootstrap.resetAccountQuota: " + nickname + " adopted after cooldown; quota period restarted");
    }

    /** Step 2.4.8: graceful reviewer stop mirroring the executor seam; the executor is never touched. */
    void stopReviewerForRelaunch() {
        Instance i = reviewerInstance;
        if (i == null) return;
        closeReviewer();
        stopChromeAndSession(i);
        releaseLock(i);
    }

    /**
     * Step 2.4.8: rotate the reviewer position only (R2-I). Returns false when no third account exists,
     * which is the cooldown-pause and add-account signal.
     */
    public synchronized boolean rotateReviewerToNextAccount() {
        if (activePool == null || activePool.isEmpty()) return false;
        return activePool.advanceReviewer();
    }

    public synchronized QwenProfilePool.QwenAccount nextReviewerAccount() {
        if (activePool == null || activePool.isEmpty()) return null;
        java.util.List<QwenProfilePool.QwenAccount> all = activePool.accounts();
        int size = all.size();
        if (size < 3) return null;
        int cur = activePool.currentIndex();
        int base = activePool.reviewerIndex();
        if (base < 0 || base >= size) base = cur;
        for (int step = 1; step <= size; step++) {
            int idx = (base + step) % size;
            if (idx != cur) return all.get(idx);
        }
        return null;
    }

    /** Step 2.4.8: relaunch ONLY the reviewer instance on its rotated account; executor tab id unchanged. */
    public synchronized void relaunchReviewerOnCurrentProfile() throws IOException {
        if (!productionTopology) {
            throw new IOException("CdpBootstrap.relaunchReviewer: production topology required");
        }
        if (activePool == null) {
            throw new IOException("CdpBootstrap.relaunchReviewer: no active pool");
        }
        activePool.load();
        QwenProfilePool.QwenAccount revAcc = activePool.reviewerAccount();
        QwenProfilePool.QwenAccount execAcc = activePool.current();
        if (revAcc == null || execAcc == null) {
            throw new IOException("CdpBootstrap.relaunchReviewer: pool reviewer/current account is missing");
        }
        if (revAcc.nickname().equals(execAcc.nickname()) || revAcc.dirName().equals(execAcc.dirName())) {
            throw new IOException("CdpBootstrap.relaunchReviewer: reviewer and executor need different accounts");
        }
        Instance i = reviewerInstance;
        if (i == null || i.profilePath == null) {
            throw new IOException("CdpBootstrap.relaunchReviewer: reviewer instance is not prepared");
        }
        AppLogger.info("CdpBootstrap.relaunchReviewer: port=" + i.port + " oldProfile="
                + i.profilePath.getFileName() + " newProfile=" + revAcc.dirName());
        stopReviewerForRelaunch();
        i.profilePath = activePool.profileDir(revAcc);
        i.chromeAdopted = false;
        i.adoptedChromePid = 0L;
        config.setCdpReviewerTabId("");
        launchReviewerInstance();
    }

    public CdpQwen executor() {
        Instance i = exec();
        return i == null ? null : i.executor;
    }

    public CdpQwen reviewer() {
        Instance i = rev();
        return i == null ? null : i.reviewer;
    }

    public synchronized boolean isRunning() {
        return isInstanceRunning(exec());
    }

    private boolean isInstanceRunning(Instance i) {
        if (i == null || i.session == null) return false;
        if (!i.session.isConnected()) return false;
        if (i.chromeProcess == null) return true;
        return i.chromeProcess.isAlive();
    }

    public synchronized CdpTabInfo executorTabInfo() {
        Instance i = exec();
        return i == null ? null : i.executorTabInfo;
    }

    public synchronized CdpTabInfo reviewerTabInfo() {
        Instance i = rev();
        return i == null ? null : i.reviewerTabInfo;
    }

    private void ensureStarted(Instance i) throws IOException {
        if (i == null || i.session == null) throw new IOException("CdpBootstrap is not started; call start() first");
    }

    private static boolean isTestMode() {
        try {
            if (System.getProperty("surefire.test.class.path") != null) return true;
            String cp = System.getProperty("java.class.path", "");
            if (cp.contains("surefire")) return true;
            StackTraceElement[] st = Thread.currentThread().getStackTrace();
            for (StackTraceElement e : st) {
                if (e.getClassName().startsWith("org.junit.") || e.getClassName().startsWith("org.apache.maven.")) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private void acquireLock(Instance i) throws IOException {
        Path lockPath = Path.of("agent/cache/cdp-" + i.port + ".lock").toAbsolutePath().normalize();
        Files.createDirectories(lockPath.getParent());
        FileChannel ch = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock l = ch.tryLock();
        if (l == null) {
            String holder = "";
            try { holder = Files.readString(lockPath).trim(); } catch (Exception ignored) { }
            try { ch.close(); } catch (Exception ignored) { }
            throw new IOException("Another Deepthic instance holds " + lockPath + " (PID " + holder + "). Close it first.");
        }
        ch.truncate(0L);
        ch.write(java.nio.ByteBuffer.wrap((String.valueOf(ProcessHandle.current().pid())
                + System.lineSeparator()).getBytes(StandardCharsets.UTF_8)));
        ch.force(true);
        i.lockChannel = ch;
        i.lock = l;
    }

    private void releaseLock(Instance i) {
        if (i == null) return;
        try { if (i.lock != null) i.lock.release(); } catch (Exception ignored) { }
        try { if (i.lockChannel != null) i.lockChannel.close(); } catch (Exception ignored) { }
        try { Files.deleteIfExists(Path.of("agent/cache/cdp-" + i.port + ".lock")); } catch (Exception ignored) { }
        i.lock = null;
        i.lockChannel = null;
    }

    private void releaseLock() {
        releaseLock(executorInstance);
        releaseLock(reviewerInstance);
    }

    public static void killOrphan(int port) {
        try {
            Process p = new ProcessBuilder("cmd", "/c", "netstat -ano | findstr :" + port)
                    .redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append((char)10);
            }
            p.waitFor(5, TimeUnit.SECONDS);
            Set<Long> pids = new LinkedHashSet<>();
            for (String line : sb.toString().split("\\R")) {
                String t = line.trim();
                if (!t.contains("LISTENING")) continue;
                String[] parts = t.split("\\s+");
                if (parts.length < 5) continue;
                try { pids.add(Long.parseLong(parts[parts.length - 1])); } catch (NumberFormatException ignored) { }
            }
            for (Long pid : pids) {
                try { new ProcessBuilder("taskkill", "/F", "/T", "/PID", String.valueOf(pid))
                        .redirectErrorStream(true).start().waitFor(5, TimeUnit.SECONDS); } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
    }

    /**
     * Read-only pool identity seam for the terminal quota-exhaustion message (step 2.3R10.1).
     * Returns the pool nickname bound to the requested instance, or an empty string when the
     * pool is absent (single-instance compatibility constructor) or holds no account.
     */
    public String accountNickname(boolean reviewer) {
        if (activePool == null || activePool.isEmpty()) {
            return "";
        }
        QwenProfilePool.QwenAccount acc = reviewer ? activePool.reviewerAccount() : activePool.current();
        if (acc == null || acc.nickname() == null) {
            return "";
        }
        return acc.nickname();
    }

    /**
     * Step 2.4.3 (R2-A): generation accounting per (instance + account). The pool is the single
     * source of truth; every seam is a safe no-op when the pool is absent (compatibility topology).
     */
    public QwenProfilePool activePool() {
        return activePool;
    }

    /** Consumed generations of the requested instance account, or 0 when the pool is absent. */
    public int generations(boolean reviewer) {
        if (activePool == null || activePool.isEmpty()) return 0;
        QwenProfilePool.QwenAccount acc = reviewer ? activePool.reviewerAccount() : activePool.current();
        if (acc == null) return 0;
        return reviewer ? acc.reviewerGenerations() : acc.executorGenerations();
    }

    /**
     * Increment on a successful send or regeneration click, never on receive (D25, R2-B).
     * The key is resolved from the LIVE account because reconcileIdentity renames it (R2-A).
     * D59 (user-confirmed O1): closedAtMs is written when the counter of EITHER instance reaches
     * TOTAL_BUDGET (45), because the account quota is shared by all three model tiers of that account.
     * DECISION D73 restated at 45 [j15:S7-7.1-OPEN-20261221_195123, j13:S6-6.3.3-CLOSURE]:
     *   closedAtMs is written at 45 (and on tier-3 quota-banner alignment to 45).
     */
    public int recordGeneration(boolean reviewer) {
        if (activePool == null || activePool.isEmpty()) return 0;
        QwenProfilePool.QwenAccount acc = reviewer ? activePool.reviewerAccount() : activePool.current();
        if (acc == null) return 0;
        int current = reviewer ? acc.reviewerGenerations() : acc.executorGenerations();
        // DECISION D77 [j13:S6-6.3.2-R3-APPROVAL] - the counter had no upper bound, so a bypassed gate let
        //   it climb past the budget (S6-era C-run 2026-12-20/21: reviewer 31/32/33). Freeze at
        //   TOTAL_BUDGET: never lower a stale above-budget counter, never raise it; the D75 gate is the
        //   primary stop, this is defense-in-depth. Supersedes the S6 no-Java-edit wording (approval 2026-12-21).
        //   S7 restated at 45 [j15:S7-7.1-OPEN-20261221_195123, j13:S6-6.3.3-CLOSURE]: recordGeneration
        //   freezes the counter at 45; the S6-era measurements above are historical, superseded-by-S7.
        int next = current >= GenerationBudget.TOTAL_BUDGET ? current : current + 1;
        if (next != current) {
            if (reviewer) {
                activePool.setReviewerGenerations(acc.nickname(), next);
            } else {
                activePool.setExecutorGenerations(acc.nickname(), next);
            }
        }
        // DECISION D73 [j13:S6-6.3.2-R2-APPROVAL] - closure was written only at exactly the budget end
        //   and never on quota-banner alignment, so an account could stay exhausted with closedAtMs=0
        //   forever and block rotation (S6-era C-run 2026-12-20: reviewerGenerations=32, closedAtMs=0).
        //   S7 restated at 45 [j15:S7-7.1-OPEN-20261221_195123, j13:S6-6.3.3-CLOSURE]: closedAtMs is
        //   written at 45 and on alignment to 45; the S6-era measurement above is superseded-by-S7.
        if (next >= GenerationBudget.TOTAL_BUDGET && acc.closedAtMs() == 0L) {
            activePool.setClosedAt(acc.nickname(), System.currentTimeMillis());
            AppLogger.info("CdpBootstrap.recordGeneration: account " + acc.nickname()
                    + " closed at generation " + next + " reviewer=" + reviewer);
        }
        return next;
    }

    /**
     * R2-E banner alignment: raise the counter to the current tier end, never decrease it.
     * S7 [j15:S7-7.1-OPEN-20261221_195123, j13:S6-6.3.3-CLOSURE]: writes closedAtMs at 45 (D73).
     */
    public void alignPhase(boolean reviewer, int phaseEnd) {
        if (activePool == null || activePool.isEmpty()) return;
        QwenProfilePool.QwenAccount acc = reviewer ? activePool.reviewerAccount() : activePool.current();
        if (acc == null) return;
        int current = reviewer ? acc.reviewerGenerations() : acc.executorGenerations();
        int aligned = Math.max(current, phaseEnd);
        if (aligned == current) return;
        if (reviewer) {
            activePool.setReviewerGenerations(acc.nickname(), aligned);
        } else {
            activePool.setExecutorGenerations(acc.nickname(), aligned);
        }
        if (aligned >= GenerationBudget.TOTAL_BUDGET && acc.closedAtMs() == 0L) {
            activePool.setClosedAt(acc.nickname(), System.currentTimeMillis());
            AppLogger.info("CdpBootstrap.alignPhase: account " + acc.nickname() + " closed at alignment " + aligned);
        }
        AppLogger.info("CdpBootstrap.alignPhase: " + acc.nickname() + " reviewer=" + reviewer
                + " aligned " + current + " to " + aligned);
    }
}
