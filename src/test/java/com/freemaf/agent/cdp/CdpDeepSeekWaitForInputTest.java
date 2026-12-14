package com.freemaf.agent.cdp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CdpDeepSeekWaitForInputTest {

    private static final ObjectMapper M = new ObjectMapper();

    private CdpDeepSeek dsWithTab(TabSession tab) throws Exception {
        CdpSession session = mock(CdpSession.class);
        CdpDeepSeek ds = new CdpDeepSeek(session, null);
        Field f = CdpDeepSeek.class.getDeclaredField("activeTab");
        f.setAccessible(true);
        f.set(ds, tab);
        return ds;
    }

    private static JsonNode nestedValue(String value) {
        ObjectNode root = M.createObjectNode();
        ObjectNode r1 = root.putObject("result");
        ObjectNode r2 = r1.putObject("result");
        r2.put("type", "string").put("value", value);
        return root;
    }

    @Test
    void waitForInputSucceedsImmediatelyOnQwenComposer() throws Exception {
        TabSession tab = mock(TabSession.class);
        AtomicReference<String> firstExpr = new AtomicReference<>();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map<String, Object> p = inv.getArgument(1);
            String expr = String.valueOf(p.get("expression"));
            firstExpr.compareAndSet(null, expr);
            return nestedValue("true");
        });
        dsWithTab(tab).waitForInput(2000L);
        String expr = firstExpr.get();
        assertTrue(expr != null && expr.contains("textarea.message-input-textarea"), "must query the Qwen composer: " + expr);
        assertFalse(expr.contains("textarea[name=search]"), "legacy DeepSeek composer selector must be gone: " + expr);
    }

    @Test
    void waitForInputTimeoutMessageContainsGenericDiagnostic() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(nestedValue("false"));
        TimeoutException ex = assertThrows(TimeoutException.class, () -> dsWithTab(tab).waitForInput(300L));
        String msg = ex.getMessage() == null ? "" : ex.getMessage();
        assertTrue(msg.contains("url="), "message should contain url=, got: " + msg);
        assertTrue(msg.contains("title="), "message should contain title=, got: " + msg);
        assertTrue(msg.contains("readyState="), "message should contain readyState=, got: " + msg);
        assertTrue(msg.contains("hasAnswer="), "message should contain hasAnswer=, got: " + msg);
        assertTrue(msg.contains("bodyLen="), "message should contain bodyLen=, got: " + msg);
        assertFalse(msg.contains("hasMarkdown"), "legacy hasMarkdown diagnostic must be gone: " + msg);
        assertFalse(msg.contains("CloudFront"), "DeepSeek-specific advice must be gone: " + msg);
        assertFalse(msg.contains("deepseek"), "DeepSeek-specific advice must be gone: " + msg);
    }
}
