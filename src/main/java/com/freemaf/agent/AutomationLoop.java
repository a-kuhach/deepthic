
package com.freemaf.agent;



import com.freemaf.agent.winapi.WinApiService;
import com.freemaf.agent.cdp.AllModelsExhaustedException;

import javax.swing.SwingUtilities;

import java.io.IOException;

import java.io.File;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;

import java.nio.file.Path;

import java.util.ArrayList;

import java.util.List;



// DECISIONS D25 + D38 [j01], D50 [j02] and the 2.3R10 amendment govern this engine:
//   D25 + D38: the generation counter increments on SEND and on regeneration, never on receive.
    //   D50: the START/CONFIRM migration markers travel inside the single PS block, bounded to budget 45.
    //   All-models exhaustion (three tiers) is TERMINAL [j05:S2-2.3R10-AMEND-20261217_201622]; the named
    //   exception routes to the one-new-profile recovery and never loops edit-resend.
    //   S7 [j15:S7-7.1-OPEN-20261221_195123, j14:A14-DEFAULTS-ACCEPTED-20261221]: the per-account budget
    //   is 45 (three model tiers); this supersedes the closed-epic two-tier budget prose.
//   Pre-start cancels and service-stall retries are quota-neutral (planner rules R7 and R8 of the
//   S2 chunk-1 plan). The budget-aware wrap and the pending user message are preserved contracts.
//   The old 100-message engine stays frozen until the S5.4 config cleanup.
public final class AutomationLoop implements Runnable {
    static final int MAX_TOTAL = AgentConstants.PROMPT_SAFE_CAP_CHARS;



    private final ChatConsole chatConsole;

    private final ConsolePanel psConsolePanel;

    private final StatusMarker statusMarker;

    private final PromptQueue promptQueue;

    private final QwenSession qwenSession;

    private final PowerShellExecutor powerShellExecutor;

    private final Config config;

    private final com.freemaf.agent.cdp.CdpBootstrap cdpBootstrap;

    private volatile boolean executorContextRequired = true;

    private String activeReviewerRole = null;

    private String pendingReviewerRole = null;

    private volatile boolean paused = false;

    private final Object pauseMonitor = new Object();

    private volatile boolean awaitingMigrationConfirm = false;
    private volatile String migratingRole = null;
    private static final long MIGRATION_POLL_MS = 150L;
    private static final long MIGRATION_STATE_CAP_MS = 10000L;
    private volatile int lastWarnedGeneration = 0;
    private volatile int pendingWarningGeneration = 0;
    private volatile boolean warningPrependPending = false;
    private volatile Prompt lastUnservedPrompt = null;
    private volatile boolean awaitingNewProfile = false;
    private volatile String cooldownTargetNickname = "";
    private volatile long cooldownTargetClosedAtMs = 0L;
    // DECISION D72 [j13:S6-6.3.2-R2-APPROVAL] - remember which role caused the rotation pause so the
    //   add-account recovery can install the fresh account into the starving role slot.
    private volatile boolean rotationPauseReviewer = false;
    private volatile boolean pausedForCaptcha = false;
    private volatile String pendingPauseOutput = null;
    private volatile boolean terminating = false;
    private static final int MAX_CONSECUTIVE_DROP_RESUMES = 3;
    private volatile int consecutiveDropResumes = 0;
    private volatile java.util.function.Supplier<AutomationLoop> currentLoopSupplier = null;
    private final StatusMarker statusMarkerInternal;

    private volatile String lastObservedRole = "EXECUTOR";

    private static final java.util.Set<String> VALID_ROLES =

            java.util.Set.of("ANALYST", "PLANNER", "EXECUTOR", "JUDGE", "CODE_REVIEWER");

    // DECISION R-S15-1 [j25:S15-154-DIRECTIVE-R-S15-1] - user-directed fix outside the S15 plan: the
    //   bare-token verdict samples taught the agent to emit USER_MSG outside the fenced block.
    private static final String VERDICT_PLACEMENT_RULE =
            "Every verdict and every USER_MSG MUST be a Write-Output \"USER_MSG: ...\" line INSIDE the single fenced PowerShell block; never plain text outside it.";




    

    public record Deps(ChatConsole chatConsole, ConsolePanel psConsolePanel, StatusMarker statusMarker, PromptQueue promptQueue, QwenSession qwenSession, PowerShellExecutor powerShellExecutor, Config config, com.freemaf.agent.cdp.CdpBootstrap cdpBootstrap) {}

    public AutomationLoop(Deps deps) {
        ChatConsole chatConsole = deps.chatConsole();
        ConsolePanel psConsolePanel = deps.psConsolePanel();
        StatusMarker statusMarker = deps.statusMarker();
        PromptQueue promptQueue = deps.promptQueue();
        QwenSession qwenSession = deps.qwenSession();
        PowerShellExecutor powerShellExecutor = deps.powerShellExecutor();
        Config config = deps.config();
        com.freemaf.agent.cdp.CdpBootstrap cdpBootstrap = deps.cdpBootstrap();
        this.chatConsole = chatConsole;
        this.psConsolePanel = psConsolePanel;
        this.statusMarkerInternal = statusMarker;
        this.statusMarker = new StatusMarker() {
            @Override public void setState(StatusMarker.State state) {
                safeSetState(state);
            }
        };
        this.promptQueue = promptQueue;
        this.qwenSession = qwenSession;
        this.powerShellExecutor = powerShellExecutor;
        this.config = config;
        this.cdpBootstrap = cdpBootstrap;
    }



    public boolean isReviewerActive() {
        return activeReviewerRole != null;
    }

    /**

     * Fix-A (C1, N-60): role to be reused for resume-after-stop.

     * Returns activeReviewerRole when non-null; otherwise the last observed

     * role from a successful script response; EXECUTOR as final default.

     */

    public String getActiveRole() {

        if (activeReviewerRole != null) return activeReviewerRole;

        String v = lastObservedRole;

        return (v == null || v.isEmpty()) ? "EXECUTOR" : v;

    }



    public boolean isPaused() {


        return paused;

    }



    public void resumeFromPause() {

        if (!paused) {

            AppLogger.info("resumeFromPause: not paused, ignoring");

            return;

        }

        if (pausedForCaptcha) {
            clearCaptchaPause();
            Prompt unserved = lastUnservedPrompt;
            lastUnservedPrompt = null;
            if (unserved != null) {
                promptQueue.add(unserved);
            } else {
                promptQueue.add("Captcha resolved by the user. Continue the interrupted work from the last step.");
            }
            statusMarker.setState(StatusMarker.State.WORKING);
            synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
            AppLogger.info("resumeFromPause: captcha pause cleared, requeued=" + (unserved != null));
            return;
        }

        paused = false;
        rotationPauseReviewer = false;
        cooldownTargetNickname = "";
        cooldownTargetClosedAtMs = 0L;

        String role = activeReviewerRole != null ? activeReviewerRole : "EXECUTOR";

        String msg = formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator()
                + (activeReviewerRole != null
                        ? SystemInstructionProvider.getReviewerRules(activeReviewerRole)
                        : SystemInstructionProvider.getExecutorRules())
                + System.lineSeparator() + System.lineSeparator()
                + "### ROLE_TO_ACT: " + role + System.lineSeparator()
                + "Пользователь вернулся без ответа на твой вопрос (пустой ответ). Ты вправе переспросить или решить вопрос самостоятельно.";

        promptQueue.add(msg);

        statusMarker.setState(StatusMarker.State.WORKING);

        synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }

