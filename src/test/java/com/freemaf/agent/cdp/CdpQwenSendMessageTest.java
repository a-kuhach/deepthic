package com.freemaf.agent.cdp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import com.freemaf.agent.AgentConstants;
import com.freemaf.agent.ContextPackager;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * S2.2 / AUD-51: CdpQwen.sendMessage must reject null/blank prompts loudly
 * instead of silently dispatching an empty message.
 * S1 chunk1 step 1.3.2: the send action is a button.send-button click, never an Enter key dispatch.
 */
class CdpQwenSendMessageTest {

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

    private static String payloadOf(String setterExpr) {
        // +1 and -1 skip the delimiters of the single-quoted JS literal carrying the prompt.
        int open = setterExpr.indexOf("ns.call(el,") + "ns.call(el,".length() + 1;
        int close = setterExpr.indexOf(");el.dispatchEvent", open) - 1;
        return setterExpr.substring(open, close);
    }

    @Test
    void nullPromptIsRejected() throws Exception {
        CdpQwen ds = dsWithTab(mock(TabSession.class));
        assertThrows(IllegalArgumentException.class, () -> ds.sendMessage(null));
    }

    @Test
    void blankPromptIsRejected() throws Exception {
        CdpQwen ds = dsWithTab(mock(TabSession.class));
        assertThrows(IllegalArgumentException.class, () -> ds.sendMessage(""));
        assertThrows(IllegalArgumentException.class, () -> ds.sendMessage("   "));
        assertThrows(IllegalArgumentException.class, () -> ds.sendMessage("\t\n  "));
    }

    @Test
    void validPromptDoesNotFireGuard() throws Exception {
        TabSession tab = mock(TabSession.class);
        when(tab.send(eq("Runtime.evaluate"), any())).thenReturn(nestedValue(""));
        CdpQwen ds = dsWithTab(tab);
        try {
            ds.sendMessage("hello world");
        } catch (IllegalArgumentException iae) {
            throw new AssertionError("guard fired on non-blank prompt: " + iae.getMessage(), iae);
        } catch (Exception ignored) {
            // acceptable: e.g. IllegalStateException if mocked textarea never clears
        }
    }

    @Test
    void sendClicksSendButtonAndNeverDispatchesEnter() throws Exception {
        TabSession tab = mock(TabSession.class);
        AtomicBoolean sawSendButton = new AtomicBoolean(false);
        AtomicInteger valueReads = new AtomicInteger();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map<String, Object> p = inv.getArgument(1);
            String expr = String.valueOf(p.get("expression"));
            if (expr.equals("String(1)")) return nestedValue("1");
            if (expr.contains("button.send-button")) {
                sawSendButton.set(true);
                return nestedValue("clicked");
            }
            if (expr.contains(".value) || ")) {
                return nestedValue(valueReads.incrementAndGet() == 1 ? "hello" : "");
            }
            return nestedValue("");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.sendMessage("hello");
        assertTrue(sawSendButton.get(), "send must click button.send-button");
        verify(tab, never()).send(eq("Input.dispatchKeyEvent"), any());
    }

    @Test
    void safeCapEqualsSharedPromptBudget() {
        assertEquals(AgentConstants.PROMPT_SAFE_CAP_CHARS, CdpQwen.SAFE_CAP);
        assertEquals(120000, CdpQwen.SAFE_CAP);
    }

    @Test
    void overCapSendCarriesExplicitTruncationMarker() throws Exception {
        TabSession tab = mock(TabSession.class);
        String original = "x".repeat(CdpQwen.SAFE_CAP + 9000);
        String[] captured = new String[1];
        AtomicInteger valueReads = new AtomicInteger();
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map<String, Object> p = inv.getArgument(1);
            String expr = String.valueOf(p.get("expression"));
            if (expr.equals("String(1)")) return nestedValue("1");
            if (expr.contains("button.send-button")) return nestedValue("clicked");
            if (expr.contains("ns.call(el,")) {
                captured[0] = expr;
                return nestedValue("setter-" + payloadOf(expr).length());
            }
            if (expr.contains(".value) || ")) {
                if (valueReads.incrementAndGet() == 1 && captured[0] != null) {
                    return nestedValue(payloadOf(captured[0]));
                }
                return nestedValue("");
            }
            return nestedValue("");
        });
        CdpQwen ds = dsWithTab(tab);
        ds.sendMessage(original);
        assertTrue(captured[0] != null, "the native setter expression must be evaluated");
        String payload = payloadOf(captured[0]);
        int reserve = ContextPackager.truncationMarkerTail(original.length()).length();
        int kept = Math.max(0, CdpQwen.SAFE_CAP - reserve);
        String marker = ContextPackager.truncationMarkerTail(original.length() - kept);
        assertEquals(original.substring(0, kept) + marker, payload);
        assertTrue(payload.contains(marker), "the over-cap send must carry the truncation marker");
        assertTrue(payload.length() <= CdpQwen.SAFE_CAP, "the payload must stay at or below SAFE_CAP");
    }
}
