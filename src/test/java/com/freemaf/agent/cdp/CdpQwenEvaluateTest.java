package com.freemaf.agent.cdp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runtime.evaluate unwrapping plus the Qwen login/identity contract (step 1.1.3).
 * Login is decided solely by LOGIN_MARKER; the legacy URL-keyword heuristic is gone,
 * so checkLoggedIn issues exactly one Runtime.evaluate.
 */
class CdpQwenEvaluateTest {
    private static final ObjectMapper M = new ObjectMapper();
    private CdpQwen dsWithTab(TabSession tab) throws Exception {
        CdpSession session = mock(CdpSession.class);
        CdpQwen ds = new CdpQwen(session, null);
        Field f = CdpQwen.class.getDeclaredField("activeTab");
        f.setAccessible(true);
        f.set(ds, tab);
        return ds;
    }

    @Test
    void evaluateReturnsValueFromNestedResultResultValue() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{\"result\":{\"type\":\"string\",\"value\":\"PONG\"}}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("PONG", dsWithTab(tab).evaluate("expr"));
    }

    @Test
    void evaluateReturnsFlatValueFromLegacyResultValue() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{\"type\":\"string\",\"value\":\"1\"}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("1", dsWithTab(tab).evaluate("expr"));
    }

    @Test
    void evaluatePrefersNestedOverFlatWhenBothPresent() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{\"type\":\"string\",\"value\":\"flat\",\"result\":{\"type\":\"string\",\"value\":\"nested\"}}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("nested", dsWithTab(tab).evaluate("expr"));
    }

    @Test
    void evaluateReturnsEmptyStringWhenValueMissing() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{\"result\":{\"type\":\"undefined\"}}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("", dsWithTab(tab).evaluate("void 0"));
    }

