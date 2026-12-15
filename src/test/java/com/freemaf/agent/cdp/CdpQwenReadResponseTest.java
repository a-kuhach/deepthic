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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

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
    void waitForResponseCollapsesDualThenExtracts() throws Exception {
        TabSession tab = mock(TabSession.class);
        final java.util.concurrent.atomic.AtomicBoolean dualMounted =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicInteger stopClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger preferClicks =
                new java.util.concurrent.atomic.AtomicInteger();
        final String body = "Write-Output \"USER_MSG: ok\"";
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("clicked-stop")) { stopClicks.incrementAndGet(); return nestedValue("clicked-stop"); }
            if (e.contains("clicked-prefer")) {
                preferClicks.incrementAndGet();
                dualMounted.set(false);
                return nestedValue("clicked-prefer");
            }
            if (e.contains("smrm-card")) {
                if (dualMounted.get()) return nestedValue("2|0|1;0|27|0");
                return nestedValue("no-dual");
            }
            if (e.contains("getBoundingClientRect")) return nestedValue("{\"x\":120.5,\"y\":80.5}");
            if (e.contains("blocks")) return nestedValue("{\"blocks\":1,\"copies\":1}");
            if (e.contains("[code-present]")) return nestedValue(body);
            if (e.contains("pre.qwen-markdown-code")) return nestedValue("1");
            if (e.contains("button.stop-button")) return nestedValue("0");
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
        String result = ds.waitForResponse(30000L);
        assertEquals(body, result);
        assertEquals(1, stopClicks.get(), "stop clicked once during dual collapse");
        assertEquals(1, preferClicks.get(), "prefer clicked once during dual collapse");
        assertFalse(dualMounted.get(), "dual wrapper must be collapsed");
    }
}
