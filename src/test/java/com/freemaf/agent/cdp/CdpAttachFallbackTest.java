
package com.freemaf.agent.cdp;



import com.fasterxml.jackson.databind.JsonNode;

import com.fasterxml.jackson.databind.ObjectMapper;

import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.mockito.Mockito;



import java.lang.reflect.Field;

import java.nio.file.Files;

import java.nio.file.Path;

import java.util.Map;

import java.util.concurrent.CompletableFuture;

import java.util.function.Consumer;



import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.mockito.ArgumentMatchers.any;

import static org.mockito.ArgumentMatchers.eq;

import static org.mockito.Mockito.doAnswer;

import static org.mockito.Mockito.times;

import static org.mockito.Mockito.verify;

import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.never;



class CdpAttachFallbackTest {



    private static final ObjectMapper MAPPER = new ObjectMapper();



    @Test

    void attachFileUsesChooserFallbackWhenInputMissing() throws Exception {

        CdpSession session = Mockito.mock(CdpSession.class);

        LoginFallbackHandler login = Mockito.mock(LoginFallbackHandler.class);

        TabSession tab = Mockito.mock(TabSession.class);



        // DOM.getDocument -> root nodeId=1

        ObjectNode rootResp = MAPPER.createObjectNode();

        rootResp.putObject("result").putObject("root").put("nodeId", 1);

        when(tab.send(eq("DOM.getDocument"), any()))

                .thenReturn(rootResp);



        // DOM.querySelector -> nodeId=0 (forces fallback path)

        ObjectNode qResp = MAPPER.createObjectNode();

        qResp.putObject("result").put("nodeId", 0);

        when(tab.send(eq("DOM.querySelector"), any()))

                .thenReturn(qResp);



        // Success responses for set-files and file chooser intercept

        ObjectNode ok = MAPPER.createObjectNode();

        ok.putObject("result");

        when(tab.send(eq("DOM.setFileInputFiles"), any()))

                .thenReturn(ok);

        when(tab.send(eq("Page.setInterceptFileChooserDialog"), any()))

                .thenReturn(ok);



        // Runtime.evaluate: attachment polling returns "1"; click-attach returns ""

        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {

            @SuppressWarnings("unchecked")

            Map<String, Object> params = (Map<String, Object>) inv.getArgument(1);

            String expr = String.valueOf(params.get("expression"));

            String val = expr.contains("querySelectorAll") ? "1" : "";

            ObjectNode resp = MAPPER.createObjectNode();

            resp.putObject("result").put("value", val);

            return resp;

        });



        // Page.fileChooserOpened handler fires immediately with backendNodeId=42

        doAnswer(inv -> {

            @SuppressWarnings("unchecked")

            Consumer<JsonNode> h = (Consumer<JsonNode>) inv.getArgument(1);

            ObjectNode ev = MAPPER.createObjectNode();

            ev.put("method", "Page.fileChooserOpened");

            ev.putObject("params").put("backendNodeId", 42);

            h.accept(ev);

            return null;

        }).when(tab).on(eq("Page.fileChooserOpened"), any());



        CdpQwen qwen = new CdpQwen(session, login);

        Field f = CdpQwen.class.getDeclaredField("activeTab");

        f.setAccessible(true);

        f.set(qwen, tab);



        Path file = Files.createTempFile("s5-attach-fallback", ".txt");

        Files.writeString(file, "x");

        try {

            qwen.attachFile(file);

        } finally {

            Files.deleteIfExists(file);

        }



        // Verify DOM.setFileInputFiles called with backendNodeId=42

        @SuppressWarnings("unchecked")

        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);

        verify(tab).send(eq("DOM.setFileInputFiles"), cap.capture());

        assertEquals(42, cap.getValue().get("backendNodeId"));



        // Verify intercept toggled: enabled=true then enabled=false (finally)

        @SuppressWarnings("unchecked")

        ArgumentCaptor<Map<String, Object>> ic = ArgumentCaptor.forClass(Map.class);

        verify(tab, times(2)).send(eq("Page.setInterceptFileChooserDialog"), ic.capture());

        assertEquals(Boolean.TRUE, ic.getAllValues().get(0).get("enabled"));

        assertEquals(Boolean.FALSE, ic.getAllValues().get(1).get("enabled"));

    }


    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void attachFileUsesPrimaryPathWhenFileInputPresent() throws Exception {
        CdpSession session = Mockito.mock(CdpSession.class);
        LoginFallbackHandler login = Mockito.mock(LoginFallbackHandler.class);
        TabSession tab = Mockito.mock(TabSession.class);
        ObjectNode rootResp = MAPPER.createObjectNode();
        rootResp.putObject("result").putObject("root").put("nodeId", 1);
        when(tab.send(eq("DOM.getDocument"), any())).thenReturn(rootResp);
        ObjectNode qResp = MAPPER.createObjectNode();
        qResp.putObject("result").put("nodeId", 5);
        when(tab.send(eq("DOM.querySelector"), any())).thenReturn(qResp);
        ObjectNode ok = MAPPER.createObjectNode();
        ok.putObject("result");
        when(tab.send(eq("DOM.setFileInputFiles"), any())).thenReturn(ok);
        when(tab.send(eq("Runtime.evaluate"), any())).thenAnswer(inv -> {
            Map params = inv.getArgument(1);
            String expr = String.valueOf(params.get("expression"));
            String val;
            if (expr.contains("composerBlob")) {
                val = "{\"composerBlob\":1,\"totalBlob\":1,\"attachNodes\":1}";
            } else if (expr.contains("blob:")) {
                val = "{\"total\":0,\"composer\":0}";
            } else {
                val = "";
            }
            ObjectNode resp = MAPPER.createObjectNode();
            resp.putObject("result").put("value", val);
            return resp;
        });
        CdpQwen qwen = new CdpQwen(session, login);
        Field f = CdpQwen.class.getDeclaredField("activeTab");
        f.setAccessible(true);
        f.set(qwen, tab);
        Path file = Files.createTempFile("s181-attach-primary", ".txt");
        Files.writeString(file, "x");
        try {
            qwen.attachFile(file);
        } finally {
            Files.deleteIfExists(file);
        }
        ArgumentCaptor cap = ArgumentCaptor.forClass(Map.class);
        verify(tab).send(eq("DOM.setFileInputFiles"), (Map) cap.capture());
        Map sent = (Map) cap.getValue();
        assertEquals(5, sent.get("nodeId"));
        assertNull(sent.get("backendNodeId"));
        verify(tab, never()).send(eq("Page.setInterceptFileChooserDialog"), any());
    }
}
