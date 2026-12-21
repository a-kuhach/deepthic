package com.freemaf.agent.cdp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Attach contract after the drag and drop rewrite. The file is delivered by CDP
 * Input.dispatchDragEvent at the composer centre; the React drop handler presence is
 * an explicit precondition; visibility requires a NEW card with no upload indicator.
 * There is no file picker and no DOM.setFileInputFiles in this path.
 */
class CdpAttachFallbackTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String POINT = "{\"x\":844.5,\"y\":426.5}";
    private static final String READY = "{\"cards\":1,\"loading\":0,\"text\":\"probe.txt\"}";
    private static final String BUSY = "{\"cards\":1,\"loading\":1,\"text\":\"probe.txt\"}";
    private static final String READY_MULTI = "{\"cards\":2,\"loading\":0,\"text\":\"a.txtb.txt\"}";
    private static final String BUSY_MULTI = "{\"cards\":2,\"loading\":1,\"text\":\"a.txtb.txt\"}";

    /** Reply carrying the value at both wrapper depths used by the evaluate seam. */
    private static ObjectNode valueResp(String val) {
        ObjectNode resp = MAPPER.createObjectNode();
        ObjectNode r = resp.putObject("result");
        r.put("value", val);
        r.putObject("result").put("value", val);
        return resp;
    }

    private static ObjectNode okResp() {
        ObjectNode resp = MAPPER.createObjectNode();
        resp.putObject("result");
        return resp;
    }

    @SuppressWarnings("rawtypes")
    private static String exprOf(Map params) {
        return String.valueOf(params.get("expression"));
    }

    private static CdpQwen facade(TabSession tab) throws Exception {
        CdpSession session = Mockito.mock(CdpSession.class);
        LoginFallbackHandler login = Mockito.mock(LoginFallbackHandler.class);
        CdpQwen qwen = new CdpQwen(session, login);
        Field f = CdpQwen.class.getDeclaredField("activeTab");
        f.setAccessible(true);
        f.set(qwen, tab);
        return qwen;
    }

    @SuppressWarnings("rawtypes")
    private static TabSession dragTab(AtomicInteger visCalls) {
        TabSession tab = Mockito.mock(TabSession.class);
        when(tab.send(eq("Input.dispatchDragEvent"), any())).thenReturn(okResp());
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            String expr = exprOf((Map) inv.getArgument(1));
            if (expr.contains("__reactProps$")) return valueResp(POINT);
            if (expr.contains("cards")) {
                int n = visCalls.incrementAndGet();
                if (n == 1) return valueResp(BUSY);
                return valueResp(READY);
            }
            return valueResp("0");
        });
        return tab;
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachFileDragDropsFileOnComposer() throws Exception {
        AtomicInteger visCalls = new AtomicInteger();
        TabSession tab = dragTab(visCalls);
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s164-drag", ".txt");
        Files.writeString(file, "x");
        try {
            qwen.attachFile(file);
        } finally {
            Files.deleteIfExists(file);
        }
        ArgumentCaptor<Map> cap = ArgumentCaptor.forClass(Map.class);
        verify(tab, times(3)).send(eq("Input.dispatchDragEvent"), cap.capture());
        List<Map> sent = cap.getAllValues();
        assertEquals("dragEnter", sent.get(0).get("type"));
        assertEquals("dragOver", sent.get(1).get("type"));
        assertEquals("drop", sent.get(2).get("type"));
        Map data = (Map) sent.get(2).get("data");
        assertEquals(List.of(file.toAbsolutePath().toString()), data.get("files"));
        assertEquals(List.of(), data.get("items"));
        assertEquals(Integer.valueOf(1), data.get("dragOperationsMask"));
        assertEquals(844.5, ((Number) sent.get(2).get("x")).doubleValue(), 0.001);
        assertEquals(426.5, ((Number) sent.get(2).get("y")).doubleValue(), 0.001);
        verify(tab, never()).send(eq("DOM.setFileInputFiles"), any());
        verify(tab, never()).send(eq("Page.setInterceptFileChooserDialog"), any());
        verify(tab, never()).send(eq("DOM.getDocument"), any());
    }

    @Test
    void attachFileWaitsUntilUploadIndicatorsClear() throws Exception {
        AtomicInteger visCalls = new AtomicInteger();
        TabSession tab = dragTab(visCalls);
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s164-drag-wait", ".txt");
        Files.writeString(file, "y");
        try {
            qwen.attachFile(file);
        } finally {
            Files.deleteIfExists(file);
        }
        assertTrue(visCalls.get() > 1, "visibility must poll until loading clears: " + visCalls.get());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachFileThrowsWhenDragDispatchFails() throws Exception {
        TabSession tab = Mockito.mock(TabSession.class);
        ObjectNode err = MAPPER.createObjectNode();
        err.putObject("error").put("message", "drag dispatch rejected");
        when(tab.send(eq("Input.dispatchDragEvent"), any())).thenReturn(err);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            String expr = exprOf((Map) inv.getArgument(1));
            if (expr.contains("__reactProps$")) return valueResp(POINT);
            return valueResp("0");
        });
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s164-drag-err", ".txt");
        Files.writeString(file, "z");
        try {
            CdpAttachException ex = assertThrows(CdpAttachException.class, () -> qwen.attachFile(file));
            assertTrue(String.valueOf(ex.getMessage()).contains("dragEnter"), "stage message: " + ex.getMessage());
        } finally {
            Files.deleteIfExists(file);
        }
        verify(tab, never()).send(eq("DOM.setFileInputFiles"), any());
        verify(tab, never()).send(eq("Page.setInterceptFileChooserDialog"), any());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachExpressionsUseStructuralDropHandlerAndCardSignal() throws Exception {
        AtomicInteger visCalls = new AtomicInteger();
        TabSession tab = dragTab(visCalls);
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s164-drag-expr", ".txt");
        Files.writeString(file, "e");
        try {
            qwen.attachFile(file);
        } finally {
            Files.deleteIfExists(file);
        }
        ArgumentCaptor<Map> cap = ArgumentCaptor.forClass(Map.class);
        verify(tab, atLeastOnce()).send(eq("Runtime.evaluate"), cap.capture());
        String dropExpr = "";
        String visExpr = "";
        for (Object o : cap.getAllValues()) {
            String e = exprOf((Map) o);
            if (e.contains("__reactProps$")) dropExpr = e;
            if (e.contains("cards")) visExpr = e;
        }
        assertTrue(dropExpr.contains("onDrop"), "drop handler check missing");
        assertTrue(dropExpr.contains("onDragOver"), "dragover handler check missing");
        assertTrue(dropExpr.contains("textarea.message-input-textarea"), "composer selector missing");
        assertFalse(dropExpr.contains("input[type=file]"), "idle file input must not be used");
        assertTrue(visExpr.contains("div.file-card-list"), "card selector missing");
        assertTrue(visExpr.contains("loading"), "upload indicator check missing");
        assertTrue(visExpr.contains("toast-error"), "rejection toast check missing");
    }

    @Test
    void attachFileRejectsNonRegularFile() throws Exception {
        TabSession tab = Mockito.mock(TabSession.class);
        CdpQwen qwen = facade(tab);
        Path dir = Files.createTempDirectory("s164-drag-dir");
        try {
            assertThrows(CdpAttachException.class, () -> qwen.attachFile(dir));
        } finally {
            Files.deleteIfExists(dir);
        }
        verify(tab, never()).send(eq("Input.dispatchDragEvent"), any());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachFileFailsFastOnSiteRejectionToast() throws Exception {
        TabSession tab = Mockito.mock(TabSession.class);
        when(tab.send(eq("Input.dispatchDragEvent"), any())).thenReturn(okResp());
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            String expr = exprOf((Map) inv.getArgument(1));
            if (expr.contains("__reactProps$")) return valueResp(POINT);
            if (expr.contains("cards")) {
                return valueResp("{\"cards\":0,\"loading\":0,\"err\":1,\"errText\":\"unsupported type\"}");
            }
            return valueResp("0");
        });
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s164-drag-toast", ".txt");
        Files.writeString(file, "t");
        long t0 = System.currentTimeMillis();
        try {
            CdpAttachException ex = assertThrows(CdpAttachException.class, () -> qwen.attachFile(file));
            assertTrue(String.valueOf(ex.getMessage()).contains("rejected"), "message: " + ex.getMessage());
            assertTrue(System.currentTimeMillis() - t0 < 5000L, "must fail fast, not burn the cap");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachFileDetectsSecondCardInsideTheSameContainer() throws Exception {
        AtomicInteger visCalls = new AtomicInteger();
        TabSession tab = Mockito.mock(TabSession.class);
        when(tab.send(eq("Input.dispatchDragEvent"), any())).thenReturn(okResp());
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            String expr = exprOf((Map) inv.getArgument(1));
            if (expr.contains("__reactProps$")) return valueResp(POINT);
            if (expr.contains("children.length")) return valueResp("1");
            if (expr.contains("cards")) {
                int n = visCalls.incrementAndGet();
                if (n == 1) return valueResp(BUSY_MULTI);
                return valueResp(READY_MULTI);
            }
            return valueResp("0");
        });
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s6d81-multi", ".txt");
        Files.writeString(file, "m");
        try {
            qwen.attachFile(file);
        } finally {
            Files.deleteIfExists(file);
        }
        assertTrue(visCalls.get() >= 1, "second card must be observed: " + visCalls.get());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachExpressionsCountContainerChildrenNotTheContainerItself() throws Exception {
        AtomicInteger visCalls = new AtomicInteger();
        TabSession tab = dragTab(visCalls);
        CdpQwen qwen = facade(tab);
        Path file = Files.createTempFile("s6d81-expr", ".txt");
        Files.writeString(file, "c");
        try {
            qwen.attachFile(file);
        } finally {
            Files.deleteIfExists(file);
        }
        ArgumentCaptor<Map> cap = ArgumentCaptor.forClass(Map.class);
        verify(tab, atLeastOnce()).send(eq("Runtime.evaluate"), cap.capture());
        String countExpr = "";
        String visExpr = "";
        for (Object o : cap.getAllValues()) {
            String e = exprOf((Map) o);
            if (e.contains("children.length")) countExpr = e;
            if (e.contains("cards")) visExpr = e;
        }
        assertTrue(countExpr.contains("document.querySelector("), "count must resolve the container once");
        assertTrue(countExpr.contains("div.file-card-list"), "container selector missing");
        assertTrue(countExpr.contains("children.length"), "count must count child cards");
        assertFalse(countExpr.contains("querySelectorAll"), "counting containers always yields one");
        assertTrue(visExpr.contains("ct.children"), "readiness must iterate child cards");
        assertFalse(visExpr.contains("var cs=document.querySelectorAll"), "readiness must not collect containers");
    }
}
