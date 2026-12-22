
package com.freemaf.agent;



import com.freemaf.agent.cdp.CdpBootstrap;

import com.freemaf.agent.cdp.CdpQwen;
import com.freemaf.agent.cdp.CdpAttachException;
import com.freemaf.agent.cdp.QuotaExceededException;
import com.freemaf.agent.cdp.AllModelsExhaustedException;
import com.freemaf.agent.cdp.QwenSelectors;
import com.freemaf.agent.GenerationBudget;



import java.io.File;



import java.util.List;



import java.util.function.Consumer;



public final class QwenSession {



    private final Config config;



    private volatile Consumer<String> debugSink;



    private volatile boolean awaitingMigrationConfirm = false;



    private volatile CdpBootstrap cdpBootstrap;
    private volatile boolean useReviewer = false;
    private volatile boolean regenerationForbidden = false;
    private volatile int nextGenerationNumber = 1;
    // DECISION D29 + D30 [j01], R2-F [j06:S2-CHUNK2-PLAN-ISSUED-20261218] and S7 [j15:S7-7.1-OPEN]:
    //   exactly THREE scheduled model selections per account session - at open (tier 1), before
    //   generation 16 (tier 2) and before generation 31 (tier 3). A quota-driven switch consumes
    //   the corresponding slot. No per-generation re-check.
    private volatile boolean tier2SlotConsumed = false;
    private volatile boolean tier3SlotConsumed = false;
    private volatile long lastSendTimeMs = 0L;
    private volatile SpeedMode speedMode = SpeedMode.INSTANT;



    /** CDP-only constructor (S5.3.1, legacy shims removed at 5.3.4). */
    public QwenSession(Config config, CdpBootstrap cdpBootstrap) {
        this.config = config;
        this.cdpBootstrap = cdpBootstrap;
    }



    public void setSpeedMode(SpeedMode mode) { this.speedMode = mode; }



    public void setDebugSink(Consumer<String> sink) { this.debugSink = sink; }



    public void setAwaitingMigrationConfirm(boolean flag) { this.awaitingMigrationConfirm = flag; }
    public void setUseReviewer(boolean flag) { this.useReviewer = flag; }
    public void setRegenerationForbidden(boolean flag) { this.regenerationForbidden = flag; }
    /**
     * Step 2.4.5 (R2-F): the loop passes the number of the generation this send will become.
     * A value of 1 means a NEW account session, so the scheduled model slot is released again.
     */
    public void setNextGenerationNumber(int value) {
        this.nextGenerationNumber = value;
        if (value <= 1) { this.tier2SlotConsumed = false; this.tier3SlotConsumed = false; }
    }

    /** S7 [j15:S7-7.1-OPEN]: map the currently selected model to its tier number (1, 2 or 3). */
    private static int modelTier(String model) {
        if (QwenSelectors.MODEL_NAME_QWEN4_MAX.equals(model)) return 1;
        if (QwenSelectors.MODEL_NAME_QWEN38_MAX.equals(model)) return 2;
        if (QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH.equals(model)) return 3;
        return 0;
    }

