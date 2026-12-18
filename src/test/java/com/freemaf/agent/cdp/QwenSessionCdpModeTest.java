
package com.freemaf.agent.cdp;



import com.freemaf.agent.ClipboardService;

import com.freemaf.agent.Config;

import com.freemaf.agent.QwenSession;

import com.freemaf.agent.InputSimulator;

import com.freemaf.agent.PixelColorService;

import com.freemaf.agent.WindowManager;
import com.freemaf.agent.GenerationBudget;
import com.freemaf.agent.QwenProfilePool;

import org.junit.jupiter.api.Test;

import org.mockito.Mockito;



import static org.junit.jupiter.api.Assertions.assertFalse;

import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.Mockito.verify;

import static org.mockito.Mockito.verifyNoInteractions;

import static org.mockito.Mockito.when;



class QwenSessionCdpModeTest {



    @Test

    void cdpModeSendPromptCallsSendMessage() throws Exception {

        Config config = Mockito.mock(Config.class);

        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);

        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);

        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);

        WindowManager windowManager = Mockito.mock(WindowManager.class);

        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);

        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);



        when(cdpBootstrap.executor()).thenReturn(cdpQwen);



        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager, cdpBootstrap);

        session.sendPrompt("hello");

        verify(cdpQwen).sendMessage("hello");

        verifyNoInteractions(inputSimulator);

    }



    @Test

    void legacyModeSendPromptUsesInputSimulator() throws Exception {

        Config config = Mockito.mock(Config.class);

        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);

        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);

        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);

        WindowManager windowManager = Mockito.mock(WindowManager.class);



        when(windowManager.isWindowValid()).thenReturn(true);

        when(windowManager.validateWindowRect()).thenReturn(true);



        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager);

        session.sendPrompt("hello");

        verify(inputSimulator).typeTextViaClipboard("hello");

    }



    @Test

    void isCdpModeReflectsBootstrap() {

        Config config = Mockito.mock(Config.class);

        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);

        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);

        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);

        WindowManager windowManager = Mockito.mock(WindowManager.class);

        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);



        QwenSession withCdp = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager, cdpBootstrap);

        QwenSession legacy = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager);

        assertTrue(withCdp.isCdpMode());

        assertFalse(legacy.isCdpMode());

    }



    @Test

    void setCdpBootstrapFlipsMode() {

        Config config = Mockito.mock(Config.class);

        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);

        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);

        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);

        WindowManager windowManager = Mockito.mock(WindowManager.class);

        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);



        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager);

        assertFalse(session.isCdpMode());

        session.setCdpBootstrap(cdpBootstrap);

        assertTrue(session.isCdpMode());

    }




    @Test

    void sendPromptWithFilesCallsAttachFileForEach() throws Exception {

        Config config = Mockito.mock(Config.class);

        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);

        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);

        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);

        WindowManager windowManager = Mockito.mock(WindowManager.class);

        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);

        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);



        when(cdpBootstrap.executor()).thenReturn(cdpQwen);



        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager, cdpBootstrap);



        java.io.File f1 = java.io.File.createTempFile("s5a", ".txt");

        java.io.File f2 = java.io.File.createTempFile("s5b", ".txt");

        try {

            session.sendPrompt("hello", java.util.List.of(f1, f2));

            org.mockito.InOrder inOrder = Mockito.inOrder(cdpQwen);

            inOrder.verify(cdpQwen).attachFile(f1.toPath());

            inOrder.verify(cdpQwen).attachFile(f2.toPath());

            inOrder.verify(cdpQwen).sendMessage("hello");

        } finally {

            f1.delete();

            f2.delete();

        }

    }



    @Test

    void getValidResponseRegeneratesOnInvalidResponse() throws Exception {

        Config config = Mockito.mock(Config.class);

        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);

        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);

        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);

        WindowManager windowManager = Mockito.mock(WindowManager.class);

        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);

        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);



        when(cdpBootstrap.executor()).thenReturn(cdpQwen);

        String invalid = "garbage";

        String valid = "[EXECUTOR]" + System.lineSeparator()
                + "Write-Output \"USER_MSG: ok\"";

        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))

                .thenReturn(invalid, valid);

        when(cdpQwen.clickRegenerate()).thenReturn(true);



        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,

                pixelColorService, windowManager, cdpBootstrap);

        com.freemaf.agent.AgentResponse resp = session.getValidResponse("task");

        org.junit.jupiter.api.Assertions.assertNotNull(resp);

        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");

        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).clickRegenerate();

        org.mockito.Mockito.verifyNoInteractions(inputSimulator);

    }


    @Test
    void getValidResponseUsesGenerationTimeoutMs() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.eq(com.freemaf.agent.AgentConstants.GENERATION_TIMEOUT_MS)))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpQwen).waitForResponse(com.freemaf.agent.AgentConstants.GENERATION_TIMEOUT_MS);
    }

    @Test
    void getValidResponseFallsBackOnceOnQuotaBanner() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        String valid = "[EXECUTOR]" + System.lineSeparator() + "Write-Output \"USER_MSG: ok\"";
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected: present"))
                .thenReturn(valid);
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        com.freemaf.agent.AgentResponse resp = session.getValidResponse("task");
        org.junit.jupiter.api.Assertions.assertNotNull(resp);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).editResendLastUserMessage();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(2)).waitForResponse(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never()).clickRegenerate();
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseSecondQuotaBannerPropagatesNamedError() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected: first"))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected: second"));
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        IllegalStateException ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> session.getValidResponse("task"));
        assertTrue(ex.getMessage().contains("fallback"), "must name the fallback failure: " + ex.getMessage());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).editResendLastUserMessage();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseTimeoutInFlightExtendsOnceThenAborts() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new java.util.concurrent.TimeoutException("first timeout"))
                .thenThrow(new java.util.concurrent.TimeoutException("extension timeout"));
        when(cdpQwen.isGenerationInFlight()).thenReturn(true, true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        IllegalStateException ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> session.getValidResponse("task"));
        assertTrue(ex.getMessage().contains("still in flight"), "must name in-flight abort: " + ex.getMessage());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(2)).waitForResponse(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never()).clickRegenerate();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseTimeoutNotInFlightRegenerates() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new java.util.concurrent.TimeoutException("timeout"))
                .thenReturn("[EXECUTOR]" + System.lineSeparator() + "Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.isGenerationInFlight()).thenReturn(false);
        when(cdpQwen.clickRegenerate()).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        com.freemaf.agent.AgentResponse resp = session.getValidResponse("task");
        org.junit.jupiter.api.Assertions.assertNotNull(resp);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(2)).waitForResponse(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).clickRegenerate();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseAbortMessageCarriesActualRegenCount() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("garbage", "garbage", "garbage", "garbage");
        when(cdpQwen.clickRegenerate()).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        IllegalStateException ex = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> session.getValidResponse("task"));
        assertTrue(ex.getMessage().contains("3"), "must carry actual regenCount=3: " + ex.getMessage());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(3)).clickRegenerate();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseExtensionTimeoutNotInFlightFallsThroughToRegenerate() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new java.util.concurrent.TimeoutException("first"))
                .thenThrow(new java.util.concurrent.TimeoutException("extension"))
                .thenReturn("[EXECUTOR]" + System.lineSeparator() + "Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.isGenerationInFlight()).thenReturn(true, false);
        when(cdpQwen.clickRegenerate()).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        com.freemaf.agent.AgentResponse resp = session.getValidResponse("task");
        org.junit.jupiter.api.Assertions.assertNotNull(resp);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(3)).waitForResponse(org.mockito.ArgumentMatchers.anyLong());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).clickRegenerate();
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void generationBudgetIsTenMinutesAndLoginWaitUnchanged() {
        org.junit.jupiter.api.Assertions.assertEquals(600000L,
                com.freemaf.agent.AgentConstants.GENERATION_TIMEOUT_MS,
                "2.3R6: one generation attempt waits ten minutes");
        org.junit.jupiter.api.Assertions.assertEquals(300000L,
                com.freemaf.agent.AgentConstants.ADD_PROFILE_LOGIN_WAIT_MS,
                "2.3R6 keep-list: the manual add-profile login wait stays five minutes");
    }

    @Test
    void getValidResponseThrowsBothModelsExhaustedWhenBannerPersistsAfterFallback() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected: first"))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected: second"));
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        com.freemaf.agent.cdp.BothModelsExhaustedException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.freemaf.agent.cdp.BothModelsExhaustedException.class,
                () -> session.getValidResponse("task"));
        assertTrue(ex.getMessage().contains("fallback"), "must name the fallback failure: " + ex.getMessage());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).editResendLastUserMessage();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseThrowsBothModelsExhaustedWhenModelSwitchFails() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected"));
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(false);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        com.freemaf.agent.cdp.BothModelsExhaustedException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.freemaf.agent.cdp.BothModelsExhaustedException.class,
                () -> session.getValidResponse("task"));
        assertTrue(ex.getMessage().contains("model switch"), "must name the model switch failure: " + ex.getMessage());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never()).editResendLastUserMessage();
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void getValidResponseThrowsBothModelsExhaustedWhenAlreadyOnFallbackModel() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpBootstrap.accountNickname(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn("Thirty");
        when(cdpQwen.readCurrentModel()).thenReturn(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("Qwen quota banner detected"));
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        com.freemaf.agent.cdp.BothModelsExhaustedException ex = org.junit.jupiter.api.Assertions.assertThrows(
                com.freemaf.agent.cdp.BothModelsExhaustedException.class,
                () -> session.getValidResponse("task"));
        org.junit.jupiter.api.Assertions.assertEquals("Thirty", ex.nickname());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never()).editResendLastUserMessage();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never())
                .ensureModel(org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }
    @Test
    void sendRecordsOneGeneration() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1)).recordGeneration(false);
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.never()).alignPhase(
                org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt());
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void regenerationRecordsOneGeneration() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("garbage", "Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.clickRegenerate()).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(2)).recordGeneration(false);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).clickRegenerate();
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void quotaFallbackResendDoesNotRecordAgain() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpBootstrap.generations(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(1);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("banner"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).editResendLastUserMessage();
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1)).recordGeneration(false);
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1))
                .alignPhase(false, GenerationBudget.PHASE_BUDGET);
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void notInFlightTimeoutRegenerateRecordsOnlyTheClick() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new java.util.concurrent.TimeoutException("stalled"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.isGenerationInFlight()).thenReturn(false);
        when(cdpQwen.clickRegenerate()).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(2)).recordGeneration(false);
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.never()).alignPhase(
                org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyInt());
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void bannerAtThreeAlignsToFifteen() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpBootstrap.generations(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(3);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("banner"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpBootstrap).alignPhase(false, 15);
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1)).recordGeneration(false);
    }

    @Test
    void bannerAtTwentyAlignsToThirtyNeverDecreases() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpBootstrap.generations(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(20);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("banner"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        int phaseEnd = GenerationBudget.alignToPhaseEnd(20);
        org.junit.jupiter.api.Assertions.assertEquals(30, phaseEnd);
        org.mockito.Mockito.verify(cdpBootstrap).alignPhase(false, phaseEnd);
    }

    @Test
    void alignPhaseIsCalledInBothQuotaCatches() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpBootstrap.generations(org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(2);
        when(cdpQwen.isGenerationInFlight()).thenReturn(true);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new java.util.concurrent.TimeoutException("first"))
                .thenThrow(new QuotaExceededException("banner in extension"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1))
                .alignPhase(false, GenerationBudget.PHASE_BUDGET);
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1)).recordGeneration(false);
    }

    private static QwenProfilePool scratchPool(String tag) throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("agent/cache/_", tag + System.nanoTime());
        java.nio.file.Files.createDirectories(root);
        return new QwenProfilePool(root);
    }

    private static void dropScratch(QwenProfilePool pool) throws Exception {
        java.nio.file.Path root = pool.profileDir(pool.accounts().get(0)).getParent();
        try (var walk = java.nio.file.Files.walk(root)) {
            for (java.nio.file.Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                java.nio.file.Files.deleteIfExists(p);
            }
        }
    }

    private static CdpBootstrap bootWithPool(QwenProfilePool pool) throws Exception {
        CdpBootstrap boot = Mockito.mock(CdpBootstrap.class, Mockito.CALLS_REAL_METHODS);
        java.lang.reflect.Field f = CdpBootstrap.class.getDeclaredField("activePool");
        f.setAccessible(true);
        f.set(boot, pool);
        return boot;
    }

    @Test
    void reviewerIncrementLandsOnTheReviewerAccount() throws Exception {
        QwenProfilePool pool = scratchPool("s243rev-");
        try {
            pool.load();
            pool.insertAsNext("Exec", "profile-01");
            pool.insertAsNext("Rev", "profile-02");
            CdpBootstrap boot = bootWithPool(pool);
            org.junit.jupiter.api.Assertions.assertEquals(1, boot.recordGeneration(true));
            org.junit.jupiter.api.Assertions.assertEquals(0, pool.accounts().get(0).executorGenerations());
            org.junit.jupiter.api.Assertions.assertEquals(1, pool.reviewerAccount().reviewerGenerations());
            org.junit.jupiter.api.Assertions.assertEquals(0, pool.current().reviewerGenerations());
        } finally {
            dropScratch(pool);
        }
    }

    @Test
    void counterKeyResolvesAfterReconcileIdentity() throws Exception {
        QwenProfilePool pool = scratchPool("s243rec-");
        try {
            pool.load();
            pool.insertAsNext("profile-01", "profile-01");
            pool.insertAsNext("profile-02", "profile-02");
            assertTrue(pool.reconcileIdentity("profile-01", "Thirty"));
            CdpBootstrap boot = bootWithPool(pool);
            org.junit.jupiter.api.Assertions.assertEquals(1, boot.recordGeneration(false));
            org.junit.jupiter.api.Assertions.assertEquals(1, pool.current().executorGenerations());
            org.junit.jupiter.api.Assertions.assertEquals("Thirty", pool.current().nickname());
            QwenProfilePool reloaded = new QwenProfilePool(pool.profileDir(pool.current()).getParent());
            reloaded.load();
            org.junit.jupiter.api.Assertions.assertEquals(1, reloaded.current().executorGenerations());
        } finally {
            dropScratch(pool);
        }
    }

    @Test
    void closedAtIsWrittenOnlyAtThirtyForEitherInstance() throws Exception {
        QwenProfilePool pool = scratchPool("s243closed-");
        try {
            pool.load();
            pool.insertAsNext("Exec", "profile-01");
            pool.insertAsNext("Rev", "profile-02");
            CdpBootstrap boot = bootWithPool(pool);
            pool.setExecutorGenerations("Exec", 28);
            org.junit.jupiter.api.Assertions.assertEquals(29, boot.recordGeneration(false));
            org.junit.jupiter.api.Assertions.assertEquals(0L, pool.current().closedAtMs());
            org.junit.jupiter.api.Assertions.assertEquals(30, boot.recordGeneration(false));
            assertTrue(pool.current().closedAtMs() > 0L, "executor closure at 30 must stamp the account");
            pool.setReviewerGenerations("Rev", 29);
            org.junit.jupiter.api.Assertions.assertEquals(30, boot.recordGeneration(true));
            assertTrue(pool.reviewerAccount().closedAtMs() > 0L, "D59: reviewer closure at 30 stamps too");
        } finally {
            dropScratch(pool);
        }
    }

    @Test
    void accountSeamsAreNoOpsWithoutPool() throws Exception {
        CdpBootstrap boot = Mockito.mock(CdpBootstrap.class, Mockito.CALLS_REAL_METHODS);
        org.junit.jupiter.api.Assertions.assertNull(boot.activePool());
        org.junit.jupiter.api.Assertions.assertEquals(0, boot.generations(false));
        org.junit.jupiter.api.Assertions.assertEquals(0, boot.generations(true));
        org.junit.jupiter.api.Assertions.assertEquals(0, boot.recordGeneration(false));
        org.junit.jupiter.api.Assertions.assertEquals(0, boot.recordGeneration(true));
        boot.alignPhase(false, 15);
        boot.alignPhase(true, 30);
        org.junit.jupiter.api.Assertions.assertEquals("", boot.accountNickname(false));
    }
    @Test
    void forbiddenRegenerationThrowsMigrationZoneException() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong())).thenReturn("garbage");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.setRegenerationForbidden(true);
        org.junit.jupiter.api.Assertions.assertThrows(
                com.freemaf.agent.MigrationZoneRejectedException.class,
                () -> session.getValidResponse("task"));
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never()).clickRegenerate();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(1)).recordGeneration(false);
        org.mockito.Mockito.verifyNoInteractions(inputSimulator);
    }

    @Test
    void regenerationResumesWhenForbiddenFlagIsCleared() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("garbage", "Write-Output \"USER_MSG: ok\"");
        when(cdpQwen.clickRegenerate()).thenReturn(true);
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.setRegenerationForbidden(true);
        session.setRegenerationForbidden(false);
        session.getValidResponse("task");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).clickRegenerate();
        org.mockito.Mockito.verify(cdpBootstrap, org.mockito.Mockito.times(2)).recordGeneration(false);
    }
    @Test
    void scheduledModelSwitchHappensExactlyAtGenerationSixteen() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.setNextGenerationNumber(16);
        session.getValidResponse("task");
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(cdpQwen);
        order.verify(cdpQwen).ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        order.verify(cdpQwen).sendMessage("task");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1))
                .ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
    }

    @Test
    void quotaSwitchBeforeSixteenSuppressesTheScheduledCall() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new QuotaExceededException("banner"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.setNextGenerationNumber(5);
        session.getValidResponse("task");
        session.setNextGenerationNumber(16);
        session.getValidResponse("task2");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1))
                .ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).editResendLastUserMessage();
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(1)).sendMessage("task2");
    }

    @Test
    void quotaSwitchAfterSixteenAddsNoThirdSelection() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("Write-Output \"USER_MSG: ok\"")
                .thenThrow(new QuotaExceededException("banner"))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.setNextGenerationNumber(16);
        session.getValidResponse("t1");
        session.setNextGenerationNumber(20);
        session.getValidResponse("t2");
        session.setNextGenerationNumber(21);
        session.getValidResponse("t3");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(2))
                .ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
    }

    @Test
    void noScheduledModelSelectionOutsideGenerationSixteen() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        for (int g = 1; g <= 30; g++) {
            if (g == 16) continue;
            session.setNextGenerationNumber(g);
            session.getValidResponse("task" + g);
        }
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.never())
                .ensureModel(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void scheduledSlotIsReleasedForANewAccountSession() throws Exception {
        Config config = Mockito.mock(Config.class);
        InputSimulator inputSimulator = Mockito.mock(InputSimulator.class);
        ClipboardService clipboardService = Mockito.mock(ClipboardService.class);
        PixelColorService pixelColorService = Mockito.mock(PixelColorService.class);
        WindowManager windowManager = Mockito.mock(WindowManager.class);
        CdpBootstrap cdpBootstrap = Mockito.mock(CdpBootstrap.class);
        CdpQwen cdpQwen = Mockito.mock(CdpQwen.class);
        when(cdpBootstrap.executor()).thenReturn(cdpQwen);
        when(cdpQwen.ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX)).thenReturn(true);
        when(cdpQwen.waitForResponse(org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn("Write-Output \"USER_MSG: ok\"");
        QwenSession session = new QwenSession(config, inputSimulator, clipboardService,
                pixelColorService, windowManager, cdpBootstrap);
        session.setNextGenerationNumber(16);
        session.getValidResponse("a");
        session.setNextGenerationNumber(1);
        session.getValidResponse("b");
        session.setNextGenerationNumber(16);
        session.getValidResponse("c");
        org.mockito.Mockito.verify(cdpQwen, org.mockito.Mockito.times(2))
                .ensureModel(QwenSelectors.MODEL_NAME_QWEN38_MAX);
    }
}
