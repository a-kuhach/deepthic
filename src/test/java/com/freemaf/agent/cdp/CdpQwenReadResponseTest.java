package com.freemaf.agent.cdp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;
import com.freemaf.agent.ClipboardService;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;

class CdpQwenReadResponseTest {

    private static final ObjectMapper M = new ObjectMapper();

    private CdpQwen dsWithTab(TabSession tab) throws Exception {
        CdpSession session = mock(CdpSession.class);
        CdpQwen ds = new CdpQwen(session, null);
        Field f = CdpQwen.class.getDeclaredField("activeTab");
        f.setAccessible(true);
        f.set(ds, tab);
        return ds;
    }

    private static JsonNode nestedValue(String value) {
        ObjectNode root = M.createObjectNode();
        ObjectNode result1 = root.putObject("result");
        ObjectNode result2 = result1.putObject("result");
        result2.put("type", "string").put("value", value);
        return root;
    }

    // ---- readLastResponse extraction tests (1.5.3: clipboard Copy + sentinel) ----

    @Test
    void readLastResponseReturnsCopiedBodyViaSentinelProtocol() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(
                nestedValue("{\"blocks\":1,\"copies\":1}"),
                nestedValue("{\"x\":120.5,\"y\":80.5}"));
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> {
            sentinel[0] = inv.getArgument(0);
            return null;
        }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn("Write-Output \"USER_MSG: ok\"");
        ds.setClipboardService(clip);
        assertEquals("Write-Output \"USER_MSG: ok\"", ds.readLastResponse());
        verify(tab, atLeastOnce()).send(eq("Input.dispatchMouseEvent"), any());
        verify(clip, atLeastOnce()).setText(anyString());
    }

    @Test
    void readLastResponseRejectsWhenNoCodeBlock() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any()))
                .thenReturn(nestedValue("{\"blocks\":0,\"copies\":0}"));
        assertEquals("INVALID_RESPONSE_BLOCK_COUNT_0", dsWithTab(tab).readLastResponse());
    }

    // ---- FIX141: computeIsNew unit tests ----

    @Test
    void computeIsNewAcceptsNewTextResponse() {
        assertTrue(CdpQwen.computeIsNew("B", "A", 5, 5, false));
        assertTrue(CdpQwen.computeIsNew("B", "A", 20, 5, true));
    }

    @Test
    void computeIsNewAcceptsIdenticalTextWhenCountGrewWithoutVirtualization() {
        assertTrue(CdpQwen.computeIsNew("A", "A", 6, 5, false));
    }

    @Test
    void computeIsNewRejectsIdenticalTextWhenVirtualizationOccurred() {
        assertFalse(CdpQwen.computeIsNew("A", "A", 65, 5, true));
        assertFalse(CdpQwen.computeIsNew("A", "A", 5, 5, true));
    }

    @Test
    void computeIsNewRejectsIdenticalTextWithoutCountGrowth() {
        assertFalse(CdpQwen.computeIsNew("A", "A", 5, 5, false));
    }

    @Test
    void computeIsNewHandlesNullInputsSafely() {
        assertFalse(CdpQwen.computeIsNew(null, "A", 5, 5, false));
        assertTrue(CdpQwen.computeIsNew("A", null, 5, 5, false));
        assertFalse(CdpQwen.computeIsNew("", null, 5, 5, false));
    }

    // ---- isResponseComplete ----

    @Test
    void isResponseCompleteRejectsShortGarbage() {
        assertFalse(CdpQwen.isResponseComplete(""));
        assertFalse(CdpQwen.isResponseComplete(null));
        assertFalse(CdpQwen.isResponseComplete("[ROLE] EXECUTOR"));
        assertFalse(CdpQwen.isResponseComplete("abc"));
    }

    @Test
    void isResponseCompleteAcceptsScriptMarkers() {
        assertTrue(CdpQwen.isResponseComplete("Write-Output \"USER_MSG: ok\"" + System.lineSeparator() + "$ErrorActionPreference = 'Continue'"));
        assertTrue(CdpQwen.isResponseComplete("USER_CHAT: hello"));
        assertTrue(CdpQwen.isResponseComplete("AGENT_PAUSE: waiting"));
    }

    @Test
    void isResponseCompleteAcceptsLongContentWithoutMarkers() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 30; i++) sb.append("line ").append(i).append(System.lineSeparator());
        assertTrue(CdpQwen.isResponseComplete(sb.toString()));
    }

    @Test
    void isResponseCompleteAcceptsMigrationMarkers() {
        assertTrue(CdpQwen.isResponseComplete("AGENT_SESSION_MIGRATE_START: prep"));
        assertTrue(CdpQwen.isResponseComplete("AGENT_SESSION_MIGRATE_CONFIRM: ok"));
    }

    @Test
    void isResponseCompleteAcceptsInvalidResponseMarker() {
        assertTrue(CdpQwen.isResponseComplete("INVALID_RESPONSE_BLOCK_COUNT_2"));
        assertTrue(CdpQwen.isResponseComplete("INVALID_RESPONSE_CLIPBOARD"));
        assertFalse(CdpQwen.isResponseComplete("something else"));
    }

    @Test
    void isResponseCompleteAcceptsShortWriteOutputWithMarker() {
        assertTrue(CdpQwen.isResponseComplete("Write-Output \"USER_MSG: ok\""));
        assertTrue(CdpQwen.isResponseComplete("Write-Output \"AGENT_PAUSE: waiting\""));
        assertTrue(CdpQwen.isResponseComplete("Write-Output \"AGENT_SESSION_MIGRATE_CONFIRM: ok\""));
    }

    @Test
    void isResponseCompleteRejectsShortWriteOutputWithoutMarker() {
        assertFalse(CdpQwen.isResponseComplete("Write-Output \"hi\""));
        assertFalse(CdpQwen.isResponseComplete("Write-Output \"ROLE: EXECUTOR\""));
    }

    @Test
    void clickRegenerateReturnsTrueOnQwenControlClick() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(nestedValue("clicked-regenerate"));
        assertTrue(dsWithTab(tab).clickRegenerate());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void clickRegenerateExprUsesQwenStructuralControl() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(nestedValue("clicked-regenerate"));
        assertTrue(dsWithTab(tab).clickRegenerate());
        ArgumentCaptor<Map> captor = ArgumentCaptor.forClass(Map.class);
        verify(tab, atLeastOnce()).send(eq("Runtime.evaluate"), captor.capture());
        String expr = String.valueOf(captor.getValue().get("expression"));
        assertTrue(expr.contains("div.chat-response-message-right"), "must scope to the Qwen assistant slot");
        assertTrue(expr.contains("-regenerate"), "must match the regenerate action-control class token");
        assertTrue(expr.contains("#qwpcicon-refresh"), "must match the regenerate icon id");
        assertFalse(expr.contains("M7.92136"), "legacy SVG path must be gone");
        assertFalse(expr.contains("Read aloud"), "legacy Read-aloud fallback must be gone");
        assertFalse(expr.contains("ds-flex"), "legacy action bar must be gone");
    }


    // ---- 1.8.1 new-contract tests ----

    @Test
    void readLastResponseRejectsWhenTwoCodeBlocks() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any()))
                .thenReturn(nestedValue("{\"blocks\":2,\"copies\":2}"));
        assertEquals("INVALID_RESPONSE_BLOCK_COUNT_2", dsWithTab(tab).readLastResponse());
    }

    @Test
    void readLastResponseReturnsClipboardInvalidWhenSentinelNeverVerified() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any()))
                .thenReturn(nestedValue("{\"blocks\":1,\"copies\":1}"));
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        when(clip.getTextWithRetry()).thenReturn("clipboard-stuck");
        ds.setClipboardService(clip);
        assertEquals("INVALID_RESPONSE_CLIPBOARD", ds.readLastResponse());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void readLastResponseExprUsesCopyIconIdNotAria() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            return nestedValue("{\"blocks\":1,\"copies\":1}");
        });
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn("Write-Output \"USER_MSG: ok\"");
        ds.setClipboardService(clip);
        assertEquals("Write-Output \"USER_MSG: ok\"", ds.readLastResponse());
        ArgumentCaptor captor = ArgumentCaptor.forClass(Map.class);
        verify(tab, atLeastOnce()).send(eq("Runtime.evaluate"), (Map) captor.capture());
        Map first = (Map) captor.getAllValues().get(0);
        String expr = String.valueOf(first.get("expression"));
        assertTrue(expr.contains("#qwpcicon-copy"), "must match the copy icon id: " + expr);
        assertFalse(expr.contains("aria-label"), "localized aria must not be used: " + expr);
        assertFalse(expr.contains("pre.innerText"), "DOM text must not be a copy source: " + expr);
    }

    @Test
    void waitForResponseShortCircuitsOnQuotaBanner() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(nestedValue("1"));
        CdpQwen ds = dsWithTab(tab);
        try {
            ds.waitForResponse(5000L);
            org.junit.jupiter.api.Assertions.fail("expected IllegalStateException for quota banner");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("quota banner"), "must name quota banner: " + e.getMessage());
        }
    }

    @Test
    void readLastResponseHoldsClipboardLockAcrossSentinelSequence() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            return nestedValue("{\"blocks\":1,\"copies\":1}");
        });
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> {
            assertTrue(ClipboardService.CLIPBOARD_LOCK.isHeldByCurrentThread(), "lock held during setText");
            sentinel[0] = inv.getArgument(0);
            return null;
        }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> {
            assertTrue(ClipboardService.CLIPBOARD_LOCK.isHeldByCurrentThread(), "lock held during verify");
            return sentinel[0];
        });
        when(clip.getText()).thenAnswer(inv -> {
            assertTrue(ClipboardService.CLIPBOARD_LOCK.isHeldByCurrentThread(), "lock held during poll");
            return "Write-Output \"USER_MSG: ok\"";
        });
        ds.setClipboardService(clip);
        assertEquals("Write-Output \"USER_MSG: ok\"", ds.readLastResponse());
        assertFalse(ClipboardService.CLIPBOARD_LOCK.isHeldByCurrentThread(), "lock released after extraction");
    }

    @Test
    void waitForResponseReturnsExtractionAfterEightStablePolls() throws Exception {
        TabSession tab = mock(TabSession.class);
        final String signal = "Thinking..." + System.lineSeparator() + "Write-Output \"USER_MSG: ok\"";
        final String body = "Write-Output \"USER_MSG: ok\"";
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) return nestedValue(signal);
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("1");
            if (e.contains("button.stop-button")) return nestedValue("0");
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) return nestedValue("0");
            if (e.contains("div.chat-response-message-right")) return nestedValue("1");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn(body);
        ds.setClipboardService(clip);
        String result = ds.waitForResponse(30000L);
        assertEquals(body, result);
        assertFalse(signal.equals(result), "extraction body must differ from the stabilization signal");
    }

    @Test
    void waitForResponseStopsDualImmediatelyAndEditResends() throws Exception {
        TabSession tab = mock(TabSession.class);
        final java.util.concurrent.atomic.AtomicBoolean dualMounted =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicBoolean preferEnabled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicInteger stopClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger preferClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger sendClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger editCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger genPolls =
                new java.util.concurrent.atomic.AtomicInteger();
        final String body = "Write-Output \"USER_MSG: ok\"";
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("clicked-stop")) {
                stopClicks.incrementAndGet();
                preferEnabled.set(true);
                return nestedValue("clicked-stop");
            }
            if (e.contains("clicked-prefer")) {
                if (!preferEnabled.get()) return nestedValue("disabled");
                preferClicks.incrementAndGet();
                dualMounted.set(false);
                return nestedValue("clicked-prefer");
            }
            if (e.contains("-regenerate")) {
                if (preferEnabled.get()) return nestedValue("ready");
                return nestedValue("waiting");
            }
            if (e.contains("button.send-button")) {
                sendClicks.incrementAndGet();
                return nestedValue("clicked");
            }
            if (e.contains("smrm-card")) {
                if (dualMounted.get()) return nestedValue("2|0|1;2|0|1");
                return nestedValue("no-dual");
            }
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) {
                if (genPolls.get() != 0) return nestedValue("Generation interrupted");
                return nestedValue(body);
            }
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("1");
            if (e.contains("button.stop-button")) {
                if (dualMounted.get()) return nestedValue("1");
                if (genPolls.get() != 0) { genPolls.decrementAndGet(); return nestedValue("1"); }
                return nestedValue("0");
            }
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) {
                if (dualMounted.get()) return nestedValue("1");
                return nestedValue("0");
            }
            if (e.contains("div.chat-response-message-right")) {
                if (dualMounted.get()) return nestedValue("2");
                return nestedValue("1");
            }
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn(body);
        ds.setClipboardService(clip);
        CdpQwen spy = spy(ds);
        doAnswer(inv -> { editCalls.incrementAndGet(); genPolls.set(2); return null; })
                .when(spy).editResendLastUserMessage();
        String result = spy.waitForResponse(30000L);
        assertEquals(body, result);
        assertEquals(1, stopClicks.get(), "stop clicked immediately while both cards still stream");
        assertEquals(1, preferClicks.get(), "prefer clicked once to collapse the interrupted wrapper");
        assertEquals(1, editCalls.get(), "edit-resend invoked exactly once");
        assertEquals(0, sendClicks.get(), "no new sendMessage after the edit-resend");
        assertFalse(dualMounted.get(), "dual wrapper must be collapsed");
        verify(spy, times(1)).editResendLastUserMessage();
    }

    @Test
    void dualCardIsNotFinishedWhileTextIsStillGrowing() {
        CdpQwen.DualFinishTracker tracker = new CdpQwen.DualFinishTracker();
        int len = 10;
        for (int i = 0; i < 12; i++) {
            String snap = "2|0|1;0|" + len + "|1";
            assertEquals(-1, tracker.firstFinished(snap), "growing text must not count as finished");
            len += 7;
        }
    }

    @Test
    void dualCardIsFinishedOnlyAfterSixStablePolls() {
        CdpQwen.DualFinishTracker tracker = new CdpQwen.DualFinishTracker();
        String snap = "2|0|1;0|95|0";
        for (int i = 1; i < CdpQwen.DUAL_STABLE_POLLS; i++) {
            assertEquals(-1, tracker.firstFinished(snap), "stable poll " + i + " must not finish yet");
        }
        assertEquals(1, tracker.firstFinished(snap), "sixth stable poll finishes card 1");
    }

    @Test
    void dualFinishTieBreakPicksLowestIndex() {
        CdpQwen.DualFinishTracker tracker = new CdpQwen.DualFinishTracker();
        String snap = "0|40|0;0|55|0";
        for (int i = 1; i < CdpQwen.DUAL_STABLE_POLLS; i++) {
            assertEquals(-1, tracker.firstFinished(snap));
        }
        assertEquals(0, tracker.firstFinished(snap), "tie must pick the lowest card index");
    }

    @Test
    void waitForResponseFallsBackToCollapseWhenEditResendFails() throws Exception {
        TabSession tab = mock(TabSession.class);
        final java.util.concurrent.atomic.AtomicBoolean dualMounted =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicBoolean preferEnabled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicInteger stopClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger preferClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger editCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger genPolls =
                new java.util.concurrent.atomic.AtomicInteger();
        final String body = "Write-Output \"USER_MSG: ok\"";
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("clicked-stop")) { stopClicks.incrementAndGet(); return nestedValue("clicked-stop"); }
            if (e.contains("clicked-prefer")) {
                if (!preferEnabled.get()) return nestedValue("disabled");
                preferClicks.incrementAndGet();
                dualMounted.set(false);
                return nestedValue("clicked-prefer");
            }
            if (e.contains("-regenerate")) return nestedValue("ready");
            if (e.contains("smrm-card")) {
                if (!dualMounted.get()) return nestedValue("no-dual");
                if (preferEnabled.get()) return nestedValue("0|27|0;0|27|0");
                return nestedValue("2|0|1;2|0|1");
            }
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) {
                if (genPolls.get() != 0) return nestedValue("Generation interrupted");
                return nestedValue(body);
            }
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("1");
            if (e.contains("button.stop-button")) {
                if (dualMounted.get()) return nestedValue("1");
                if (genPolls.get() != 0) { genPolls.decrementAndGet(); return nestedValue("1"); }
                return nestedValue("0");
            }
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) {
                if (dualMounted.get()) return nestedValue("1");
                return nestedValue("0");
            }
            if (e.contains("div.chat-response-message-right")) {
                if (dualMounted.get()) return nestedValue("2");
                return nestedValue("1");
            }
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn(body);
        ds.setClipboardService(clip);
        CdpQwen spy = spy(ds);
        doAnswer(inv -> {
            editCalls.incrementAndGet();
            preferEnabled.set(true);
            genPolls.set(2);
            throw new IllegalStateException("edit composer not available");
        }).when(spy).editResendLastUserMessage();
        String result = spy.waitForResponse(30000L);
        assertEquals(body, result);
        assertEquals(2, stopClicks.get(), "immediate stop plus the fallback stop");
        assertEquals(1, preferClicks.get(), "prefer clicked once by the fallback collapse path");
        assertEquals(2, editCalls.get(), "edit-resend retried up to EDIT_RESEND_TRIES before the fallback");
        assertFalse(dualMounted.get(), "dual wrapper must be collapsed by the fallback");
    }

    @Test
    void quotaBannerThrowsDedicatedQuotaExceededException() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(nestedValue("1"));
        CdpQwen ds = dsWithTab(tab);
        QuotaExceededException ex = assertThrows(QuotaExceededException.class, () -> ds.waitForResponse(5000L));
        assertTrue(ex instanceof IllegalStateException, "must stay an IllegalStateException for existing callers");
        assertTrue(ex.getMessage().contains("quota banner"), "must name quota banner: " + ex.getMessage());
    }

    @Test
    void editResendClicksEditThenSendInsideEditComposer() throws Exception {
        TabSession tab = mock(TabSession.class);
        java.util.List<String> exprs = new java.util.ArrayList<>();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            exprs.add(e);
            if (e.contains("qwpcicon-edit")) return nestedValue("clicked-edit");
            if (e.contains("qwen-edit-content-textarea")) return nestedValue("open");
            if (e.contains("qwen-chat-v2-btn-black")) return nestedValue("clicked-edit-send");
            if (e.contains("response-loading")) return nestedValue("1|1|0");
            if (e.contains("stop-button") && e.contains("exceed-limit-error-card")) return nestedValue("closed|1|0");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.editResendLastUserMessage();
        boolean editClicked = exprs.stream().anyMatch(e -> e.contains("qwpcicon-edit") && e.contains("qwen-chat-message-user"));
        boolean sendScoped = exprs.stream().anyMatch(e -> e.contains("qwen-chat-v2-btn-black") && e.contains("qwen-edit-content"));
        boolean noBottomSend = exprs.stream().noneMatch(e -> e.contains("button.send-button"));
        assertTrue(editClicked, "edit button under last own user message must be clicked");
        assertTrue(sendScoped, "send must be scoped inside the edit composer");
        assertTrue(noBottomSend, "bottom composer send-button must never be used");
        boolean proofChecked = exprs.stream().anyMatch(e -> e.contains("response-loading"));
        assertTrue(proofChecked, "resend must prove that a new generation started");
    }

    @Test
    void dualCardWithDisabledPreferIsNeverFinished() {
        CdpQwen.DualFinishTracker tracker = new CdpQwen.DualFinishTracker();
        for (int i = 0; i < 20; i++) {
            assertEquals(-1, tracker.firstFinished("0|95|1"),
                    "loading 0 plus stable text with a disabled prefer is the thinking phase");
        }
    }

    @Test
    void dualStabilityRestartsWhenPreferBecomesEnabled() {
        CdpQwen.DualFinishTracker tracker = new CdpQwen.DualFinishTracker();
        for (int i = 0; i < 10; i++) {
            assertEquals(-1, tracker.firstFinished("0|95|1"), "disabled prefer must never finish");
        }
        for (int i = 1; i < CdpQwen.DUAL_STABLE_POLLS; i++) {
            assertEquals(-1, tracker.firstFinished("0|95|0"), "eligible poll " + i + " must not finish yet");
        }
        assertEquals(0, tracker.firstFinished("0|95|0"), "sixth eligible poll finishes the card");
    }

    @Test
    void waitForResponseBoundsDualResendsThenThrows() throws Exception {
        TabSession tab = mock(TabSession.class);
        final java.util.concurrent.atomic.AtomicBoolean dualMounted =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicInteger stopClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger preferClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger editCalls =
                new java.util.concurrent.atomic.AtomicInteger();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("clicked-stop")) { stopClicks.incrementAndGet(); return nestedValue("clicked-stop"); }
            if (e.contains("clicked-prefer")) {
                preferClicks.incrementAndGet();
                dualMounted.set(false);
                return nestedValue("clicked-prefer");
            }
            if (e.contains("-regenerate")) return nestedValue("ready");
            if (e.contains("smrm-card")) {
                if (dualMounted.get()) return nestedValue("2|0|1;2|0|1");
                return nestedValue("no-dual");
            }
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) {
                if (dualMounted.get()) return nestedValue("1");
                return nestedValue("0");
            }
            if (e.contains("button.stop-button")) {
                if (dualMounted.get()) return nestedValue("1");
                return nestedValue("0");
            }
            if (e.contains("div.chat-response-message-right")) {
                if (dualMounted.get()) return nestedValue("2");
                return nestedValue("1");
            }
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        CdpQwen spy = spy(ds);
        doAnswer(inv -> {
            editCalls.incrementAndGet();
            dualMounted.set(true);
            return null;
        }).when(spy).editResendLastUserMessage();
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> spy.waitForResponse(8000L));
        assertTrue(ex.getMessage().contains("dual variants did not collapse"),
                "bounded resends must fall back to the collapse path: " + ex.getMessage());
        assertEquals(2, editCalls.get(), "at most DUAL_RESEND_ATTEMPTS edit-resends per wait call");
        assertEquals(2, stopClicks.get(), "one immediate stop per bounded resend cycle");
        assertEquals(2, preferClicks.get(), "one collapse prefer click per bounded resend cycle");
        verify(spy, times(2)).editResendLastUserMessage();
    }

    @Test
    void editResendThrowsWhenNoNewGenerationStarts() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("qwpcicon-edit")) return nestedValue("clicked-edit");
            if (e.contains("qwen-edit-content-textarea")) return nestedValue("open");
            if (e.contains("qwen-chat-v2-btn-black")) return nestedValue("clicked-edit-send");
            if (e.contains("stop-button") && e.contains("exceed-limit-error-card")) return nestedValue("closed|0|0");
            if (e.contains("response-loading")) return nestedValue("1|0|0");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        IllegalStateException ex = assertThrows(IllegalStateException.class, ds::editResendLastUserMessage);
        assertTrue(ex.getMessage().contains("no new generation"), "named error must state no new generation");
    }

    @Test
    void serviceStallClicksRegenerateAtIntervalAndKeepsWaiting() throws Exception {
        TabSession tab = mock(TabSession.class);
        final String err = "Oops! There was an issue connecting to Qwen4-Max.";
        final String answer = "Write-Output \"USER_MSG: recovered after the service stall retry\"";
        final java.util.concurrent.atomic.AtomicInteger regenClicks = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicBoolean recovered = new java.util.concurrent.atomic.AtomicBoolean(false);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.equals("String(1)")) return nestedValue("1");
            if (e.contains("clicked-regenerate")) { regenClicks.incrementAndGet(); recovered.set(true); return nestedValue("clicked-regenerate"); }
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) { if (recovered.get()) return nestedValue(answer); return nestedValue(err); }
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("0");
            if (e.contains("button.stop-button")) return nestedValue("0");
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) return nestedValue("0");
            if (e.contains("div.chat-response-message-right")) return nestedValue("1");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.setStallRegenIntervalForTest(1000L);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn(answer);
        ds.setClipboardService(clip);
        String result = ds.waitForResponse(30000L);
        assertEquals(answer, result);
        assertTrue(regenClicks.get() >= 1, "a stalled service state must click regenerate at the interval");
    }

    @Test
    void serviceStallNeverRegeneratesWhileGenerationInFlight() throws Exception {
        TabSession tab = mock(TabSession.class);
        final java.util.concurrent.atomic.AtomicInteger regenClicks = new java.util.concurrent.atomic.AtomicInteger();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.equals("String(1)")) return nestedValue("1");
            if (e.contains("clicked-regenerate")) { regenClicks.incrementAndGet(); return nestedValue("clicked-regenerate"); }
            if (e.contains("button.stop-button")) return nestedValue("1");
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) return nestedValue("0");
            if (e.contains("div.chat-response-message-right")) return nestedValue("1");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.setStallRegenIntervalForTest(100L);
        assertThrows(java.util.concurrent.TimeoutException.class, () -> ds.waitForResponse(1200L));
        assertEquals(0, regenClicks.get(), "no regenerate while a generation is in flight");
    }

    @Test
    void serviceStallNeverRegeneratesWhenLastSlotHasCodeBlock() throws Exception {
        TabSession tab = mock(TabSession.class);
        final String signal = "Done";
        final String body = "Write-Output \"USER_MSG: code answer\"";
        final java.util.concurrent.atomic.AtomicInteger regenClicks = new java.util.concurrent.atomic.AtomicInteger();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.equals("String(1)")) return nestedValue("1");
            if (e.contains("clicked-regenerate")) { regenClicks.incrementAndGet(); return nestedValue("clicked-regenerate"); }
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) return nestedValue(signal);
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("1");
            if (e.contains("button.stop-button")) return nestedValue("0");
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) return nestedValue("0");
            if (e.contains("div.chat-response-message-right")) return nestedValue("1");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.setStallRegenIntervalForTest(100L);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn(body);
        ds.setClipboardService(clip);
        String result = ds.waitForResponse(30000L);
        assertEquals(body, result);
        assertEquals(0, regenClicks.get(), "a code-block answer is complete, not a service stall");
    }

    @Test
    void serviceStallRegenerateRetriesAreBounded() throws Exception {
        TabSession tab = mock(TabSession.class);
        final String err = "Oops! There was an issue connecting to Qwen4-Max.";
        final java.util.concurrent.atomic.AtomicInteger regenClicks = new java.util.concurrent.atomic.AtomicInteger();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.equals("String(1)")) return nestedValue("1");
            if (e.contains("clicked-regenerate")) { regenClicks.incrementAndGet(); return nestedValue("clicked-regenerate"); }
            if (e.contains("[code-present]")) return nestedValue(err);
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("0");
            if (e.contains("button.stop-button")) return nestedValue("0");
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) return nestedValue("0");
            if (e.contains("div.chat-response-message-right")) return nestedValue("1");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.setStallRegenIntervalForTest(300L);
        java.util.concurrent.TimeoutException ex = assertThrows(java.util.concurrent.TimeoutException.class,
                () -> ds.waitForResponse(1500L));
        assertTrue(ex.getMessage().contains("did not stabilize"), "exhausted retries still end with the named timeout");
        assertEquals(6, regenClicks.get(), "stall regenerate retries are bounded by SERVICE_STALL_REGEN_TRIES");
    }

    @Test
    void serviceStallClicksRegenerateWhenAssistantSlotStaysEmpty() throws Exception {
        TabSession tab = mock(TabSession.class);
        final String answer = "Write-Output \"USER_MSG: recovered after an empty-slot service stall\"";
        final java.util.concurrent.atomic.AtomicInteger regenClicks = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicBoolean recovered = new java.util.concurrent.atomic.AtomicBoolean(false);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.equals("String(1)")) return nestedValue("1");
            if (e.contains("clicked-regenerate")) { regenClicks.incrementAndGet(); recovered.set(true); return nestedValue("clicked-regenerate"); }
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) { if (recovered.get()) return nestedValue(answer); return nestedValue(""); }
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("0");
            if (e.contains("button.stop-button")) return nestedValue("0");
            if (e.contains("exceed-limit-error-card")) return nestedValue("0");
            if (e.contains("qwen-chat-message-dual-message")) return nestedValue("0");
            if (e.contains("div.chat-response-message-right")) return nestedValue("1");
            return nestedValue("1");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.setStallRegenIntervalForTest(300L);
        ClipboardService clip = mock(ClipboardService.class);
        final String[] sentinel = new String[1];
        doAnswer(inv -> { sentinel[0] = inv.getArgument(0); return null; }).when(clip).setText(anyString());
        when(clip.getTextWithRetry()).thenAnswer(inv -> sentinel[0]);
        when(clip.getText()).thenReturn(answer);
        ds.setClipboardService(clip);
        String result = ds.waitForResponse(30000L);
        assertEquals(answer, result);
        assertTrue(regenClicks.get() >= 1, "an empty assistant slot with no generation in flight must click regenerate");
    }
}