        AppLogger.info("resumeFromPause: queued resume for role=" + role);


    }

    public boolean isAwaitingNewProfile() {
        return awaitingNewProfile;
    }

    /** D72: true when the current rotation pause was caused by the REVIEWER instance budget. */
    public boolean isReviewerRotationPause() {
        return paused && rotationPauseReviewer;
    }

    /** S16 V-A: true when the current pause was caused by a captcha wall. */
    public boolean isPausedForCaptcha() {
        return paused && pausedForCaptcha;
    }

    public String cooldownTargetNickname() {
        if (!paused) return "";
        return cooldownTargetNickname;
    }

    public long cooldownRemainingMs() {
        if (!paused || cooldownTargetNickname.isEmpty()) return 0L;
        return AccountCooldown.remainingMs(cooldownTargetClosedAtMs, System.currentTimeMillis());
    }

    /**
     * Step 2.3R10.2: reset ALL migration state BEFORE the first prompt on a NEW executor profile,
     * so the frozen 100-message warning cannot leak into the new session. The last unserved prompt
     * is re-queued exactly once; the reviewer routing is untouched.
     */
    public void resetMigrationStateForNewProfile() {
        lastWarnedGeneration = 0;
        pendingWarningGeneration = 0;
        awaitingMigrationConfirm = false;
        migratingRole = null;
        warningPrependPending = false;
        executorContextRequired = true;
        qwenSession.setAwaitingMigrationConfirm(false);
        awaitingNewProfile = false;
        rotationPauseReviewer = false;
        Prompt unserved = lastUnservedPrompt;
        lastUnservedPrompt = null;
        if (unserved != null) {
            promptQueue.add(unserved);
        }
        paused = false;
        statusMarker.setState(StatusMarker.State.WORKING);
        synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
        AppLogger.info("AutomationLoop: migration state reset for the new profile; requeued="
                + (unserved != null));
        // DECISION D67 [j13:S6-6.3.2-DEVIATION] - after a rotation pause the CONFIRM prompt was already
        //   served, so lastUnservedPrompt is null: the loop woke into WORKING with an empty queue and
        //   blocked in take() forever, and the user message routed PENDING was never drained.
        //   Always leave a work item. Supersedes the S6 no-Java-edit wording (user approval 2026-12-20).
        if (unserved == null) {
            queueMigrationContinuation(null);
        }
    }

    /**
     * Shared migration continuation prompt: WIP/MEMORY context under the derived budget. Used by both
     * performSessionMigration and the new-profile recovery so the loop never wakes with an empty queue.
     */
    private void queueMigrationContinuation(String commitLog) {
        StringBuilder initC = new StringBuilder();
        if (commitLog != null && !commitLog.isBlank()) {
            initC.append("Result of the closing commit:").append(System.lineSeparator());
            initC.append(commitLog).append(System.lineSeparator()).append(System.lineSeparator());
        }
        initC.append("Continue the work from WIP.md and MEMORY.md. The context package follows below.")
                .append(System.lineSeparator()).append(System.lineSeparator());
        int initFixedLen = initC.length()
                + SystemInstructionProvider.getMinimalFormatRules().length()
                + SystemInstructionProvider.getExecutorRules().length()
                + formatFootnote(new ContextPackager().wipCharCount()).length()
                + promptHeadersLen() + 200;
        int initBudget = contextBudgetFor(initFixedLen, config.getContextPackMaxChars());
        initC.append(new ContextPackager().buildContext(initBudget));
        promptQueue.add(Prompt.user(initC.toString(), List.of()));
        AppLogger.info("AutomationLoop: migration continuation prompt queued");
    }

    /**
     * C6 fix A: a fresh run must not inherit the persisted 100-message counter or the migration
     * flags of a previous app session. Without this reset the frozen warning engine fires on a
     * brand-new profile with full quota and migrates inside the same account (defects 1 and 4).
     * The frozen counter engine itself is untouched; only its stale carry-over is cleared.
     */
    void resetMigrationStateForFreshRun() {
        lastWarnedGeneration = 0;
        pendingWarningGeneration = 0;
        awaitingMigrationConfirm = false;
        migratingRole = null;
        warningPrependPending = false;
        qwenSession.setAwaitingMigrationConfirm(false);
        AppLogger.info("AutomationLoop: fresh-run migration state reset (flags cleared, per-account quota preserved)");
    }

    public void resumeAfterUserInput() {
        if (!paused) return;
        paused = false;
        statusMarker.setState(StatusMarker.State.WORKING);
        synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
        AppLogger.info("resumeAfterUserInput: unpaused without extra prompt");
    }



    public void performSessionMigration(String commitLog) {
        
            try { cdpBootstrap.closeReviewer(); }
            catch (Exception cex) { AppLogger.warn("performSessionMigration(CDP): closeReviewer failed: " + cex.getMessage()); }
            QwenProfilePool.QwenAccount target = cdpBootstrap.nextExecutorAccount();
            if (target == null) {
                pauseForAccountRotation("no executor account distinct from the reviewer account");
                return;
            }
            if (!cooldownReady(target.closedAtMs())) {
                pauseForAccountRotation("next account is still cooling down: " + target.nickname(), target);
                return;
            }
            if (!cdpBootstrap.rotateExecutorToNextAccount()) {
                pauseForAccountRotation("executor position could not be rotated");
                return;
            }
            if (target.closedAtMs() > 0L) {
                cdpBootstrap.resetAccountQuota(target.nickname());
            }
            int maxRetries = 3;
            Exception last = null;
            for (int attempt = 1; attempt <= maxRetries; attempt++) {
                try {
                    cdpBootstrap.relaunchExecutorOnCurrentProfile();
                    cdpBootstrap.ensureExecutorTabFresh();
                    cdpBootstrap.activateExecutor();
                    last = null;
                    break;
                } catch (Exception cex) {
                    last = cex;
                    AppLogger.warn("performSessionMigration(CDP) attempt " + attempt + "/" + maxRetries + " failed: " + cex.getMessage());
                    if (attempt < maxRetries && !awaitExecutorTabState(false)) {
                        AppLogger.warn("performSessionMigration(CDP): executor tab did not close within the bounded poll");
                    }
                }
            }
            if (last != null) {
                AppLogger.warn("performSessionMigration(CDP) exhausted " + maxRetries + " attempts: " + last.getMessage());
                appendSystem("Session migration failed after " + maxRetries + " attempts: " + last.getMessage());
                statusMarker.setState(StatusMarker.State.PAUSED);
                return;
            }
            queueMigrationContinuation(commitLog);
            awaitingMigrationConfirm = false;
            migratingRole = null;
            lastWarnedGeneration = 0;
            pendingWarningGeneration = 0;
            warningPrependPending = false;
            executorContextRequired = true;
            return;
    }




    /**
     * Step 2.4.4 (R2-G): warnings precede the sends that become generations 43, 44 and 45 of the
     * ACTIVE instance account. The marker is per generation, so all three warnings can fire in one
     * session; delivery-only idempotency is kept through applyMigrationWarningDelivery.
     * DECISION D76 restated at 45 [j15:S7-7.1-OPEN-20261221_195123, j13:S6-6.3.3-CLOSURE]:
     *   warningFor returns FINAL only at exactly 45 and NONE above; the schedule is 43/44/45.
     */
    String injectMigrationWarningIfNeeded(String prompt) {
        warningPrependPending = false;
        pendingWarningGeneration = 0;
        if (awaitingMigrationConfirm) return prompt;
        if (cdpBootstrap == null) return prompt;
        int nextGeneration = nextGenerationNumber();
        GenerationBudget.Warning warning = GenerationBudget.warningFor(nextGeneration);
        if (warning == GenerationBudget.Warning.NONE) return prompt;
        if (lastWarnedGeneration >= nextGeneration) return prompt;
        String warn = migrationWarningText(warning);
        warningPrependPending = true;
        pendingWarningGeneration = nextGeneration;
        debug("injected migration warning (generation=" + nextGeneration
                + ", reviewer=" + (activeReviewerRole != null) + ")");
        return warn + System.lineSeparator() + System.lineSeparator() + prompt;
    }

    /** Generations consumed by the ACTIVE instance account plus one; 1 when the pool is absent. */
    int nextGenerationNumber() {
        return nextGenerationNumber(activeReviewerRole != null);
    }

    /** Generations consumed by the named instance account plus one; 1 when the pool is absent. */
    int nextGenerationNumber(boolean reviewer) {
        if (cdpBootstrap == null) return 1;
        return cdpBootstrap.generations(reviewer) + 1;
    }

    /**
     * DECLARED INTERIM (step 2.4.7): always-ready cooldown seam. Step 2.5.2 replaces this body with
     * AccountCooldown.ready(closedAtMs, now) so ONLY the next account is consulted (D18, R2-J).
     */
    boolean cooldownReady(long closedAtMs) {
        return AccountCooldown.ready(closedAtMs, System.currentTimeMillis());
    }

    /** Bounded state poll replacing the fixed 1000/2000/4000 ms migration backoff sleeps. */
    private boolean awaitExecutorTabState(boolean wantOpen) {
        long deadline = System.currentTimeMillis() + MIGRATION_STATE_CAP_MS;
        while (System.currentTimeMillis() < deadline) {
            if (cdpBootstrap.isExecutorTabOpen() == wantOpen) return true;
            try { Thread.sleep(MIGRATION_POLL_MS); }
            catch (InterruptedException ie) { Thread.currentThread().interrupt(); return false; }
        }
        return cdpBootstrap.isExecutorTabOpen() == wantOpen;
    }

    /**
     * D59 (O2): with only two accounts the reviewer occupies the only other account, so no distinct
     * executor target exists and the rotation resolves to the pause plus the add-account route.
     */
    void pauseForAccountRotation(String reason) {
        cooldownTargetNickname = "";
        cooldownTargetClosedAtMs = 0L;
        pauseForAccountRotation(reason, null);
    }

    void pauseForAccountRotation(String reason, QwenProfilePool.QwenAccount coolingTarget) {
        if (coolingTarget != null) {
            String nick = coolingTarget.nickname();
            cooldownTargetNickname = nick == null ? "" : nick;
            cooldownTargetClosedAtMs = coolingTarget.closedAtMs();
        }
        AppLogger.warn("AutomationLoop: account rotation paused: " + reason);
        String pauseRole = activeReviewerRole != null ? activeReviewerRole : "EXECUTOR";
        String cooling = cooldownTargetNickname.isEmpty() ? ""
                : " [cooling " + AccountCooldown.formatCountdown(AccountCooldown.remainingMs(
                        cooldownTargetClosedAtMs, System.currentTimeMillis())) + "]";
        chatConsole.appendSystem("Account rotation required: " + reason
                + " [role=" + pauseRole + "]" + cooling + ". Press Play to add one more Qwen account.");
        rotationPauseReviewer = activeReviewerRole != null;
        awaitingNewProfile = true;
        paused = true;
        statusMarker.setState(StatusMarker.State.PAUSED);
        synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
    }

    /**
     * D31 reviewer migration: closes ONLY the reviewer tab and instance, rotates the reviewer position,
     * reopens only the migrating role tab and queues the unfinished-review summary plus handoff.
     * The executor instance is untouched and receives nothing during this migration.
     */
    void performReviewerMigration(String role) {
        if (cdpBootstrap == null) {
            AppLogger.warn("reviewer migration requires the CDP topology; role=" + role);
            return;
        }
        QwenProfilePool.QwenAccount nextReviewer = cdpBootstrap.nextReviewerAccount();
        if (nextReviewer != null && !cooldownReady(nextReviewer.closedAtMs())) {
            pauseForAccountRotation("next account is still cooling down: " + nextReviewer.nickname(), nextReviewer);
            return;
        }
        if (!cdpBootstrap.rotateReviewerToNextAccount()) {
            pauseForAccountRotation("no reviewer account distinct from the executor account");
            return;
        }
        try {
            cdpBootstrap.relaunchReviewerOnCurrentProfile();
            cdpBootstrap.openReviewer();
            cdpBootstrap.activateReviewer();
        } catch (Exception e) {
            AppLogger.warn("reviewer migration failed: " + e.getMessage());
            appendSystem("Reviewer migration failed: " + e.getMessage());
            paused = true;
            statusMarker.setState(StatusMarker.State.PAUSED);
            synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
            return;
        }
        activeReviewerRole = role;
        pendingReviewerRole = null;
        awaitingMigrationConfirm = false;
        migratingRole = null;
        lastWarnedGeneration = 0;
        pendingWarningGeneration = 0;
        warningPrependPending = false;
        promptQueue.add(reviewerHandoffPayload(role));
    }

    /** D31 payload: unfinished-review summary plus handoff, ASCII English, with the context package. */
    String reviewerHandoffPayload(String role) {
        StringBuilder sb = new StringBuilder();
        sb.append(SystemInstructionProvider.getMinimalFormatRules()).append(System.lineSeparator()).append(System.lineSeparator());
        sb.append(SystemInstructionProvider.getReviewerRules(role)).append(System.lineSeparator()).append(System.lineSeparator());
        sb.append("### ROLE_TO_ACT: ").append(role).append(System.lineSeparator());
        sb.append("REVIEWER SESSION MIGRATION: the previous reviewer account reached its budget.").append(System.lineSeparator());
        sb.append("UNFINISHED REVIEW SUMMARY: the review was interrupted before a verdict was issued;").append(System.lineSeparator());
        sb.append("no verdict from the previous session is valid.").append(System.lineSeparator());
        sb.append("HANDOFF: restart the review from the current project state. Read agent/project/WIP.md").append(System.lineSeparator());
        sb.append("and agent/project/PLAN.md, then re-evaluate the work and issue your verdict.")
                .append(System.lineSeparator()).append(System.lineSeparator());
        String handoffFootnote = formatFootnote(new ContextPackager().wipCharCount());
        int handoffFixedLen = sb.length()
                + handoffFootnote.length()
                + promptHeadersLen() + 200;
        int handoffBudget = contextBudgetFor(handoffFixedLen, config.getContextPackMaxChars());
        sb.append(new ContextPackager().buildContext(handoffBudget));
        sb.append(System.lineSeparator()).append(System.lineSeparator()).append(handoffFootnote);
        return sb.toString();
    }

    /**
     * D26 and TASK section 3: a dropped session resumes in place when MORE than ten generations remain
     * and migrates immediately at ten or fewer. The boundary itself lives in GenerationBudget.
     */
    void handleDroppedSession(String reason) {
        int remaining = GenerationBudget.remaining(nextGenerationNumber() - 1);
        AppLogger.warn("AutomationLoop: session dropped, remaining=" + remaining + ": " + reason);
        if (GenerationBudget.resumeInPlaceAllowed(remaining)) {
            try {
                if (cdpBootstrap != null && !cdpBootstrap.isRunning()) {
                    cdpBootstrap.relaunchExecutorOnCurrentProfile();
                }
                if (cdpBootstrap != null) cdpBootstrap.ensureExecutorTabFresh();
            } catch (Exception e) {
                AppLogger.warn("AutomationLoop: executor recovery failed after drop: " + e.getMessage());
                chatConsole.appendSystem("Session dropped; executor relaunch failed: " + e.getMessage() + ". Pausing - press Play to retry.");
                paused = true;
                statusMarker.setState(StatusMarker.State.PAUSED);
                synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
                return;
            }
            consecutiveDropResumes++;
            if (consecutiveDropResumes > MAX_CONSECUTIVE_DROP_RESUMES) {
                chatConsole.appendSystem("Session dropped " + consecutiveDropResumes + " times in a row without a successful generation; pausing. Press Play to retry.");
                paused = true;
                statusMarker.setState(StatusMarker.State.PAUSED);
                synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
                return;
            }
            chatConsole.appendSystem("Session dropped; resuming in place (" + remaining + " generations remain).");
            executorContextRequired = false;
            promptQueue.addDirect(droppedSessionResumePrompt());
            statusMarker.setState(StatusMarker.State.WORKING);
            return;
        }
        chatConsole.appendSystem("Session dropped with " + remaining + " generations left; migrating now.");
        performSessionMigration(null);
    }

    /** Structural drop probe: the active role tab is gone, or the probe cannot reach the session. */
    boolean isSessionDropped() {
        if (cdpBootstrap == null) return false;
        try {
            return activeReviewerRole != null ? !cdpBootstrap.isReviewerTabOpen() : !cdpBootstrap.isExecutorTabOpen();
        } catch (Exception e) {
            return true;
        }
    }

    /** S15 R-S14-2: a delivered response proves the session is alive; clear the consecutive-drop streak. */
    void noteSuccessfulGeneration() {
        consecutiveDropResumes = 0;
    }

    String droppedSessionResumePrompt() {
        String role = activeReviewerRole != null ? activeReviewerRole : "EXECUTOR";
        StringBuilder sb = new StringBuilder();
        sb.append(formatFootnote(new ContextPackager().wipCharCount())).append(System.lineSeparator()).append(System.lineSeparator());
        sb.append("### ROLE_TO_ACT: ").append(role).append(System.lineSeparator());
        sb.append("The previous session was dropped before an answer arrived.").append(System.lineSeparator());
        sb.append("Repeat your last action in ONE fenced PowerShell block. Do not restart the task.");
        return sb.toString();
    }

    /** The three ASCII warning texts of the 43 / 44 / 45 schedule (D7, D43, D48; S7 budget 45). */
    static String migrationWarningText(GenerationBudget.Warning warning) {
        if (warning == GenerationBudget.Warning.THREE_LEFT) {
            return "MIGRATION WARNING: 3 generations remain on this account."
                    + " Prepare WIP.md now and plan the session handoff.";
        }
        if (warning == GenerationBudget.Warning.TWO_LEFT) {
            return "MIGRATION WARNING: 2 generations remain on this account."
                    + " Finish the current work and update WIP.md and MEMORY.md.";
        }
        return "MIGRATION WARNING: this is the LAST generation on this account."
                + " Your next message MUST be the final migration result.";
    }







    void recognizeMigrationStart(List<MarkerEvent> events, String responseRole) {
        boolean startEvent = events.stream().anyMatch(ev -> ev.type() == MarkerType.AGENT_SESSION_MIGRATE_START);
        if (!startEvent) return;
        if ("EXECUTOR".equals(responseRole) || "JUDGE".equals(responseRole) || "CODE_REVIEWER".equals(responseRole)) {
            awaitingMigrationConfirm = true;
            migratingRole = responseRole;
            debug("AGENT_SESSION_MIGRATE_START recognized for role [" + responseRole + "], awaiting CONFIRM");
        } else {
            AppLogger.warn("AGENT_SESSION_MIGRATE_START from non-migrating role [" + responseRole + "], ignored");
        }
    }

    void reRequestMigrationConfirm(String reason) {
        if (GenerationBudget.forceCloseRequired(nextGenerationNumber() - 1)) {
            debug("awaiting CONFIRM: generation budget exhausted (" + reason + "), force-closing");
            awaitingMigrationConfirm = false;
            migratingRole = null;
            forceCloseActiveSession("CONFIRM exchange reached the generation budget: " + reason);
            return;
        }
        debug("awaitingMigrationConfirm: " + reason + ", re-requesting");
        StringBuilder nag = new StringBuilder();
        String nagRole = migratingRole == null ? "EXECUTOR" : migratingRole;
        String preamble = formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator() + "### ROLE_TO_ACT: " + nagRole;
        nag.append(preamble).append(System.lineSeparator());
        nag.append("You are in the session-migration CONFIRM wait state.").append(System.lineSeparator());
        nag.append("Reply with exactly ONE fenced PowerShell block containing exactly one line:").append(System.lineSeparator());
        nag.append("Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: <short text>\"").append(System.lineSeparator());
        nag.append("Nothing before or after the block. No USER_MSG and no AGENT_PAUSE.").append(System.lineSeparator());
        nag.append("Without a fenced block the answer cannot be copied and is rejected.").append(System.lineSeparator());
        promptQueue.addDirect(nag.toString());
    }




    /**
     * AUD-54 delivery-only idempotency, re-derived for the 43/44/45 schedule: the marker advances
     * ONLY when the turn that actually prepended a warning was delivered. A throw skips this call,
     * leaving the marker unchanged so the next iteration re-prepends the same warning.
     */
    void applyMigrationWarningDelivery(boolean success) {
        if (success && warningPrependPending) {
            lastWarnedGeneration = pendingWarningGeneration;
        }
    }



    boolean isAwaitingMigrationConfirm() { return awaitingMigrationConfirm; }
    String migratingRole() { return migratingRole; }




    boolean isWarningInjected() { return lastWarnedGeneration > 0; }

    /**
     * Step 2.4.4 (R2-G, D43, D48): a format-invalid response inside the ban zone is answered with
     * exactly ONE rejection-plus-reminder prompt, which consumes a generation on its next send.
     * At the budget end the session is routed to the force-close seam instead of sending again.
     */
    void handleMigrationZoneRejected(MigrationZoneRejectedException mz) {
        boolean reviewer = activeReviewerRole != null;
        int used = 0;
        if (cdpBootstrap != null) used = cdpBootstrap.generations(reviewer);
        AppLogger.warn("AutomationLoop: migration-zone rejection at generation " + used
                + " reviewer=" + reviewer + ": " + mz.getMessage());
        if (GenerationBudget.forceCloseRequired(used)) {
            forceCloseActiveSession("generation budget exhausted after an invalid response");
            return;
        }
        StringBuilder rejection = new StringBuilder();
        rejection.append("Your last response was REJECTED for a format-rule violation.")
                .append(System.lineSeparator());
        rejection.append("Regeneration is forbidden in the migration zone; send a NEW corrected message.")
                .append(System.lineSeparator());
        rejection.append(migrationWarningText(GenerationBudget.warningFor(used + 1)));
        rejection.append(System.lineSeparator()).append(System.lineSeparator())
                .append(formatFootnote(new ContextPackager().wipCharCount()));
        promptQueue.addDirect(rejection.toString());
    }

    /**
     * Routing point required by step 2.4.4. DECLARED INTERIM: step 2.4.8 replaces this body with the
     * real force-close plus a new session carrying WIP and MEMORY context. Until then the run pauses.
     */
    void forceCloseActiveSession(String reason) {
        String role = activeReviewerRole != null ? activeReviewerRole : "EXECUTOR";
        int used = nextGenerationNumber() - 1;
        // DECISION D74 [j13:S6-6.3.2-R2-APPROVAL] - the force-close and rotation texts named neither the
        //   role nor the counter, so a reviewer-side budget stop read as an executor stop and the cooling
        //   candidate nickname looked like an active account (C-run 2026-12-20).
        String ctx = " [role=" + role + ", generations=" + used + "/" + GenerationBudget.TOTAL_BUDGET + "]";
        AppLogger.warn("AutomationLoop: force-close required: " + reason + ctx);
        chatConsole.appendSystem("Session force-close required: " + reason + ctx);
        awaitingMigrationConfirm = false;
        migratingRole = null;
        lastWarnedGeneration = 0;
        pendingWarningGeneration = 0;
        warningPrependPending = false;
        if (activeReviewerRole != null) {
            performReviewerMigration(activeReviewerRole);
            return;
        }
        performSessionMigration(null);
    }

    // DECISION D68 [j13:S6-6.3.2-DEVIATION] - the generation hard deadline had no pre-send gate:
    //   force-close was reachable only from the CONFIRM nag, the migration-zone rejection and the
    //   CONFIRM branch, so normal answers kept sending past the budget (S6-era measurements at the
    //   old two-tier budget: generations 31 and 32).
    //   Supersedes the S6 no-Java-edit wording (user approval 2026-12-20).
    // DECISION D75 [j13:S6-6.3.2-R3-APPROVAL] - the D68 gate read the counter of the PREVIOUS
    //   activeReviewerRole, but the sending instance is chosen later by the pendingReviewerRole
    //   switch, so an executor-to-reviewer turn checked the executor budget and let an exhausted
    //   reviewer send past the budget (S6-era C-run 2026-12-21: reviewer generations 31/32/33).
    //   The gate now reads the counter of the instance that WILL send and promotes the pending role
    //   before dispatch so the force-close targets the reviewer. Supersedes the S6 no-Java-edit
    //   wording (approval 2026-12-21).
    // S7 RESTATEMENT [j15:S7-7.1-OPEN-20261221_195123, j13:S6-6.3.3-CLOSURE,
    //   j14:A14-DEFAULTS-ACCEPTED-20261221]: the budget is 45 (three tiers). D68: this pre-send gate
    //   blocks generation 46 and above. D75: it evaluates the counter of the instance that WILL send
    //   against 45. The S6-era measurements above are historical and superseded-by-S7.
    /** Returns true when the budget is exhausted and the caller must skip this send. */
    boolean forceCloseIfBudgetExhausted() {
        boolean reviewerSend = activeReviewerRole != null || pendingReviewerRole != null;
        if (!GenerationBudget.forceCloseRequired(nextGenerationNumber(reviewerSend) - 1)) return false;
        if (pendingReviewerRole != null) {
            activeReviewerRole = pendingReviewerRole;
            pendingReviewerRole = null;
        }
        AppLogger.warn("AutomationLoop: generation budget exhausted before send; force-closing");
        forceCloseActiveSession("generation budget exhausted before send");
        return true;
    }

    // DECISION S16-VA [j26:S16-STEP2-VA-20261226_041811] - V-A (user approved): the captcha flag is read via the
    //   public CdpQwen accessors on cdpBootstrap.executor()/reviewer() (role-aware, D75 pattern)
    //   and cleared inside resumeFromPause; supersedes S16 plan 16.2(a)/(c) wording (no new
    //   CdpBootstrap delegate, no MainFrame edit; frozen set and 7-file staged set preserved).
    /** Returns true when a captcha wall was detected and the caller must skip this send. */
    boolean pauseIfCaptchaWallDetected() {
        boolean reviewerSend = activeReviewerRole != null || pendingReviewerRole != null;
        com.freemaf.agent.cdp.CdpQwen sender = reviewerSend ? cdpBootstrap.reviewer() : cdpBootstrap.executor();
        if (sender == null || !sender.isCaptchaWallDetected()) return false;
        pausedForCaptcha = true;
        paused = true;
        statusMarker.setState(StatusMarker.State.PAUSED);
        chatConsole.appendSystem("CAPTCHA WALL DETECTED: The site requires manual captcha resolution. Please solve the captcha in the visible Chrome window, then press Play to resume.");
        synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
        AppLogger.warn("AutomationLoop: captcha wall detected before send; pausing for manual resolution");
        return true;
    }

    /** Clears the captcha pause and the detection flags so the next send can proceed (S16 V-A). */
    public void clearCaptchaPause() {
        pausedForCaptcha = false;
        paused = false;
        com.freemaf.agent.cdp.CdpQwen ex = cdpBootstrap.executor();
        if (ex != null) ex.clearCaptchaWallFlag();
        com.freemaf.agent.cdp.CdpQwen rv = cdpBootstrap.reviewer();
        if (rv != null) rv.clearCaptchaWallFlag();
    }

    boolean isWarningPrependPending() { return warningPrependPending; }



    private void debug(String line) {

        AppLogger.info(line);

        if (config.getBoolean("debug.show_in_chat", true)) {

            SwingUtilities.invokeLater(() -> chatConsole.appendDebug(line));

        }

    }



    public void resetExecutorContext() {

        this.executorContextRequired = true;

        AppLogger.info("AutomationLoop: executorContextRequired reset to true");

    }



    private void deleteDeliveryScript() {

        try {

            boolean deleted = Files.deleteIfExists(Path.of("script.ps1"));

            if (deleted) AppLogger.info("script.ps1 deleted after execution");

        } catch (IOException e) {

            AppLogger.warn("Failed to delete script.ps1: " + e.getMessage());

        }

    }



    private void closeReviewerIfOpen() throws InterruptedException {
        cdpBootstrap.closeReviewer();
    }



    private void switchToExecutor() throws InterruptedException {
        cdpBootstrap.closeReviewer();
        cdpBootstrap.activateExecutor();
    }



    private void openReviewerWindow(String role) throws Exception {
        cdpBootstrap.closeReviewer();
        cdpBootstrap.openReviewer();
        cdpBootstrap.activateReviewer();
        activeReviewerRole = role;
        debug("opened reviewer via CDP role=" + role);
    }

    /**
     * Terminal all-models-exhausted handling (step 2.3R10.1), extracted as a package-private
     * seam so the pause contract is unit-testable without driving the whole run loop. Sets
     * PAUSED, names the exhausted account and the one-profile login route, re-queues nothing.
     * S7 [j15:S7-7.1-OPEN-20261221_195123]: the terminal covers all three tiers (Qwen4-Max,
     * Qwen3.8-Max, Qwen3.8-Omni-Flash); a tier-3 banner is terminal with no edit-resend.
     */
    void handleAllModelsExhausted(AllModelsExhaustedException ame) {
        awaitingNewProfile = true;
        AppLogger.warn("CDP all models exhausted: " + ame.getMessage());
        paused = true;
        statusMarker.setState(StatusMarker.State.PAUSED);
        String nick = ame.nickname();
        String who = nick.isEmpty() ? "current account" : "account " + nick;
        chatConsole.appendSystem("All Qwen models exhausted on " + who + ": " + ame.getMessage());
        chatConsole.appendSystem("Add one new Qwen account (one-profile login) to continue; "
                + "no further messages are sent until then.");
    }




    @Override

    public void run() {

        // C6 fix A: clear the stale persisted counter and migration flags before the first prompt.
        resetMigrationStateForFreshRun();

        while (!EmergencyStop.isStopped() && !terminating) {

            synchronized (pauseMonitor) {

                while (paused && !EmergencyStop.isStopped() && !terminating) {

                    try {

                        pauseMonitor.wait(500L);

                    } catch (InterruptedException e) {

                        Thread.currentThread().interrupt();

                        return;

                    }

                }

            }

            if (EmergencyStop.isStopped()) return;



            Prompt incoming;

            try {

                incoming = promptQueue.take();

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                return;

            }



            String prompt = incoming.text();
            lastUnservedPrompt = incoming;

            List<File> incomingFiles = incoming.files();

            String savedPause = pendingPauseOutput;
            if (savedPause != null && !savedPause.isBlank()) {
                AppLogger.info("prepending paused-script output (" + savedPause.length() + " chars) to the next prompt");
                prompt = savedPause + System.lineSeparator() + System.lineSeparator() + prompt;
                pendingPauseOutput = null;
            }



            if (forceCloseIfBudgetExhausted()) {
                continue;
            }

            if (pauseIfCaptchaWallDetected()) {
                continue;
            }

            try {

                statusMarker.setState(StatusMarker.State.WORKING);



                if (pendingReviewerRole != null) {
                    String newRole = pendingReviewerRole;
                    openReviewerWindow(newRole);
                    activeReviewerRole = newRole;
                    pendingReviewerRole = null;
                    prompt = SystemInstructionProvider.getMinimalFormatRules()
                            + System.lineSeparator() + System.lineSeparator()
                            + SystemInstructionProvider.getReviewerRules(newRole)
                            + System.lineSeparator() + System.lineSeparator() + prompt;
                } else if (activeReviewerRole == null) {

                    switchToExecutor();

                }



                if (incoming.userInitiated()) {

                    StringBuilder wrapped = new StringBuilder();
                    String __footnote = formatFootnote(new ContextPackager().wipCharCount());

                    if (activeReviewerRole == null && executorContextRequired) {

                        // S2.5.x-fix7 (N-120): budget-aware wrapping. Reserve space for user

                        // message + format reminder BEFORE ContextPackager; otherwise the

                        // resulting prompt exceeds CdpQwen.SAFE_CAP and loses the task tail.

                        String __minRules = SystemInstructionProvider.getMinimalFormatRules();

                        String __execRules = SystemInstructionProvider.getExecutorRules();

                        String __fmtRem = __footnote;

                        String __sep = System.lineSeparator();

                        int __maxTotal = MAX_TOTAL;

                        int __headersLen = promptHeadersLen();

                        int __fixedLen = __minRules.length() + __execRules.length() + prompt.length() + __fmtRem.length() + __headersLen + 200;

                        int __configuredCap = config.getContextPackMaxChars();

                        int __contextBudget = contextBudgetFor(__fixedLen, __configuredCap);

                        if (__contextBudget != __configuredCap) {

                            AppLogger.warn("wrapped user prompt: context capped from " + __configuredCap + " to " + __contextBudget + " (fixed=" + __fixedLen + ", maxTotal=" + __maxTotal + ")");

                        }

                        wrapped.append(SystemInstructionProvider.getMinimalFormatRules());
                        wrapped.append(System.lineSeparator()).append(System.lineSeparator());
                        wrapped.append(SystemInstructionProvider.getExecutorRules());

                        wrapped.append(System.lineSeparator()).append(System.lineSeparator())

                                .append("### CONTEXT").append(System.lineSeparator());

                        wrapped.append(new ContextPackager().buildContext(__contextBudget));

                        wrapped.append(System.lineSeparator()).append(System.lineSeparator());

                                                executorContextRequired = false;

                    }

                    wrapped.append(prompt);

                    wrapped.append(System.lineSeparator()).append(System.lineSeparator())

                            .append(__footnote);

                    prompt = wrapped.toString();

                    debug("wrapped user prompt (files=" + incoming.files().size() + ")");

                }




                prompt = injectMigrationWarningIfNeeded(prompt);
                qwenSession.setAwaitingMigrationConfirm(awaitingMigrationConfirm);
                qwenSession.setUseReviewer(activeReviewerRole != null);
                qwenSession.setNextGenerationNumber(nextGenerationNumber());
                qwenSession.setRegenerationForbidden(
                        !GenerationBudget.regenerationAllowed(nextGenerationNumber()));
                AgentResponse response = qwenSession.getValidResponse(prompt, incomingFiles);
                applyMigrationWarningDelivery(true);
                lastUnservedPrompt = null;
                noteSuccessfulGeneration();

                String responseRole = response.role();

                debug("response role=[" + responseRole + "] type=" + response.type());



                if (response.type() == AgentResponse.Type.USER_CHAT
                        && "AGENT_SESSION_MIGRATE_CONFIRM_ACK".equals(response.content())) {
                    if (!awaitingMigrationConfirm) {
                        debug("ignoring AGENT_SESSION_MIGRATE_CONFIRM without preceding START");
                        continue;
                    }
                    debug("AGENT_SESSION_MIGRATE_CONFIRM accepted, performing migration");
                    awaitingMigrationConfirm = false;
                    migratingRole = null;
                    performSessionMigration(null);
                    continue;
                }

                if (response.type() == AgentResponse.Type.USER_CHAT) {

                    chatConsole.appendAgent("[" + responseRole + "] " + response.content());

                    statusMarker.setState(StatusMarker.State.PAUSED);

                    continue;

                }



                String psScript = response.content();
                AppLogger.info("AutomationLoop: saving script.ps1, length=" + psScript.length());


                // Fix-B (C2): validate ROLE marker BEFORE executing the script.

                // An invalid marker is a loud format failure, not a silent fall-through.

                String rawRole = extractRawRoleMarker(psScript);

                String expectedRole = activeReviewerRole != null

                        ? activeReviewerRole

                        : (lastObservedRole == null || lastObservedRole.isEmpty() ? "EXECUTOR" : lastObservedRole);

                if (rawRole != null && !rawRole.isEmpty() && !VALID_ROLES.contains(rawRole)) {

                    AppLogger.warn("role-marker rejected: observed=[" + rawRole + "] not in " + VALID_ROLES

                            + "; script NOT executed; re-requesting");

                    StringBuilder corr = new StringBuilder();

                    corr.append("### ROLE_TO_ACT: ").append(expectedRole).append(System.lineSeparator());

                    corr.append("Your previous response contained an invalid ROLE marker: ").append(rawRole).append(System.lineSeparator());

                    corr.append("The first line of the PS-block MUST be: Write-Output \"ROLE: <X>\" (in double quotes) ")

                            .append("where <X> is one of: ANALYST, PLANNER, EXECUTOR, JUDGE, CODE_REVIEWER.").append(System.lineSeparator());

                    corr.append("Expected role for this turn: ").append(expectedRole).append(".").append(System.lineSeparator());

                    corr.append("Nothing before the block and nothing after. The previous script was NOT executed.").append(System.lineSeparator());

                    corr.append(System.lineSeparator()).append(formatFootnote(new ContextPackager().wipCharCount()));
                    promptQueue.addDirect(corr.toString());

                    continue;

                }

                if (rawRole != null && !rawRole.isEmpty()) {

                    responseRole = rawRole;

                    lastObservedRole = rawRole;

                    AppLogger.info("AutomationLoop: pre-exec role marker accepted: " + rawRole);

                }


                try {

                    ScriptSaver.save(psScript);
                    AppLogger.info("AutomationLoop: script.ps1 saved");

                } catch (IOException e) {

                    chatConsole.appendSystem("Failed to save script.ps1 - " + e.getMessage());

                    promptQueue.addDirect(buildDiagnostic("Could not save script.ps1: " + e.getMessage()));

                    continue;

                }



                psConsolePanel.append("[run] script.ps1");

                ExecutionResult result;

                try {

                    AppLogger.info("AutomationLoop: executing script.ps1");
                    result = powerShellExecutor.execute(Path.of("script.ps1"),

                            line -> {

                String __strip = line.stripLeading();

                if (!__strip.startsWith("USER_MSG:")) {

                    SwingUtilities.invokeLater(() -> psConsolePanel.append(line));

                }

            });

                } catch (IOException e) {

                    deleteDeliveryScript();

                    chatConsole.appendSystem("Failed to run script.ps1 - " + e.getMessage());

                    promptQueue.addDirect(buildDiagnostic("Could not execute script.ps1: " + e.getMessage()));

                    continue;

                }



                deleteDeliveryScript();
                AppLogger.info("AutomationLoop: script.ps1 executed, exit=" + result.exitCode());

                if (EmergencyStop.isStopped()) {

                    debug("EmergencyStop detected after script execution; skipping further processing");

                    statusMarker.setState(StatusMarker.State.STOPPED);

                    return;

                }



                ExecutionResult filteredResult = new ExecutionResult(

                        stripUserMsgLines(result.stdout()),

                        result.stderr(),

                        result.exitCode(),

                        result.isTimedOut(),

                        result.getElapsedSeconds());

                List<MarkerEvent> events = MarkerParser.parse(result.stdout());

                String scriptRole = MarkerProcessor.extractRole(events);

                if (!scriptRole.isEmpty()) { responseRole = scriptRole; lastObservedRole = scriptRole; }

                debug("effective role=[" + responseRole + "]");



                // === awaitingMigrationConfirm takes absolute precedence ===
                if (awaitingMigrationConfirm) {
                    boolean confirmEvent2 = events.stream().anyMatch(ev -> ev.type() == MarkerType.AGENT_SESSION_MIGRATE_CONFIRM);
                    if (confirmEvent2) {
                        debug("AGENT_SESSION_MIGRATE_CONFIRM recognized in script output, performing migration");
                        awaitingMigrationConfirm = false;
                        migratingRole = null;
                        lastWarnedGeneration = 0;
                        pendingWarningGeneration = 0;
                        performSessionMigration(null);
                        continue;
                    }
                    reRequestMigrationConfirm("response has no CONFIRM");
                    continue;
                }
                MarkerProcessResult mp = MarkerProcessor.process(new MarkerProcessor.Inputs(events, chatConsole, statusMarker));

                recognizeMigrationStart(events, responseRole);

                boolean confirmEvent = events.stream().anyMatch(ev -> ev.type() == MarkerType.AGENT_SESSION_MIGRATE_CONFIRM);
                if (confirmEvent && (awaitingMigrationConfirm || GenerationBudget.forceCloseRequired(nextGenerationNumber() - 1))) {
                    debug("AGENT_SESSION_MIGRATE_CONFIRM recognized in script output, performing migration");
                    lastWarnedGeneration = 0;
                    pendingWarningGeneration = 0;
                    awaitingMigrationConfirm = false;
                    migratingRole = null;
                    performSessionMigration(null);
                    continue;
                }



                boolean analystDone = "ANALYST".equals(responseRole)

                        && mp == MarkerProcessResult.HALT

                        && events.stream().anyMatch(ev -> ev.type() == MarkerType.AGENT_DONE);



                if (analystDone) {
                    if (tryConsumePendingOverMarker(new PendingOverMarker(responseRole, "AGENT_DONE", "You requested AGENT_DONE before this message arrived. Work was NOT stopped (analysis continues) in order to deliver the message."))) { continue; }
                    statusMarker.setState(StatusMarker.State.WORKING);

                    StringBuilder plp = new StringBuilder();
                    plp.append(formatFootnote(new ContextPackager().wipCharCount())).append(System.lineSeparator()).append(System.lineSeparator());

                    plp.append("### ROLE_TO_ACT: PLANNER").append(System.lineSeparator());

                    plp.append("ANALYST завершил анализ, окружение подготовлено.").append(System.lineSeparator());

                    plp.append("Первая строка ответа: [PLANNER]. Первая строка PS-блока: Write-Output \"ROLE: PLANNER\" в кавычках.").append(System.lineSeparator());

                    plp.append("Draft the plan in agent/project/PLAN.md via a PS script, step by step.").append(System.lineSeparator());

                    plp.append("Не используй AGENT_PAUSE. В конце — Write-Output \"USER_MSG: READY_FOR_PLAN_REVIEW\".").append(System.lineSeparator());

                    promptQueue.add(plp.toString());

                    debug("routed ANALYST(AGENT_DONE) -> PLANNER");

                    continue;

                }

                if ("ANALYST".equals(responseRole)
                        && mp != MarkerProcessResult.HALT
                        && mp != MarkerProcessResult.PAUSE) {
                    StringBuilder anp = new StringBuilder();
                                        anp.append(formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator() + "### ROLE_TO_ACT: ANALYST").append(System.lineSeparator());
                    anp.append("Твой ответ не содержал ни AGENT_DONE, ни AGENT_PAUSE.").append(System.lineSeparator());
                    anp.append("Определись:").append(System.lineSeparator());
                    anp.append("- Если анализ завершён, отправь: Write-Output \"AGENT_DONE: <итог>\".").append(System.lineSeparator());
                    anp.append("- Если нужен ответ пользователя, отправь: Write-Output \"USER_MSG: <вопрос>\" затем Write-Output \"AGENT_PAUSE: ожидание ответа\".").append(System.lineSeparator());
                    anp.append("Не продолжай работу без одного из этих маркеров.").append(System.lineSeparator());
                    promptQueue.add(anp.toString());
                    debug("routed ANALYST(no DONE/PAUSE) -> self with instruction");
                    continue;
                }


                                if (mp == MarkerProcessResult.HALT) {
                    if (tryConsumePendingOverMarker(new PendingOverMarker(responseRole, "AGENT_STOP", "You requested AGENT_STOP before this message arrived. Work was NOT stopped in order to deliver the message."))) { continue; }
                    try { switchToExecutor(); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    return;
                }



                String userMsgs = joinUserMsgs(events);

                int outputLimit = config.getInt("ps.output.limit_chars", AgentConstants.PS_OUTPUT_LIMIT_CHARS);

                boolean outputTooLarge = outputTooLarge(filteredResult, outputLimit);

                String scriptLog;

                if (outputTooLarge) {

                    int soLen = nullSafe(filteredResult.stdout()).length();
                    int seLen = nullSafe(filteredResult.stderr()).length();
                    appendSystem("PS output exceeded limit " + outputLimit + " chars (stdout="
                            + soLen + ", stderr=" + seLen + ", combined=" + (soLen + seLen)
                            + "); notifying agent, log suppressed.");

                    scriptLog = buildOutputLimitWarning(filteredResult, outputLimit);

                } else {

                    scriptLog = LogReporter.build(filteredResult);

                }

                scriptLog = formatFollowUp(filteredResult, scriptLog);



                                if (mp == MarkerProcessResult.PAUSE) {
                    if (tryConsumePendingOverMarker(new PendingOverMarker(responseRole, "AGENT_PAUSE", "You requested AGENT_PAUSE before this message arrived. Work was NOT paused in order to deliver the message."))) { continue; }
                    String filteredPause = filterPauseOutput(scriptLog);
                    if (filteredPause != null && !filteredPause.isBlank()) {
                        pendingPauseOutput = filteredPause;
                        AppLogger.info("AGENT_PAUSE: saved filtered script output (" + filteredPause.length() + " chars) for next prompt");
                    }
                    appendSystem("Agent paused: " + pauseMessage(events));
                    paused = true;
                    statusMarker.setState(StatusMarker.State.PAUSED);
                    synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
                    debug("honoring AGENT_PAUSE for role " + responseRole + " (unconditional)");
                    continue;
                }



                if ("PLANNER".equals(responseRole)) {

                    String planContent = readFileOrEmpty("agent/project/PLAN.md");

                    if (!planSubmitted(userMsgs)) {

                        AppLogger.warn("PLANNER without READY_FOR_PLAN_REVIEW; re-requesting as EXECUTOR");

                        StringBuilder retry = new StringBuilder();

                        retry.append(formatFootnote(new ContextPackager().wipCharCount())).append(System.lineSeparator()).append(System.lineSeparator());

                        retry.append("### ROLE_TO_ACT: EXECUTOR").append(System.lineSeparator());

                        retry.append("Ты указал роль PLANNER, но не отправил USER_MSG: READY_FOR_PLAN_REVIEW.").append(System.lineSeparator());

                        retry.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                        retry.append("Если план был изменён — отправь снова с токеном USER_MSG: READY_FOR_PLAN_REVIEW.").append(System.lineSeparator());

                        retry.append("Если план не изменён — приступай к его исполнению как EXECUTOR.").append(System.lineSeparator());

                        retry.append("Первая строка ответа: [EXECUTOR]. Первая строка PS-блока: Write-Output \"ROLE: EXECUTOR\" в кавычках.").append(System.lineSeparator());

                        retry.append(System.lineSeparator());

                        retry.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                        promptQueue.addDirect(retry.toString());

                        continue;

                    }

                    StringBuilder jp = new StringBuilder();

                    jp.append("### ROLE_TO_ACT: JUDGE").append(System.lineSeparator());

                    jp.append("PLANNER закончил. Проверь план.").append(System.lineSeparator());

                    jp.append("Первая строка ответа: [JUDGE]. Первая строка PS-блока: Write-Output ROLE: JUDGE в кавычках.").append(System.lineSeparator());

                    jp.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                    jp.append("В USER_MSG выведи либо PLAN_APPROVED, либо PLAN_REJECTED: причина.").append(System.lineSeparator());

                    jp.append(planSection(planContent));

                    promptQueue.add(jp.toString());

                    pendingReviewerRole = "JUDGE";

                    debug("routed PLANNER -> JUDGE(plan), pendingReviewerRole=JUDGE");

                    continue;

                }



                if ("JUDGE".equals(responseRole)) {

                    boolean hasPlanVerdict = userMsgs.contains("PLAN_APPROVED") || userMsgs.contains("PLAN_REJECTED");

                    boolean hasResultVerdict = userMsgs.contains("RESULT_APPROVED") || userMsgs.contains("RESULT_REJECTED");

                    if (!hasPlanVerdict && !hasResultVerdict) {

                        StringBuilder cont = new StringBuilder();

                        cont.append(formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator() + "### ROLE_TO_ACT: JUDGE").append(System.lineSeparator());

                        cont.append("Продолжи проверку. Ниже — вывод твоего предыдущего PS-скрипта.").append(System.lineSeparator());

                        cont.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                        cont.append("Если нужно — сгенерируй следующий PS-скрипт. Когда закончишь, вынеси вердикт в USER_MSG строго с токеном PLAN_APPROVED/PLAN_REJECTED/RESULT_APPROVED/RESULT_REJECTED.").append(System.lineSeparator());

                        cont.append(System.lineSeparator());

                        cont.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                        promptQueue.add(cont.toString());

                        debug("JUDGE exploration round, keeping reviewer window");

                        continue;

                    }

                    activeReviewerRole = null;

                    String verdictTag = hasPlanVerdict ? "JUDGE_VERDICT_PLAN" : "JUDGE_VERDICT_RESULT";

                    StringBuilder ep = new StringBuilder();
                    ep.append(formatFootnote(new ContextPackager().wipCharCount())).append(System.lineSeparator()).append(System.lineSeparator());

                    ep.append("### ROLE_TO_ACT: EXECUTOR").append(System.lineSeparator());

                    ep.append("### ").append(verdictTag).append(System.lineSeparator());

                    ep.append(userMsgs).append(System.lineSeparator()).append(System.lineSeparator());

                    ep.append("Ты — EXECUTOR. Первая строка ответа: [EXECUTOR]. Первая строка PS-блока: Write-Output ROLE: EXECUTOR в кавычках.").append(System.lineSeparator());

                    ep.append("Действуй по вердикту:").append(System.lineSeparator());

                    ep.append("- PLAN_REJECTED: rewrite the plan in agent/project/PLAN.md, then Write-Output \"USER_MSG: READY_FOR_PLAN_REVIEW\" inside the same fenced PS block.").append(System.lineSeparator());

                    ep.append("- PLAN_APPROVED: приступай к выполнению плана.").append(System.lineSeparator());

                    ep.append("- RESULT_REJECTED: исправь ошибки, запусти сборку, затем USER_MSG: READY_FOR_RESULT_REVIEW.").append(System.lineSeparator());

                    ep.append("- RESULT_APPROVED: Write-Output \"USER_MSG: READY_FOR_CODE_REVIEW\" inside the same fenced PS block.").append(System.lineSeparator());
                    ep.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());

                    ep.append(System.lineSeparator());

                    ep.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                    promptQueue.add(ep.toString());

                    lastObservedRole = "EXECUTOR";

                    debug("routed JUDGE -> EXECUTOR (" + verdictTag + ")");

                    continue;

                }



                if ("CODE_REVIEWER".equals(responseRole)) {

                    boolean hasCodeVerdict = userMsgs.contains("CODE_APPROVED") || userMsgs.contains("CODE_REJECTED");

                    if (!hasCodeVerdict) {

                        StringBuilder cont = new StringBuilder();

                        cont.append(formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator() + "### ROLE_TO_ACT: CODE_REVIEWER").append(System.lineSeparator());

                        cont.append("Продолжи проверку. Ниже — вывод твоего предыдущего PS-скрипта.").append(System.lineSeparator());

                        cont.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                        cont.append("Если нужно — сгенерируй следующий PS-скрипт. Когда закончишь, вынеси вердикт в USER_MSG строго с токеном CODE_APPROVED/CODE_REJECTED.").append(System.lineSeparator());

                        cont.append(System.lineSeparator());

                        cont.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                        promptQueue.add(cont.toString());

                        debug("CODE_REVIEWER exploration round, keeping reviewer window");

                        continue;

                    }

                    activeReviewerRole = null;

                    StringBuilder ep = new StringBuilder();
                    ep.append(formatFootnote(new ContextPackager().wipCharCount())).append(System.lineSeparator()).append(System.lineSeparator());

                    ep.append("### ROLE_TO_ACT: EXECUTOR").append(System.lineSeparator());

                    ep.append("### CODE_REVIEW_VERDICT").append(System.lineSeparator());

                    ep.append(userMsgs).append(System.lineSeparator()).append(System.lineSeparator());

                    ep.append("Ты — EXECUTOR. Первая строка ответа: [EXECUTOR]. Первая строка PS-блока: Write-Output ROLE: EXECUTOR в кавычках.").append(System.lineSeparator());

                    ep.append("Действуй по вердикту:").append(System.lineSeparator());

                    ep.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                    ep.append("- CODE_REJECTED: исправь и снова USER_MSG: READY_FOR_CODE_REVIEW.").append(System.lineSeparator());

                    ep.append("- CODE_APPROVED: задай пользователю вопрос о приёмке и коммите:").append(System.lineSeparator());

                    ep.append("  Write-Output USER_MSG: Работа готова. Принимаете? Разрешаете коммит изменений в git?").append(System.lineSeparator());

                    ep.append("  Write-Output AGENT_PAUSE: ожидание решения пользователя о приёмке и коммите.").append(System.lineSeparator());

                    ep.append(System.lineSeparator());

                    ep.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                    promptQueue.add(ep.toString());

                    lastObservedRole = "EXECUTOR";

                    debug("routed CODE_REVIEWER -> EXECUTOR");

                    continue;

                }



                if ("EXECUTOR".equals(responseRole)) {

                    if (userMsgs.contains("READY_FOR_RESULT_REVIEW")) {

                        StringBuilder jp = new StringBuilder();

                        jp.append("### ROLE_TO_ACT: JUDGE").append(System.lineSeparator());

                        jp.append("EXECUTOR завершил этап. Проверь результат.").append(System.lineSeparator());

                        jp.append("Первая строка ответа: [JUDGE]. Первая строка PS-блока: Write-Output ROLE: JUDGE в кавычках.").append(System.lineSeparator());

                        jp.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                        jp.append("В USER_MSG выведи либо RESULT_APPROVED, либо RESULT_REJECTED: причина.").append(System.lineSeparator());

                        jp.append("If you need PLAN.md, WIP.md or a file list for verification, generate a PS script with Get-Content -Raw -Encoding UTF8 and read them yourself in the next iteration. Do not reply \"I cannot see the content\" - generate a PS script.").append(System.lineSeparator());

                        jp.append(System.lineSeparator());

                        jp.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                        promptQueue.add(jp.toString());

                        pendingReviewerRole = "JUDGE";

                        debug("routed EXECUTOR(READY_FOR_RESULT_REVIEW) -> JUDGE(result), pendingReviewerRole=JUDGE");

                        continue;

                    }

                    if (userMsgs.contains("READY_FOR_CODE_REVIEW")) {

                        StringBuilder cp = new StringBuilder();

                        cp.append("### ROLE_TO_ACT: CODE_REVIEWER").append(System.lineSeparator());

                        cp.append("Проведи код-ревью. Опирайся на git-diff, а не на слова исполнителя.").append(System.lineSeparator());

                        cp.append("Первая строка ответа: [CODE_REVIEWER]. Первая строка PS-блока: Write-Output ROLE: CODE_REVIEWER в кавычках.").append(System.lineSeparator());

                        cp.append("Проверяй ТОЛЬКО файлы проекта пользователя. script.ps1 — временный контейнер доставки, приложение удаляет его сразу после выполнения; НИКОГДА не упоминай его в ревью, не открывай, не ищи в git status.").append(System.lineSeparator());

                        cp.append("Если репозиторий инициализирован: git log --oneline, git status --short, git diff HEAD.").append(System.lineSeparator());

                        cp.append("Если нет — читай ключевые файлы исходников через Get-Content -Raw -Encoding UTF8 и оценивай код как написанный с нуля.").append(System.lineSeparator());

                        cp.append("Если для оценки нужно прочитать дополнительные файлы — сгенерируй PS-скрипт с Get-Content. Не отвечай \"не вижу контента\".").append(System.lineSeparator());

                        cp.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                        cp.append("В USER_MSG выведи либо CODE_APPROVED, либо CODE_REJECTED: причина.").append(System.lineSeparator());

                        cp.append(System.lineSeparator());

                        cp.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                        promptQueue.add(cp.toString());

                        pendingReviewerRole = "CODE_REVIEWER";

                        debug("routed EXECUTOR(READY_FOR_CODE_REVIEW) -> CODE_REVIEWER, pendingReviewerRole=CODE_REVIEWER");

                        continue;

                    }

                    if (userMsgs.contains("READY_FOR_PLAN_REVIEW")) {

                        String planContent = readFileOrEmpty("agent/project/PLAN.md");

                        StringBuilder jp = new StringBuilder();

                        jp.append("### ROLE_TO_ACT: JUDGE").append(System.lineSeparator());

                        jp.append("PLANNER закончил. Проверь план.").append(System.lineSeparator());

                        jp.append("Первая строка ответа: [JUDGE]. Первая строка PS-блока: Write-Output ROLE: JUDGE в кавычках.").append(System.lineSeparator());

                        jp.append(VERDICT_PLACEMENT_RULE).append(System.lineSeparator());
                        jp.append("В USER_MSG выведи либо PLAN_APPROVED, либо PLAN_REJECTED: причина.").append(System.lineSeparator());

                        jp.append(planSection(planContent));

                        promptQueue.add(jp.toString());

                        pendingReviewerRole = "JUDGE";

                        debug("routed EXECUTOR(READY_FOR_PLAN_REVIEW) -> JUDGE(plan), pendingReviewerRole=JUDGE");

                        continue;

                    }

                }




                
                // Fix-B / C3: empty role with no active reviewer -> loud re-request, not fall-through.

                if ((responseRole == null || responseRole.isEmpty()) && activeReviewerRole == null) {

                    AppLogger.warn("empty role marker with no active reviewer; re-requesting with expected role=" + expectedRole);

                    StringBuilder retryNoRev = new StringBuilder();

                    retryNoRev.append(formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator() + "### ROLE_TO_ACT: ").append(expectedRole).append(System.lineSeparator());

                    retryNoRev.append("Your previous response did not contain a ROLE marker on the first line of the PS-block.")

                            .append(System.lineSeparator());

                    retryNoRev.append("Reply with ONE fenced PowerShell block. The FIRST line inside the block MUST be: ")

                            .append("Write-Output \"ROLE: ").append(expectedRole).append("\" (in double quotes).").append(System.lineSeparator());

                    retryNoRev.append("Nothing before the block and nothing after.").append(System.lineSeparator());

                    promptQueue.addDirect(retryNoRev.toString());

                    continue;

                }



                // FIX8c: role-less response while a reviewer is active. This is a


                // reviewer whose ROLE marker was absent (truncated or model ignored).

                // Do NOT fall through to EXECUTOR; retry in the reviewer window

                // with a hard reminder so the reviewer can finish its verdict.

                if ((responseRole == null || responseRole.isEmpty()) && activeReviewerRole != null) {

                    debug("empty role from reviewer [" + activeReviewerRole + "], retrying in reviewer window");

                    StringBuilder retry = new StringBuilder();

                    retry.append(formatFootnote(new ContextPackager().wipCharCount()) + System.lineSeparator() + System.lineSeparator() + "### ROLE_TO_ACT: ").append(activeReviewerRole).append(System.lineSeparator());

                    retry.append("Твой предыдущий ответ не содержал строку-маркер ROLE на первой строке PS-блока, поэтому роль не определена.")

                            .append(System.lineSeparator());

                    retry.append("Повтори ответ одной строкой fenced PowerShell. Первая строка внутри блока ОБЯЗАТЕЛЬНО: Write-Output \"ROLE: ")

                            .append(activeReviewerRole).append("\" (in double quotes).").append(System.lineSeparator());

                    retry.append("If you are issuing a verdict, add Write-Output \"USER_MSG: <PLAN_APPROVED|PLAN_REJECTED|RESULT_APPROVED|RESULT_REJECTED|CODE_APPROVED|CODE_REJECTED>: <reason>\".")

                            .append(System.lineSeparator());

                    retry.append("No interactive commands (Set without parameters, Read-Host, etc.). Nothing before or after the block.").append(System.lineSeparator());

                    retry.append(System.lineSeparator());

                    retry.append("### EXECUTION_LOG").append(System.lineSeparator()).append(scriptLog);

                    promptQueue.addDirect(retry.toString());

                    continue;

                }


                String followUp = PromptBuilder.buildFollowUp(

                        formatFootnote(new ContextPackager().wipCharCount()), scriptLog);

                if (awaitingMigrationConfirm) {
                    followUp = followUp + System.lineSeparator() + System.lineSeparator()
                            + "After checking the log, send exactly ONE fenced PowerShell block with exactly one line inside: "
                            + "Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: <short text>\". Nothing before or after the block. "
                            + "No USER_MSG and no AGENT_PAUSE. Without a fenced block the answer cannot be copied and is rejected.";
                }
                promptQueue.add(followUp);

                debug("routed " + responseRole + " -> EXECUTOR");



                } catch (AllModelsExhaustedException ame) {
                    handleAllModelsExhausted(ame);
                    continue;
                } catch (MigrationZoneRejectedException mz) {
                    handleMigrationZoneRejected(mz);
                    continue;
            } catch (IllegalStateException e) {
                // DECISION S16-5FIX [j26:S16-STEP5-FIX-20261226_071139] - route the in-flight captcha wall detection to the
                //   captcha pause seam. The IllegalStateException is thrown by CdpQwen.waitForResponse when
                //   the NET-DIAG handler sets captchaWallDetected during an in-flight generation; the
                //   pre-send gate alone cannot catch this case because the wall arrives after send.
                if (e.getMessage() != null && e.getMessage().startsWith("CAPTCHA_WALL_DETECTED")) {
                    pauseIfCaptchaWallDetected();
                    continue;
                }
                if (terminating) {
                    AppLogger.info("AutomationLoop: terminating, ignoring IllegalStateException: " + e.getMessage());
                    return;
                }
                if (EmergencyStop.isStopped()) {
                    statusMarker.setState(StatusMarker.State.STOPPED);
                    return;
                }
                if (awaitingMigrationConfirm) {
                    reRequestMigrationConfirm("getValidResponse failed: " + e.getMessage());
                    continue;
                }
                if (isSessionDropped()) {
                    handleDroppedSession(e.getMessage());
                    continue;
                }
                chatConsole.appendSystem("Agent paused: " + e.getMessage());
                paused = true; // Fix-C (C4): keep internal paused flag consistent with UI
                statusMarker.setState(StatusMarker.State.PAUSED);
                synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
                continue;

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                return;

            } catch (Exception e) {
                if (terminating) {
                    AppLogger.info("AutomationLoop: terminating, ignoring Exception: " + e.getMessage());
                    return;
                }
                chatConsole.appendSystem("Error - " + e.getMessage() + System.lineSeparator()
                        + "Pipeline stopped. Press Play to restart with a fresh session.");

                paused = false; // Fix-C (C4): never leave status=STOPPED with paused=true

                statusMarker.setState(StatusMarker.State.STOPPED);

                return;

            }

        }

    }




    /**

     * Fix-B (C2, N-61/N-63): best-effort role-marker extraction from the raw

     * PS-script text BEFORE execution. Returns the marker value (uppercased)

     * or null if no ROLE marker is present in the first 15 non-empty lines.

     * Accepted forms: ROLE: X / Write-Output "ROLE: X" / Write-Output 'ROLE: X'.

     */

    static boolean planSubmitted(String userMsgs) {

        if (userMsgs == null) return false;

        return userMsgs.contains("READY_FOR_PLAN_REVIEW") || userMsgs.contains("План сохран");

    }


    public record PendingOverMarker(String responseRole, String triggerName, String explanation) {}

    private boolean tryConsumePendingOverMarker(PendingOverMarker req) {
        String responseRole = req.responseRole();
        String triggerName = req.triggerName();
        String explanation = req.explanation();
        if (!promptQueue.hasPendingUserDuringWorking()) return false;
        PromptQueue.PendingUser pending = promptQueue.drainPendingUser();
        if (pending == null || pending.text().isBlank()) return false;
        String role = (responseRole == null || responseRole.isEmpty())
                ? (activeReviewerRole != null ? activeReviewerRole : "EXECUTOR")
                : responseRole;
        StringBuilder sb = new StringBuilder();
        sb.append(pending.text()).append(System.lineSeparator()).append(System.lineSeparator());
        sb.append("Сообщение выше передал пользователь. ").append(explanation);
        sb.append(System.lineSeparator()).append(System.lineSeparator());
        sb.append("После ответа на это сообщение ты можешь снова запросить ").append(triggerName).append(" при необходимости.");
        sb.append(System.lineSeparator()).append(System.lineSeparator());
        sb.append("### ROLE_TO_ACT: ").append(role).append(System.lineSeparator());
        sb.append("Первая строка ответа: [").append(role).append("]. Первая строка PS-блока: Write-Output \"ROLE: ").append(role).append("\" в кавычках.");
        sb.append(System.lineSeparator()).append(System.lineSeparator());
        sb.append(formatFootnote(new ContextPackager().wipCharCount()));
        promptQueue.addDirect(new Prompt(sb.toString(), pending.files(), false));
        AppLogger.info("AutomationLoop: " + triggerName + " overridden by pending user message; role=" + role + ", pendingLen=" + pending.text().length() + ", files=" + pending.files().size());
        return true;
    }

    void safeSetState(StatusMarker.State state) {
        java.util.function.Supplier<AutomationLoop> s = this.currentLoopSupplier;
        if (s != null) {
            AutomationLoop active = s.get();
            if (active != this) {
                AppLogger.debug("AutomationLoop.safeSetState(" + state + ") ignored: loop not current");
                return;
            }
        }
        statusMarkerInternal.setState(state);
    }

    public void setCurrentLoopSupplier(java.util.function.Supplier<AutomationLoop> supplier) {
        this.currentLoopSupplier = supplier;
    }

    public void markTerminating() {
        this.terminating = true;
        synchronized (pauseMonitor) { pauseMonitor.notifyAll(); }
    }

    boolean isTerminating() { return terminating; }

    private static String extractRawRoleMarker(String psScript) {

        if (psScript == null || psScript.isEmpty()) return null;

        String[] lines = psScript.split("\\R", 16);

        java.util.regex.Pattern p = java.util.regex.Pattern.compile(

                "(?i)^(?:Write-Output\\s+)?[\"'`]?\\s*ROLE\\s*:\\s*\\[?([A-Za-z_]+)\\]?[\"'`]?[\\s;]*$");

        for (String raw : lines) {

            if (raw == null) continue;

            String t = raw.strip();

            if (t.isEmpty()) continue;

            java.util.regex.Matcher m = p.matcher(t);

            if (m.matches()) return m.group(1).toUpperCase();

        }

        return null;

    }



    static String stripUserMsgLines(String stdout) {

        // v0.3.156 (N-124): USER_MSG is Chat-only. Strip from PS-console stream and from

        // scriptLog sent back to the agent (not useful as agent context).

        if (stdout == null) return null;

        StringBuilder sb = new StringBuilder();

        boolean first = true;

        for (String line : stdout.split("\\R", -1)) {

            String t = line.stripLeading();

            if (t.startsWith("USER_MSG:")) continue;

            if (!first) sb.append(System.lineSeparator());

            first = false;

            sb.append(line);

        }

        return sb.toString();

    }

    private static String filterPauseOutput(String log) {

        if (log == null || log.isBlank()) return null;
        StringBuilder sb = new StringBuilder();
        for (String line : log.split("\\R")) {
            String t = line.stripLeading();
                        // v0.3.156 (N-124): USER_MSG is Chat-only; strip from scriptLog AND from pendingPauseOutput.
            if (t.startsWith("USER_MSG:") || t.startsWith("AGENT_PAUSE:")
                    || t.startsWith("AGENT_STOP:") || t.startsWith("AGENT_DONE:")) {
                continue;
            }
            if (sb.length() > 0) sb.append(System.lineSeparator());
            sb.append(line);
        }
        String out = sb.toString().strip();
        return out.isEmpty() ? null : out;
    }

    private static String pauseMessage(List<MarkerEvent> events) {

        for (MarkerEvent e : events) {

            if (e.type() == MarkerType.AGENT_PAUSE) return e.message();

        }

        return "";

    }



    private static String joinUserMsgs(List<MarkerEvent> events) {

        StringBuilder sb = new StringBuilder();

        for (MarkerEvent e : events) {

            if (e.type() == MarkerType.USER_MSG) {

                if (sb.length() > 0) sb.append(" | ");

                sb.append(e.message());

            }

        }

        return sb.toString();

    }



    private String readFileOrEmpty(String path) {

        try {

            return Files.readString(Path.of(path), StandardCharsets.UTF_8);

        } catch (IOException e) {

            AppLogger.warn("readFileOrEmpty failed for " + path + ": " + e.getMessage());

            return "(файл не найден: " + path + ")";

        }

    }



    private void appendSystem(String line) {

        SwingUtilities.invokeLater(() -> chatConsole.appendSystem(line));

    }



    static String buildOutputLimitWarning(ExecutionResult r, int limit) {
        int so = r.stdout() == null ? 0 : r.stdout().length();
        int se = r.stderr() == null ? 0 : r.stderr().length();
        int combined = so + se;
        String sep = System.lineSeparator();
        return "### EXECUTION_OUTPUT_LIMIT_EXCEEDED" + sep
                + "stdout=" + so + " chars, stderr=" + se + " chars, combined=" + combined + " chars, limit=" + limit + " chars." + sep
                + "The log is suppressed and not silently cut. Split the output request into stages or verify the query." + sep
                + "- Do not request the contents of whole folders." + sep
                + "- Measure file size in CHARACTERS before reading, e.g. [System.IO.File]::ReadAllText($p).Length. Get-ChildItem Length reports bytes, not characters." + sep
                + "- The send window is " + AgentConstants.PROMPT_SAFE_CAP_CHARS + " chars; split your reads to stay within it." + sep
                + "- Under the A runtime the agent owns agent/ and must read and write agent/project/WIP.md (index), agent/project/wip/ (journals), agent/project/MEMORY.md with agent/project/memory/ dependents, and agent/project/PLAN.md." + sep;
    }



    private static String buildDiagnostic(String reason) {

        return "### EXECUTION_ERROR" + System.lineSeparator() + reason + System.lineSeparator()

                + "### EXIT_CODE" + System.lineSeparator() + "-1" + System.lineSeparator()
                + formatFootnote(new ContextPackager().wipCharCount());

    }



    private static final long FOLLOWUP_WARN_THRESHOLD_SECONDS = 1200L;

    private static final long FOLLOWUP_TIMEOUT_SECONDS = 1800L;



    static String formatFollowUp(ExecutionResult result, String log) {

        if (result.isTimedOut()) {

            return "Скрипт остановлен по лимиту 30 минут. Ниже лог выполнения до момента остановки:"

                    + System.lineSeparator() + log;

        }

        long elapsed = result.getElapsedSeconds();

        if (elapsed >= FOLLOWUP_WARN_THRESHOLD_SECONDS && elapsed <= FOLLOWUP_TIMEOUT_SECONDS) {

            return log + System.lineSeparator()

                    + "Напоминание: время выполнения одного скрипта не должно превышать 30 минут. Затратные задачи дробите на этапы.";

        }

        return log;

    }


    private static String formatFootnote(int wipChars) {
        return SystemInstructionProvider.getFormatReminder() + System.lineSeparator()
                + PromptBuilder.wipSizeIndicator(wipChars);
    }

    static String planSection(String planContent) {
        String sep = System.lineSeparator();
        if (planContent != null && !planContent.isBlank()) {
            return "PLAN.md is included below in this same prompt. Use it directly. If you need other files, generate a PS script with Get-Content -Raw -Encoding UTF8 and read them. Do not reply \"I cannot see the content\"." + sep
                    + sep
                    + "### PLAN.md" + sep
                    + planContent;
        } else {
            return "PLAN.md is not available in this prompt. If you need PLAN.md, WIP.md or a file list for verification, generate a PS script with Get-Content -Raw -Encoding UTF8 and read them yourself in the next iteration. Do not reply \"I cannot see the content\" - generate a PS script." + sep;
        }
    }

    static int contextBudgetFor(int fixedLen, int configuredCap) {
        if (fixedLen + configuredCap <= MAX_TOTAL) {
            return configuredCap;
        }
        return Math.max(500, MAX_TOTAL - fixedLen);
    }

    static int promptHeadersLen() {
        String sep = System.lineSeparator();
        return ("### SYSTEM_INSTRUCTION" + sep + sep + "### CONTEXT" + sep + sep + "### USER_MESSAGE" + sep + sep).length();
    }

    static boolean outputTooLarge(ExecutionResult r, int limit) {
        return nullSafe(r.stdout()).length() + nullSafe(r.stderr()).length() > limit;
    }

    private static String nullSafe(String s) { return s == null ? "" : s; }

}

