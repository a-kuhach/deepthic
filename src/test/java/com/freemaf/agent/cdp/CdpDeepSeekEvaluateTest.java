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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runtime.evaluate unwrapping plus the Qwen login/identity contract (step 1.1.3).
 * Login is decided solely by LOGIN_MARKER; the DeepSeek URL-keyword heuristic is gone,
 * so checkLoggedIn issues exactly one Runtime.evaluate.
 */
class CdpDeepSeekEvaluateTest {
    private static final ObjectMapper M = new ObjectMapper();
    private CdpDeepSeek dsWithTab(TabSession tab) throws Exception {
        CdpSession session = mock(CdpSession.class);
        CdpDeepSeek ds = new CdpDeepSeek(session, null);
        Field f = CdpDeepSeek.class.getDeclaredField("activeTab");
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
}
