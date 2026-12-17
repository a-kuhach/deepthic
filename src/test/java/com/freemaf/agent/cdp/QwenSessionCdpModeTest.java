
package com.freemaf.agent.cdp;



import com.freemaf.agent.ClipboardService;

import com.freemaf.agent.Config;

import com.freemaf.agent.QwenSession;

import com.freemaf.agent.InputSimulator;

import com.freemaf.agent.PixelColorService;

import com.freemaf.agent.WindowManager;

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
}
