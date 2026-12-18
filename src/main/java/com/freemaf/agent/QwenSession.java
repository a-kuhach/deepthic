
package com.freemaf.agent;



import com.freemaf.agent.cdp.CdpBootstrap;

import com.freemaf.agent.cdp.CdpQwen;
import com.freemaf.agent.cdp.CdpAttachException;
import com.freemaf.agent.cdp.QuotaExceededException;
import com.freemaf.agent.cdp.BothModelsExhaustedException;
import com.freemaf.agent.cdp.QwenSelectors;
import com.freemaf.agent.GenerationBudget;



import java.util.Random;



import java.io.File;



import java.util.List;



import java.util.function.Consumer;



public final class QwenSession {



    private final Config config;



    private final InputSimulator inputSimulator;



    private final ClipboardService clipboardService;



    private final PixelColorService pixelColorService;



    private final WindowManager windowManager;



    private final Random random = new Random();



    private volatile Consumer<String> debugSink;



    private volatile WindowRecoveryHandler windowRecoveryHandler;



    private volatile boolean regenOffsetActive = false;



    private volatile boolean awaitingMigrationConfirm = false;



    private volatile CdpBootstrap cdpBootstrap;
    private volatile boolean useReviewer = false;
    private volatile boolean regenerationForbidden = false;
    private volatile int nextGenerationNumber = 1;
    private volatile boolean scheduledModelSlotUsed = false;
    private volatile long lastSendTimeMs = 0L;
    private volatile SpeedMode speedMode = SpeedMode.INSTANT;



    public QwenSession(Config config, InputSimulator inputSimulator, ClipboardService clipboardService,



                           PixelColorService pixelColorService, WindowManager windowManager) {



        this.config = config;



        this.inputSimulator = inputSimulator;



        this.clipboardService = clipboardService;



        this.pixelColorService = pixelColorService;



        this.windowManager = windowManager;



    }



    public QwenSession(Config config, InputSimulator inputSimulator, ClipboardService clipboardService,



                           PixelColorService pixelColorService, WindowManager windowManager,



                           CdpBootstrap cdpBootstrap) {



        this(config, inputSimulator, clipboardService, pixelColorService, windowManager);



        this.cdpBootstrap = cdpBootstrap;



    }



    public void setCdpBootstrap(CdpBootstrap bootstrap) { this.cdpBootstrap = bootstrap; }
    public void setSpeedMode(SpeedMode mode) { this.speedMode = mode; }



    public boolean isCdpMode() { return cdpBootstrap != null; }



    public void setDebugSink(Consumer<String> sink) { this.debugSink = sink; }



    public void setWindowRecoveryHandler(WindowRecoveryHandler handler) { this.windowRecoveryHandler = handler; }



    public void setAwaitingMigrationConfirm(boolean flag) { this.awaitingMigrationConfirm = flag; }
    public void setUseReviewer(boolean flag) { this.useReviewer = flag; }
    public void setRegenerationForbidden(boolean flag) { this.regenerationForbidden = flag; }
    /**
     * Step 2.4.5 (R2-F): the loop passes the number of the generation this send will become.
     * A value of 1 means a NEW account session, so the scheduled model slot is released again.
     */
    public void setNextGenerationNumber(int value) {
        this.nextGenerationNumber = value;
        if (value <= 1) this.scheduledModelSlotUsed = false;
    }