    @Test
    void evaluateReturnsEmptyStringOnMissingResultResult() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("", dsWithTab(tab).evaluate("void 0"));
    }

    @Test
    void checkLoggedInTrueWhenLoginMarkerPresent() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode marker = M.readTree("{\"id\":1,\"result\":{\"result\":{\"type\":\"string\",\"value\":\"true\"}}}");
        java.util.concurrent.atomic.AtomicReference<String> seen = new java.util.concurrent.atomic.AtomicReference<>("");
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            java.util.Map<?, ?> p = inv.getArgument(1);
            seen.set(String.valueOf(p.get("expression")));
            return marker;
        });
        assertTrue(dsWithTab(tab).checkLoggedIn());
        assertTrue(seen.get().contains("div.user-content"), "expression must query the login marker: " + seen.get());
        assertFalse(seen.get().contains("location.href"), "URL heuristic must be gone: " + seen.get());
        verify(tab, times(1)).send(eq("Runtime.evaluate"), any());
    }

    @Test
    void checkLoggedInFalseWhenLoginMarkerAbsent() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode marker = M.readTree("{\"id\":1,\"result\":{\"result\":{\"type\":\"string\",\"value\":\"false\"}}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(marker);
        assertFalse(dsWithTab(tab).checkLoggedIn());
        verify(tab, times(1)).send(eq("Runtime.evaluate"), any());
    }

    @Test
    void checkLoggedInFalseWhenEvaluateFails() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenThrow(new RuntimeException("tab closed"));
        assertFalse(dsWithTab(tab).checkLoggedIn());
    }

    @Test
    void readNicknameReturnsTrimmedText() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{\"result\":{\"type\":\"string\",\"value\":\"  Seventeen  \"}}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("Seventeen", dsWithTab(tab).readNickname());
    }

    @Test
    void readNicknameReturnsEmptyWhenAbsent() throws Exception {
        TabSession tab = mock(TabSession.class);
        JsonNode resp = M.readTree("{\"id\":1,\"result\":{\"result\":{\"type\":\"string\",\"value\":\"\"}}}");
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(resp);
        assertEquals("", dsWithTab(tab).readNickname());
    }
    private record ModelFixture(String initial, String target, int picksRequired, boolean submenu) {}

    private record ModelProbe(java.util.concurrent.atomic.AtomicInteger optionClicks,
                              java.util.concurrent.atomic.AtomicBoolean pickerOpen,
                              java.util.concurrent.atomic.AtomicBoolean expanded) {}

    private static JsonNode strResp(String v) {
        com.fasterxml.jackson.databind.node.ObjectNode inner = M.createObjectNode();
        inner.put("type", "string");
        inner.put("value", v);
        com.fasterxml.jackson.databind.node.ObjectNode res = M.createObjectNode();
        res.set("result", inner);
        com.fasterxml.jackson.databind.node.ObjectNode root = M.createObjectNode();
        root.put("id", 1);
        root.set("result", res);
        return root;
    }

    /** Expression-dispatched model-picker mock: every reply is chosen by the evaluated expression. */
    private TabSession modelTab(ModelFixture f, ModelProbe probe) throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            java.util.Map<?, ?> p = inv.getArgument(1);
            String e = String.valueOf(p.get("expression"));
            if (e.contains("sidebar-entry-fixed-list__item")) return strResp("2|3");
            if (e.contains("message-input-textarea")) return strResp("{\"x\":400,\"y\":600}");
            if (e.contains("wms-list__name-text")) {
                if (e.contains("JSON.stringify")) {
                    if (f.submenu() && !probe.expanded().get()) return strResp("");
                    return strResp("{\"x\":200,\"y\":300}");
                }
                return strResp(f.target());
            }
            if (e.contains("wms-more-entry")) {
                if (probe.pickerOpen().get()) return strResp("{\"x\":300,\"y\":400}");
                return strResp("");
            }
            if (e.contains("role=option")) {
                if (probe.pickerOpen().get()) return strResp("3");
                return strResp("0");
            }
            if (e.contains("wms-trigger")) {
                if (e.contains("JSON.stringify")) return strResp("{\"x\":100,\"y\":50}");
                if (probe.optionClicks().get() >= f.picksRequired()) return strResp(f.target());
                return strResp(f.initial());
            }
            return strResp("");
        });
        when(tab.send(eq("Input.dispatchMouseEvent"), any())).thenAnswer(inv -> {
            java.util.Map<?, ?> p = inv.getArgument(1);
            String t = String.valueOf(p.get("type"));
            double x = ((Number) p.get("x")).doubleValue();
            if ("mousePressed".equals(t) && x == 100.0) probe.pickerOpen().set(true);
            if ("mousePressed".equals(t) && x == 400.0) probe.pickerOpen().set(false);
            if ("mousePressed".equals(t) && x == 200.0) probe.optionClicks().incrementAndGet();
            if ("mousePressed".equals(t) && x == 300.0) probe.expanded().set(true);
            return M.readTree("{}");
        });
        return tab;
    }

    @Test
    void ensureModelExpandsSubmenuWhenRowAbsent() throws Exception {
        java.util.concurrent.atomic.AtomicInteger clicks = new java.util.concurrent.atomic.AtomicInteger();
        ModelProbe probe = new ModelProbe(clicks, new java.util.concurrent.atomic.AtomicBoolean(false),
                new java.util.concurrent.atomic.AtomicBoolean(false));
        TabSession tab = modelTab(new ModelFixture("Qwen4-Max", "Qwen3.8-Omni-Flash", 1, true), probe);
        assertTrue(dsWithTab(tab).ensureModel("Qwen3.8-Omni-Flash"));
        assertEquals(1, clicks.get());
        assertTrue(probe.expanded().get());
        verify(tab, never()).send(eq("Input.dispatchKeyEvent"), any());
    }

    @Test
    void ensureModelDoesNotExpandWhenRowPresent() throws Exception {
        java.util.concurrent.atomic.AtomicInteger clicks = new java.util.concurrent.atomic.AtomicInteger();
        ModelProbe probe = new ModelProbe(clicks, new java.util.concurrent.atomic.AtomicBoolean(false),
                new java.util.concurrent.atomic.AtomicBoolean(false));
        TabSession tab = modelTab(new ModelFixture("Qwen3.7-Plus", "Qwen4-Max", 1, false), probe);
        assertTrue(dsWithTab(tab).ensureModel("Qwen4-Max"));
        assertEquals(1, clicks.get());
        assertEquals(false, probe.expanded().get());
    }

    @Test
    void ensureModelSkipsWhenAlreadySelected() throws Exception {
        java.util.concurrent.atomic.AtomicInteger clicks = new java.util.concurrent.atomic.AtomicInteger();
        ModelProbe probe = new ModelProbe(clicks, new java.util.concurrent.atomic.AtomicBoolean(false), new java.util.concurrent.atomic.AtomicBoolean(false));
        TabSession tab = modelTab(new ModelFixture("Qwen4-Max", "Qwen4-Max", 1, false), probe);
        assertTrue(dsWithTab(tab).ensureModel("Qwen4-Max"));
        assertEquals(0, clicks.get());
        verify(tab, times(1)).send(eq("Runtime.evaluate"), any());
        verify(tab, never()).send(eq("Input.dispatchMouseEvent"), any());
    }

    @Test
    void ensureModelSelectsWhenDifferentAndNeverDispatchesKeyEvents() throws Exception {
        java.util.concurrent.atomic.AtomicInteger clicks = new java.util.concurrent.atomic.AtomicInteger();
        ModelProbe probe = new ModelProbe(clicks, new java.util.concurrent.atomic.AtomicBoolean(false), new java.util.concurrent.atomic.AtomicBoolean(false));
        TabSession tab = modelTab(new ModelFixture("Qwen3.7-Plus", "Qwen4-Max", 1, false), probe);
        assertTrue(dsWithTab(tab).ensureModel("Qwen4-Max"));
        assertEquals(1, clicks.get());
        verify(tab, atLeastOnce()).send(eq("Input.dispatchMouseEvent"), any());
        verify(tab, never()).send(eq("Input.dispatchKeyEvent"), any());
    }

    @Test
    void ensureModelRepicksWhenFirstPickResets() throws Exception {
        java.util.concurrent.atomic.AtomicInteger clicks = new java.util.concurrent.atomic.AtomicInteger();
        ModelProbe probe = new ModelProbe(clicks, new java.util.concurrent.atomic.AtomicBoolean(false), new java.util.concurrent.atomic.AtomicBoolean(false));
        TabSession tab = modelTab(new ModelFixture("Qwen3.7-Plus", "Qwen4-Max", 2, false), probe);
        assertTrue(dsWithTab(tab).ensureModel("Qwen4-Max"));
        assertEquals(2, clicks.get(), "the reset first pick must be retried");
        verify(tab, never()).send(eq("Input.dispatchKeyEvent"), any());
    }

    @Test
    void readCurrentModelReturnsEmptyWhenNoCandidateHasText() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(strResp(""));
        assertEquals("", dsWithTab(tab).readCurrentModel());
    }

    @Test
    void triggerScanExprRequiresTextAndWidthAndNoLocalizedLabel() {
        String e = CdpQwen.triggerScanExpr();
        assertTrue(e.contains("querySelectorAll"), "must scan every candidate: " + e);
        assertTrue(e.contains("[class*=wms-trigger]"), "trigger selector missing: " + e);
        assertTrue(e.contains("getBoundingClientRect"), "width check missing: " + e);
        assertTrue(e.contains(".trim()"), "text must be trimmed: " + e);
        assertFalse(e.contains("aria-label"), "localized label must not be used: " + e);
    }

    @Test
    void modelStableRequiresNConsecutiveMatches() {
        assertFalse(CdpQwen.modelStable(7, 8));
        assertTrue(CdpQwen.modelStable(8, 8));
        assertTrue(CdpQwen.modelStable(9, 8));
        assertFalse(CdpQwen.modelStable(0, 0));
        assertFalse(CdpQwen.modelStable(5, 0));
    }
}