    /**
     * Step 2.4.3 / R2-E / S7 three-tier [j15:S7-7.1-OPEN]: the phase end for a quota banner.
     * The model actually in use is authoritative because the site quota can be exhausted below
     * the framework counter (R5). An unreadable model falls back to the counter phase.
     * GenerationBudget guarantees the value never decreases.
     */
    private int quotaPhaseEnd(String model, int counter) {
        int tier = modelTier(model);
        if (tier == 1) return GenerationBudget.PHASE_BUDGET;
        if (tier == 2) return 2 * GenerationBudget.PHASE_BUDGET;
        if (tier == 3) return GenerationBudget.TOTAL_BUDGET;
        return GenerationBudget.alignToPhaseEnd(counter);
    }



    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }

    private void debug(String line) {



        AppLogger.info(line);



        Consumer<String> sink = debugSink;



        if (sink != null) sink.accept(line);



    }



    
    private void applySpeedModeDelay() {
        SpeedMode mode = this.speedMode;
        if (mode == null) { return; }
        if (mode != SpeedMode.INSTANT) {
            long elapsedLog = lastSendTimeMs == 0 ? -1L : (System.currentTimeMillis() - lastSendTimeMs);
            AppLogger.info("SPEED-DIAG: mode=" + mode.name() + " elapsed=" + elapsedLog + "ms min=" + mode.getMinMs() + " max=" + mode.getMaxMs());
        }
        long delay = mode.getRandomMs();
        if (delay <= 0) {
            lastSendTimeMs = System.currentTimeMillis();
            return;
        }
        long now = System.currentTimeMillis();
        if (lastSendTimeMs > 0) {
            long elapsed = now - lastSendTimeMs;
            if (elapsed < delay) {
                long sleepMs = delay - elapsed;
                AppLogger.info("SpeedMode " + mode.name() + ": waiting " + sleepMs + " ms (interval " + delay + " ms)");
                try { Thread.sleep(sleepMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
        lastSendTimeMs = System.currentTimeMillis();
    }



    public AgentResponse getValidResponse(String prompt) throws Exception {



        return getValidResponse(prompt, List.of());



    }



    
// DECISIONS governing this method (journals under agent/project/wip/, catalog agent/project/WIP.md):
//   D25 + D38 [j01]: the counter increments on SEND and on regeneration only, never on receive.
//   R4 [j05:S2-2.3.3-CRUN-20261216_214735] + S7 [j15:S7-7.1-OPEN]: on a quota banner the chain is
//   tier-1 -> tier-2 -> tier-3 -> TERMINAL; each switch edit-resends the last own message and
//   consumes the corresponding scheduled slot; a tier-3 banner throws AllModelsExhaustedException.
//   R5 [j05:S2-2.3R.6-CRUN2]: a banner below the framework budget still means model exhaustion,
//   so alignPhase raises the counter to the phase end and never lowers it.
//   D9 + user order [j05:S2-2.3R6-AMEND-20261217_085057]: ONE extension while still in flight.
//   All-models exhaustion [j05:S2-2.3R10-AMEND-20261217_201622 + j14:D-b] is TERMINAL, never a loop.
public AgentResponse getValidResponse(String prompt, List<File> files) throws Exception {






            CdpQwen ex = useReviewer ? cdpBootstrap.reviewer() : cdpBootstrap.executor();

            if (ex == null) {

                throw new IllegalStateException("CDP mode: CdpBootstrap.executor() is null (call openExecutor() first)");

            }


            int maxRegenAttempts = 3;

            String originalPrompt = prompt;

            int regenCount = 0;

            boolean firstSend = true;
            // S7 [j15:S7-7.1-OPEN]: the former single fallback flag is replaced by tier2SlotConsumed/tier3SlotConsumed.
            boolean extensionUsed = false;
            String accountNickname = cdpBootstrap.accountNickname(useReviewer);

            while (true) {

                if (firstSend && files != null && !files.isEmpty()) {
                AppLogger.info("QwenSession.getValidResponse: files=" + files.size()
                        + " firstSend=" + firstSend);

                    try {

                        for (File f : files) {

                            ex.attachFile(f.toPath());

                        }

                        AppLogger.info("CDP mode: attached " + files.size() + " file(s) before send");

                    } catch (CdpAttachException e) {

                        AppLogger.warn("CDP attach failed: stage=" + e.getStage() + " detail=" + e.getDetail());

                        throw new RuntimeException("CDP attach failed: stage=" + e.getStage()

                                + " detail=" + e.getDetail(), e);

                    }

                }

                if (firstSend) {
                    if (nextGenerationNumber == GenerationBudget.MODEL_SWITCH_AT && !tier2SlotConsumed) {
                        if (!ex.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)) {
                            throw new IllegalStateException("CDP: scheduled tier-2 model switch to "
                                    + QwenSelectors.MODEL_NAME_QWEN38_MAX + " failed before generation "
                                    + nextGenerationNumber);
                        }
                        tier2SlotConsumed = true;
                        AppLogger.info("QwenSession: scheduled tier-2 model switch before generation " + nextGenerationNumber);
                    } else if (nextGenerationNumber == GenerationBudget.TIER3_SWITCH_AT && !tier3SlotConsumed) {
                        if (!ex.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH)) {
                            throw new IllegalStateException("CDP: scheduled tier-3 model switch to "
                                    + QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH + " failed before generation "
                                    + nextGenerationNumber);
                        }
                        tier3SlotConsumed = true;
                        AppLogger.info("QwenSession: scheduled tier-3 model switch before generation " + nextGenerationNumber);
                    }

                    applySpeedModeDelay();

                    ex.sendMessage(originalPrompt);
                    cdpBootstrap.recordGeneration(useReviewer);

                    firstSend = false;

                }

                
String raw;

                try {

                    raw = ex.waitForResponse(AgentConstants.GENERATION_TIMEOUT_MS);

                } catch (QuotaExceededException qe) {
                    // S7 [j15:S7-7.1-OPEN]: three-tier quota chain - align, terminal at tier 3,
                    // otherwise one step down the chain consuming the corresponding scheduled slot.
                    String __model0 = "";
                    try { __model0 = ex.readCurrentModel(); } catch (Exception ignored) { }
                    int __phaseEnd = quotaPhaseEnd(__model0, cdpBootstrap.generations(useReviewer));
                    cdpBootstrap.alignPhase(useReviewer, __phaseEnd);
                    AppLogger.info("QwenSession: quota banner aligns the counter to " + __phaseEnd);
                    String __model = "";
                    try { __model = ex.readCurrentModel(); } catch (Exception ignored) { }
                    int __tier = modelTier(__model);
                    if (__tier == 0) {
                        if (tier3SlotConsumed) { __tier = 3; }
                        else if (tier2SlotConsumed) { __tier = 2; }
                        else { __tier = 1; }
                    }
                    if (__tier >= 3) {
                        throw new AllModelsExhaustedException("CDP: quota banner while already on tier-3 model "
                                + QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH + "; account exhausted on all models",
                                accountNickname, qe);
                    }
                    String __nextModel = (__tier <= 1) ? QwenSelectors.MODEL_NAME_QWEN38_MAX
                            : QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH;
                    AppLogger.warn("CDP quota fallback: " + qe.getMessage() + "; switching to "
                            + __nextModel + " and edit-resending the last user message");
                    if (!ex.ensureModel(__nextModel)) {
                        throw new AllModelsExhaustedException("CDP quota fallback: model switch to "
                                + __nextModel + " failed", accountNickname, qe);
                    }
                    if (__tier <= 1) { tier2SlotConsumed = true; } else { tier3SlotConsumed = true; }
                    ex.editResendLastUserMessage();
                    continue;
                } catch (java.util.concurrent.TimeoutException te) {
                    AppLogger.warn("CDP waitForResponse timeout: " + te.getMessage());
                    if (!extensionUsed && ex.isGenerationInFlight()) {
                        extensionUsed = true;
                        AppLogger.warn("CDP waitForResponse: generation still in flight; attempting one bounded extension wait");
                        try {
                            raw = ex.waitForResponse(AgentConstants.GENERATION_TIMEOUT_MS);
                        } catch (QuotaExceededException qe2) {
                            // S7 [j15:S7-7.1-OPEN]: PARITY with the main catch - identical three-tier chain.
                            String __modelE = "";
                            try { __modelE = ex.readCurrentModel(); } catch (Exception ignored) { }
                            int __phaseEndE = quotaPhaseEnd(__modelE, cdpBootstrap.generations(useReviewer));
                            cdpBootstrap.alignPhase(useReviewer, __phaseEndE);
                            AppLogger.info("QwenSession: quota banner (extension) aligns the counter to " + __phaseEndE);
                            String __model = "";
                            try { __model = ex.readCurrentModel(); } catch (Exception ignored) { }
                            int __tier = modelTier(__model);
                            if (__tier == 0) {
                                if (tier3SlotConsumed) { __tier = 3; }
                                else if (tier2SlotConsumed) { __tier = 2; }
                                else { __tier = 1; }
                            }
                            if (__tier >= 3) {
                                throw new AllModelsExhaustedException("CDP: quota banner while already on tier-3 model "
                                        + QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH + "; account exhausted on all models",
                                        accountNickname, qe2);
                            }
                            String __nextModel = (__tier <= 1) ? QwenSelectors.MODEL_NAME_QWEN38_MAX
                                    : QwenSelectors.MODEL_NAME_QWEN38_OMNI_FLASH;
                            AppLogger.warn("CDP quota fallback (extension): " + qe2.getMessage() + "; switching to "
                                    + __nextModel + " and edit-resending the last user message");
                            if (!ex.ensureModel(__nextModel)) {
                                throw new AllModelsExhaustedException("CDP quota fallback: model switch to "
                                        + __nextModel + " failed", accountNickname, qe2);
                            }
                            if (__tier <= 1) { tier2SlotConsumed = true; } else { tier3SlotConsumed = true; }
                            ex.editResendLastUserMessage();
                            continue;
                        } catch (java.util.concurrent.TimeoutException te2) {
                            if (ex.isGenerationInFlight()) {
                                throw new IllegalStateException("CDP: generation still in flight after extended wait; aborting without regenerate attempts", te2);
                            }
                            AppLogger.warn("CDP waitForResponse extension timeout (not in flight): " + te2.getMessage());
                            raw = "";
                        }
                    } else {
                        raw = "";
                    }
                }

                HistoryService.savePrompt(originalPrompt);

                HistoryService.saveResponse(raw);

                AgentResponse parsed = tryParse(raw, originalPrompt);

                if (parsed != null) return parsed;
                if (regenerationForbidden) {
                    throw new MigrationZoneRejectedException(
                            "CDP: response format invalid inside the migration ban zone; regeneration is forbidden");
                }

                regenCount++;

                if (regenCount > maxRegenAttempts) break;

                debug("CDP regenerate attempt " + regenCount + "/" + maxRegenAttempts);

                boolean clicked = ex.clickRegenerate();

                if (!clicked) {

                    AppLogger.warn("CDP: clickRegenerate returned false; aborting regeneration loop");

                    break;

                }

                sleep(1000L);
                    cdpBootstrap.recordGeneration(useReviewer);

            }

            throw new IllegalStateException("CDP: ответ агента не распознан после " + (regenCount > 0 ? regenCount - 1 : 0) + " регенераций");


    }



    private AgentResponse tryParse(String rawResponse, String originalPrompt) {



        if (rawResponse == null) return null;



        if (rawResponse.equals(originalPrompt)) {



            debug("format: clipboard returned the sent prompt, ignoring");



            return null;



        }



        String role = ResponseParser.extractRole(rawResponse);



        if (ResponseParser.isUserChat(rawResponse)) {



            return AgentResponse.userChat(role, ResponseParser.extractUserChat(rawResponse));



        }



        if (awaitingMigrationConfirm && (ResponseParser.isValidMigrationConfirm(rawResponse)

                || ResponseParser.containsMigrationConfirm(rawResponse))) {

            return AgentResponse.userChat(role, "AGENT_SESSION_MIGRATE_CONFIRM_ACK");

        }

        if (ResponseParser.isValidScript(rawResponse)) {



            return AgentResponse.script(role, ResponseParser.extractScript(rawResponse));



        }



        debug("format: response did not match accepted forms (role=" + role + ")");



        return null;



    }



    public void sendPrompt(String prompt) throws InterruptedException {



        sendPrompt(prompt, List.of());



    }



    
public void sendPrompt(String prompt, List<File> files) throws InterruptedException {






            CdpQwen ex = useReviewer ? cdpBootstrap.reviewer() : cdpBootstrap.executor();

            if (ex == null) {

                throw new IllegalStateException("CDP mode: CdpBootstrap.executor() is null (call openExecutor() first)");

            }

            int nFiles = files == null ? 0 : files.size();

            try {

                if (nFiles > 0) {

                    for (File f : files) {

                        ex.attachFile(f.toPath());

                    }

                    AppLogger.info("CDP mode: attached " + nFiles + " file(s) before send");

                }

                applySpeedModeDelay();

                ex.sendMessage(prompt);

            } catch (CdpAttachException e) {

                AppLogger.warn("CDP attach failed: stage=" + e.getStage() + " detail=" + e.getDetail());

                throw new RuntimeException("CDP attach failed: stage=" + e.getStage()

                        + " detail=" + e.getDetail(), e);

            }

            AppLogger.info("Prompt sent to Qwen via CDP (files=" + nFiles + ")");

            return;

    }
}