    /**
     * Step 2.4.3 / R2-E: the phase end for a quota banner. The model actually in use is authoritative
     * because the site quota can be exhausted below the framework counter (R5). An unreadable model
     * falls back to the counter phase. GenerationBudget guarantees the value never decreases.
     */
    private int quotaPhaseEnd(String model, int counter) {
        if (QwenSelectors.MODEL_NAME_QWEN38_MAX.equals(model)) return GenerationBudget.TOTAL_BUDGET;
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


    public WindowInfo openNewWindow(java.util.List<com.sun.jna.Pointer> excludes) throws Exception {



        if (cdpBootstrap != null) {



            cdpBootstrap.openReviewer();



            // Synthetic placeholder: hwnd is unused in CDP mode.

            return new WindowInfo(null, "cdp-reviewer", 0, 0, 1, 1);



        }



        WindowInfo win = ChromeLauncher.launchNewWindow(config, excludes);



        windowManager.select(win);



        int wx = config.getInt("window.work.x", 50);



        int wy = config.getInt("window.work.y", 50);



        int ww = config.getInt("window.work.width", 731);



        int wh = config.getInt("window.work.height", 508);



        windowManager.setRect(wx, wy, ww, wh);

        WindowInfo refreshed = WindowFinder.findByHwnd(win.hwndValue(), config.getWindowTitle()).orElse(null);

        if (refreshed != null) {

            win = refreshed;

            AppLogger.info("openNewWindow: window geometry refreshed to "

                    + win.left() + "," + win.top() + " "

                    + (win.right() - win.left()) + "x" + (win.bottom() - win.top()));

        } else {

            AppLogger.warn("openNewWindow: could not refresh window geometry, using stale rect");

        }



        AppLogger.info("openNewWindow: waiting for INPUT_FIELD (5 attempts x 10 s)");

        boolean inputReady = false;

        for (int attempt = 1; attempt <= 5 && !inputReady; attempt++) {

            long deadline = System.currentTimeMillis() + 10_000L;

            while (System.currentTimeMillis() < deadline) {

                if (EmergencyStop.isStopped()) throw new IllegalStateException("Открытие нового окна прервано");

                AutoCalibrator.MarkerHit hit = AutoCalibrator.findInputField(win, pixelColorService);

                if (hit != null) {

                    AppLogger.info("openNewWindow: INPUT_FIELD found at " + hit.x() + "," + hit.y()

                            + " #" + hit.observedColorHex() + " on attempt " + attempt);

                    inputReady = true;

                    break;

                }

                Thread.sleep(500L);

            }

            if (!inputReady) {

                AppLogger.info("openNewWindow: INPUT_FIELD not detected in 10 s, refreshing page (attempt " + attempt + ")");

                inputSimulator.refreshPage();

                Thread.sleep(3000L);

            }

        }

        if (!inputReady) {

            ChromeLauncher.closeWindow(win);

            throw new IllegalStateException("Новый чат не удалось подготовить после 5 попыток");

        }

        return win;



    }



    public AgentResponse getValidResponse(String prompt) throws Exception {



        return getValidResponse(prompt, List.of());



    }



    
public AgentResponse getValidResponse(String prompt, List<File> files) throws Exception {



        if (cdpBootstrap != null) {



            CdpQwen ex = useReviewer ? cdpBootstrap.reviewer() : cdpBootstrap.executor();

            if (ex == null) {

                throw new IllegalStateException("CDP mode: CdpBootstrap.executor() is null (call openExecutor() first)");

            }


            int maxRegenAttempts = 3;

            String originalPrompt = prompt;

            int regenCount = 0;

            boolean firstSend = true;
            boolean quotaFallbackUsed = false;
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
                    if (GenerationBudget.modelSelectionDue(nextGenerationNumber) && !scheduledModelSlotUsed) {
                        if (!ex.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)) {
                            throw new IllegalStateException("CDP: scheduled model switch to "
                                    + QwenSelectors.MODEL_NAME_QWEN38_MAX + " failed before generation "
                                    + nextGenerationNumber);
                        }
                        scheduledModelSlotUsed = true;
                        AppLogger.info("QwenSession: scheduled model switch before generation " + nextGenerationNumber);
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
                    String __model0 = "";
                    try { __model0 = ex.readCurrentModel(); } catch (Exception ignored) { }
                    int __phaseEnd = quotaPhaseEnd(__model0, cdpBootstrap.generations(useReviewer));
                    cdpBootstrap.alignPhase(useReviewer, __phaseEnd);
                    AppLogger.info("QwenSession: quota banner aligns the counter to " + __phaseEnd);
                    String __model = "";
                    try { __model = ex.readCurrentModel(); } catch (Exception ignored) { }
                    if (QwenSelectors.MODEL_NAME_QWEN38_MAX.equals(__model)) {
                        throw new BothModelsExhaustedException("CDP: quota banner while already on "
                                + QwenSelectors.MODEL_NAME_QWEN38_MAX + "; account exhausted on both models",
                                accountNickname, qe);
                    }
                    if (quotaFallbackUsed) {
                        throw new BothModelsExhaustedException("CDP: Qwen quota banner persists after the "
                                + QwenSelectors.MODEL_NAME_QWEN38_MAX + " fallback; " + qe.getMessage(), accountNickname, qe);
                    }
                    quotaFallbackUsed = true;
                    AppLogger.warn("CDP quota fallback: " + qe.getMessage() + "; switching to "
                            + QwenSelectors.MODEL_NAME_QWEN38_MAX + " and edit-resending the last user message");
                    if (!ex.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)) {
                        throw new BothModelsExhaustedException("CDP quota fallback: model switch to "
                                + QwenSelectors.MODEL_NAME_QWEN38_MAX + " failed", accountNickname, qe);
                    }
                    scheduledModelSlotUsed = true;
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
                            String __modelE = "";
                            try { __modelE = ex.readCurrentModel(); } catch (Exception ignored) { }
                            int __phaseEndE = quotaPhaseEnd(__modelE, cdpBootstrap.generations(useReviewer));
                            cdpBootstrap.alignPhase(useReviewer, __phaseEndE);
                            AppLogger.info("QwenSession: quota banner (extension) aligns the counter to " + __phaseEndE);
                            String __model = "";
                            try { __model = ex.readCurrentModel(); } catch (Exception ignored) { }
                            if (QwenSelectors.MODEL_NAME_QWEN38_MAX.equals(__model)) {
                                throw new BothModelsExhaustedException("CDP: quota banner while already on "
                                        + QwenSelectors.MODEL_NAME_QWEN38_MAX + "; account exhausted on both models",
                                        accountNickname, qe2);
                            }
                            if (quotaFallbackUsed) {
                        throw new BothModelsExhaustedException("CDP: Qwen quota banner persists after the "
                                        + QwenSelectors.MODEL_NAME_QWEN38_MAX + " fallback; " + qe2.getMessage(), accountNickname, qe2);
                            }
                            quotaFallbackUsed = true;
                            AppLogger.warn("CDP quota fallback (extension): " + qe2.getMessage() + "; switching to "
                                    + QwenSelectors.MODEL_NAME_QWEN38_MAX + " and edit-resending the last user message");
                            if (!ex.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)) {
                        throw new BothModelsExhaustedException("CDP quota fallback: model switch to "
                                        + QwenSelectors.MODEL_NAME_QWEN38_MAX + " failed", accountNickname, qe2);
                            }
                            scheduledModelSlotUsed = true;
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




        int maxCorrections = config.getInt("max_retries", 3);



        int maxRegenAttempts = 3;



        String originalPrompt = prompt;



        String currentPrompt = prompt;



        int regenCount = 0;



        int correctionCount = 0;



        boolean needToSend = true;



        boolean firstSend = true;



        while (true) {



            if (needToSend) {



                if (firstSend) {



                    sendPrompt(currentPrompt, files);



                    firstSend = false;



                } else {



                    sendPrompt(currentPrompt);



                }



            }



            String rawResponse = waitForGenerationAndCopy();



            HistoryService.savePrompt(currentPrompt);



            HistoryService.saveResponse(rawResponse);



            AgentResponse parsed = tryParse(rawResponse, originalPrompt);



            if (parsed != null) return parsed;



            if (regenCount < maxRegenAttempts) {



                regenCount++;



                debug("regenerate click " + regenCount + "/" + maxRegenAttempts);



                AutoCalibrator.MarkerHit regenHit = inputSimulator.requireHit(CalibrationMarker.REGENERATE);



                int regOffset = config.getInt("marker.regenerate.dx_offset", 103);



                int clickX = regenHit.x() + (regenOffsetActive ? regOffset : 0);



                inputSimulator.click(clickX, regenHit.y());



                regenOffsetActive = true;



                Thread.sleep(1000L);



                needToSend = false;



                continue;



            }



            correctionCount++;



            if (correctionCount > maxCorrections) break;



            debug("correction prompt attempt " + correctionCount + "/" + maxCorrections);



            currentPrompt = originalPrompt + System.lineSeparator() + System.lineSeparator()



                    + "### CORRECTION" + System.lineSeparator()



                    + "Предыдущий ответ был неверного формата." + System.lineSeparator()



                    + "Ответь заново на исходную задачу." + System.lineSeparator()



                    + PromptBuilder.FORMAT_REMINDER;



            regenCount = 0;



            needToSend = true;



        }



        throw new IllegalStateException("Ответ агента не распознан после " + maxCorrections + " корректирующих запросов");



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



        if (cdpBootstrap != null) {



            CdpQwen ex = useReviewer ? cdpBootstrap.reviewer() : cdpBootstrap.executor();

            if (ex == null) {

                throw new IllegalStateException("CDP mode: CdpBootstrap.executor() is null (call openExecutor() first)");

            }

            regenOffsetActive = false;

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




        ensureWindow();



        regenOffsetActive = false;



        if (files != null && !files.isEmpty()) {



            inputSimulator.typeFilesAndTextViaClipboard(files, prompt);



        } else {



            inputSimulator.typeTextViaClipboard(prompt);



        }



        AppLogger.info("Prompt sent to DeepSeek Web (files=" + (files == null ? 0 : files.size()) + ")");



    }



    public void waitForGenerationCompletion() throws InterruptedException {



        if (cdpBootstrap != null) {



            // CDP path: response is awaited in waitForGenerationAndCopy().

            return;



        }



        Thread.sleep(1000L);



        AutoCalibrator.MarkerHit regenHit = inputSimulator.requireHit(CalibrationMarker.REGENERATE);



        int regX = regenHit.x();



        int regY = regenHit.y();



        int regExpected = ColorUtils.parseHex(regenHit.observedColorHex());



        long timeout = config.getLong("timeout.generation_ms", AgentConstants.GENERATION_TIMEOUT_MS);



        long deadline = System.currentTimeMillis() + timeout;



        int retryCount = 0;



        int retryMaxAttempts = config.getInt("marker.retry.max_attempts", 10);



        long nextRetryCheck = System.currentTimeMillis() + 5000L;



        while (!EmergencyStop.isStopped()) {



            if (System.currentTimeMillis() > deadline) {



                throw new IllegalStateException("Ожидание генерации превысило " + timeout + " мс. "



                            + "retry-кнопок перегрузки сработало: " + retryCount + ". "



                            + (retryCount == 0



                                ? "Кнопка перегрузки (marker.retry) не появлялась — вероятно, нет соединения с chat.deepseek.com или окно Chrome потеряло фокус."



                                : "Кнопка перегрузки появлялась, но ответ так и не был готов.")



                            + " Продолжите, отправив сообщение в чат.");



            }



            ensureWindow();



            inputSimulator.scrollDown(3);



            if (System.currentTimeMillis() >= nextRetryCheck) {



                nextRetryCheck = System.currentTimeMillis() + 5000L;



                long hwndVal = com.sun.jna.Pointer.nativeValue(windowManager.hwnd());



                WindowInfo win = WindowFinder.findByHwnd(hwndVal, config.getWindowTitle()).orElse(null);



                if (win != null) {



                    AutoCalibrator.MarkerHit retryHit;



                    try (PixelColorService svc = new PixelColorService()) {



                        retryHit = AutoCalibrator.findRetry(win, svc);



                    }



                    if (retryHit != null) {



                        retryCount++;



                        if (retryCount > retryMaxAttempts) {



                            throw new IllegalStateException("Лимит кнопок перегрузки DeepSeek (marker.retry) исчерпан (" + retryMaxAttempts + ").");



                        }



                        long waitMs = computeRetryWaitMs(retryCount);



                        debug("Retry button detected at " + retryHit.x() + "," + retryHit.y() + " (n=" + retryCount + "), sleeping " + waitMs + " ms");



                        sleepInterruptible(waitMs);



                        if (EmergencyStop.isStopped()) throw new IllegalStateException("Ожидание прервано");



                        inputSimulator.click(retryHit.x(), retryHit.y());



                        deadline = System.currentTimeMillis() + timeout;



                        Thread.sleep(1000L);



                        continue;



                    }



                }



            }



            int regOffset = config.getInt("marker.regenerate.dx_offset", 103);



            int currentRegX = regX + (regenOffsetActive ? regOffset : 0);



            int regActual = pixelColorService.readPixel(currentRegX, regY);



            if (ColorUtils.matches(regActual, regExpected)) {



                Thread.sleep(500L);



                inputSimulator.scrollDown(5);



                Thread.sleep(500L);



                return;



            }



            Thread.sleep(150L);



        }



        throw new IllegalStateException("Ожидание генерации прервано");



    }



    private long computeRetryWaitMs(int retryCount) {



        long base = config.getLong("timeout.retry_base_ms", 300_000L);



        long jitter = config.getLong("timeout.retry_base_jitter_ms", 100_000L);



        long incBase = config.getLong("timeout.retry_increment_base_ms", 300_000L);



        long incStep = config.getLong("timeout.retry_increment_step_ms", 100_000L);



        long wait = base + (long) (random.nextDouble() * jitter);



        for (int i = 1; i <= retryCount; i++) {



            wait += incBase + incStep * i;



        }



        return wait;



    }



    private void sleepInterruptible(long ms) throws InterruptedException {



        long end = System.currentTimeMillis() + ms;



        while (System.currentTimeMillis() < end) {



            if (EmergencyStop.isStopped()) return;



            long remaining = end - System.currentTimeMillis();



            Thread.sleep(Math.max(1L, Math.min(1000L, remaining)));



        }



    }



    public String copyLastResponse() throws Exception {



        if (cdpBootstrap != null) {



            CdpQwen ex = useReviewer ? cdpBootstrap.reviewer() : cdpBootstrap.executor();

            if (ex == null) {

                throw new IllegalStateException("CDP mode: CdpBootstrap.executor() is null (call openExecutor() first)");

            }

            return ex.readLastResponse();



        }



        int maxAttempts = config.getInt("max_copy_retries", 3);



        AutoCalibrator.MarkerHit copyHit = inputSimulator.requireHit(CalibrationMarker.CODE_COPY);



        int copyX = copyHit.x();



        int copyY = copyHit.y();



        int copyExpected = ColorUtils.parseHex(copyHit.observedColorHex());



        for (int attempt = 1; attempt <= maxAttempts; attempt++) {



            if (EmergencyStop.isStopped()) throw new IllegalStateException("Stopped by user");



            ensureWindow();



            inputSimulator.scrollDown(5);



            Thread.sleep(500L);



            int copyActual = pixelColorService.readPixel(copyX, copyY);



            debug("copy[" + attempt + "]: copy_last=#" + ColorUtils.toHex(copyActual)



                    + " expected=#" + ColorUtils.toHex(copyExpected));



            if (!ColorUtils.matches(copyActual, copyExpected)) {



                debug("copy[" + attempt + "]: copy_last absent, clicking regenerate");



                AutoCalibrator.MarkerHit regenHit = inputSimulator.requireHit(CalibrationMarker.REGENERATE);



                int regOffset = config.getInt("marker.regenerate.dx_offset", 103);



                int clickX = regenHit.x() + (regenOffsetActive ? regOffset : 0);



                inputSimulator.click(clickX, regenHit.y());



                regenOffsetActive = true;



                Thread.sleep(1000L);



                waitForGenerationCompletion();



                continue;



            }



            String sentinel = "__FREEMAF_SENTINEL_" + System.nanoTime() + "__";



            clipboardService.setText(sentinel);



            Thread.sleep(200L);



            String pre = clipboardService.getText();



            if (!sentinel.equals(pre)) {



                debug("copy[" + attempt + "]: sentinel set failed, retrying");



                continue;



            }



            inputSimulator.click(copyX, copyY);



            Thread.sleep(500L);



            try {



                String text = clipboardService.getTextWithRetry();



                if (text != null && !text.isBlank() && !sentinel.equals(text)) return text;



            } catch (Exception e) {



                debug("copy[" + attempt + "]: read failed: " + e.getMessage());



            }



        }



        throw new IllegalStateException("Не удалось скопировать ответ после " + maxAttempts + " попыток");



    }



    public String waitForGenerationAndCopy() throws Exception {



        if (cdpBootstrap != null) {



            CdpQwen ex = useReviewer ? cdpBootstrap.reviewer() : cdpBootstrap.executor();

            if (ex == null) {

                throw new IllegalStateException("CDP mode: CdpBootstrap.executor() is null (call openExecutor() first)");

            }

            return ex.waitForResponse(AgentConstants.GENERATION_TIMEOUT_MS);



        }



        waitForGenerationCompletion();



        return copyLastResponse();



    }



    public void ensureWindow() throws InterruptedException {



        if (cdpBootstrap != null) {



            // No WinAPI window to validate in CDP mode.

            return;



        }



        if (!windowManager.isWindowValid()) {



            WindowRecoveryHandler handler = windowRecoveryHandler;



            boolean recovered = handler != null && handler.recover();



            if (!recovered) throw new IllegalStateException("Окно DeepSeek Web потеряно, работа остановлена");



        }



        if (!windowManager.validateWindowRect()) {



            if (!windowManager.restoreWindowRect()) {



                throw new IllegalStateException("Окно DeepSeek Web не удалось вернуть в рабочее положение");



            }



        }



    }



}
