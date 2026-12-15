
package com.freemaf.agent.cdp;



import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;



import java.util.HashMap;

import java.util.Map;

import java.util.concurrent.TimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import com.freemaf.agent.AppLogger;
import com.freemaf.agent.EmergencyStop;
import com.freemaf.agent.ClipboardService;



/**

 * High-level Qwen facade over CdpSession / TabSession.

 *

 * All DOM interaction (navigation, login check, send message, read response)

 * is performed through CDP Runtime.evaluate against the active tab.

 * The clipboard and pixel-based calibration are not used.

 */

public final class CdpQwen {



    private static final String QWEN_URL = "https://chat.qwen.ai/";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final long POLL_INTERVAL_MS = 500L;
    // Dual-variant poll cadence (not a timeout): every dual wait is bounded by the caller deadline.
    private static final long DUAL_POLL_MS = 150L;

    private static final int STABLE_ITERATIONS = 20;
    private static final int STABLE_ITERATIONS_WITH_BTN = 8;
    private static final long ATTACH_POLL_MS = 200L;
    private static final long ATTACH_VISIBLE_TIMEOUT_MS = 20000L;
    private static final long CHOOSER_TIMEOUT_MS = 3000L;
    private static final int ATTACH_CLICK_ATTEMPTS = 3;
    // Model picker cadence and per-operation caps (step 1.6.1); every cap is at most 30 s.
    private static final long PICKER_POLL_MS = 150L;
    private static final int MODEL_STABLE_POLLS = 8;
    private static final int SIDEBAR_STABLE_POLLS = 8;
    private static final long SIDEBAR_STABLE_CAP_MS = 10000L;
    private static final long PICKER_OPEN_CAP_MS = 5000L;
    private static final long PICKER_DISMISS_CAP_MS = 3000L;
    private static final long MODEL_COMMIT_CAP_MS = 3000L;
    private static final long MODEL_STABLE_CAP_MS = 5000L;
    private static final int MODEL_PICK_ATTEMPTS = 3;



    private final CdpSession session;

    private final LoginFallbackHandler loginHandler;



    private TabSession activeTab;

    private volatile int lastPreSendCount = 0;
    private ClipboardService clipboardService = new ClipboardService();
    private volatile String lastPreSendText = "";

    // NET-DIAG: opt-in Network.* event logging (activated by -Dfreemaf.netDiag=true).
    private volatile boolean netDiagSubscribed = false;
    private volatile long netDiagSendStartMs = 0L;
    private volatile int netDiagApiRequests = 0;
    private Consumer<JsonNode> netReqHandler;
    private Consumer<JsonNode> netRespHandler;
    private Consumer<JsonNode> netFailHandler;
    private Consumer<JsonNode> netDataReceivedHandler;
    private Consumer<JsonNode> netLoadingFinishedHandler;
    private Consumer<JsonNode> netWsCreatedHandler;
    private Consumer<JsonNode> netWsClosedHandler;
    private Consumer<JsonNode> netWsFrameHandler;
    private Consumer<JsonNode> netConsoleHandler;
    private Consumer<JsonNode> netExceptionHandler;
    private final java.util.concurrent.ConcurrentHashMap<String, String> netTrackedReqs = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Long> netDataTotals = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, Integer> netChunkCounts = new java.util.concurrent.ConcurrentHashMap<>();

    private CdpTabInfo activeTabInfo;



    public CdpQwen(CdpSession session, LoginFallbackHandler loginHandler) {

        if (session == null) throw new IllegalArgumentException("session must not be null");

        this.session = session;

        this.loginHandler = loginHandler;

    }



    public CdpQwen(CdpSession session, LoginFallbackHandler loginHandler, CdpTabInfo existingTab) throws java.io.IOException {
        this(session, loginHandler);
        if (existingTab == null) throw new IllegalArgumentException("existingTab is null");
        this.activeTabInfo = existingTab;
        this.activeTab = session.attach(existingTab);
        // A1-focus-preservation-comment
        try {
            Map<String, Object> focus = new HashMap<>();
            focus.put("enabled", Boolean.TRUE);
            activeTab.send("Emulation.setFocusEmulationEnabled", focus);
            AppLogger.info("CdpQwen(adopt): Emulation.setFocusEmulationEnabled(true) sent");
        } catch (Exception e) {
            AppLogger.warn("Emulation.setFocusEmulationEnabled failed (adopt): " + e.getMessage());
        }



        try {

            String stealthSource =

                    "(function(){"

                    + "try{Object.defineProperty(navigator,'webdriver',{get:function(){return undefined;},configurable:true});}catch(e){}"

                    + "try{Object.defineProperty(navigator,'plugins',{get:function(){return [1,2,3];},configurable:true});}catch(e){}"

                    + "try{Object.defineProperty(navigator,'languages',{get:function(){return ['ru-RU','ru','en-US','en'];},configurable:true});}catch(e){}"

                    + "try{if(!window.chrome){window.chrome={};}if(!window.chrome.runtime){window.chrome.runtime={};}}catch(e){}"

                    + "try{Object.defineProperty(window,'outerWidth',{get:function(){return window.innerWidth;},configurable:true});Object.defineProperty(window,'outerHeight',{get:function(){return window.innerHeight;},configurable:true});}catch(e){}"

                    + "})()";

            Map<String, Object> stealthParams = new HashMap<>();

            stealthParams.put("source", stealthSource);

            activeTab.send("Page.addScriptToEvaluateOnNewDocument", stealthParams);

            AppLogger.info("FIX30: stealth script installed (adopt)");

        } catch (Exception sx) {

            AppLogger.warn("FIX30: stealth script install failed (adopt): " + sx.getMessage());

        }

        enableNetworkDiagnostics();

    }


    public void open() throws Exception {

        activeTabInfo = session.newTab();

        if (activeTabInfo == null || activeTabInfo.id().isEmpty()) {

            throw new IllegalStateException("newTab returned no usable tab");

        }

        // A1-focus-preservation-comment

        activeTab = session.attach(activeTabInfo);

        try {

            Map<String, Object> pageEnable = new HashMap<>();

            activeTab.send("Page.enable", pageEnable);

        } catch (Exception e) {

            AppLogger.warn("Page.enable failed: " + e.getMessage());

        }

        // FIX30: stealth script via Page.addScriptToEvaluateOnNewDocument

        try {

            String stealthSource =

                    "(function(){"

                    + "try{Object.defineProperty(navigator,'webdriver',{get:function(){return undefined;},configurable:true});}catch(e){}"

                    + "try{Object.defineProperty(navigator,'plugins',{get:function(){return [1,2,3];},configurable:true});}catch(e){}"

                    + "try{Object.defineProperty(navigator,'languages',{get:function(){return ['ru-RU','ru','en-US','en'];},configurable:true});}catch(e){}"

                    + "try{if(!window.chrome){window.chrome={};}if(!window.chrome.runtime){window.chrome.runtime={};}}catch(e){}"

                    + "try{Object.defineProperty(window,'outerWidth',{get:function(){return window.innerWidth;},configurable:true});Object.defineProperty(window,'outerHeight',{get:function(){return window.innerHeight;},configurable:true});}catch(e){}"

                    + "try{var origQuery=navigator.permissions&&navigator.permissions.query;if(origQuery){navigator.permissions.query=function(p){if(p&&p.name==='notifications'){return Promise.resolve({state:'denied',onchange:null});}return origQuery.call(navigator.permissions,p);};}}catch(e){}"

                    + "})()";

            Map<String, Object> stealthParams = new HashMap<>();

            stealthParams.put("source", stealthSource);

            activeTab.send("Page.addScriptToEvaluateOnNewDocument", stealthParams);

            AppLogger.info("FIX30: stealth script installed via Page.addScriptToEvaluateOnNewDocument");

        } catch (Exception sx) {

            AppLogger.warn("FIX30: stealth script install failed: " + sx.getMessage());

        }


        try {
            Map<String, Object> focus = new HashMap<>();
            focus.put("enabled", Boolean.TRUE);
            activeTab.send("Emulation.setFocusEmulationEnabled", focus);
            AppLogger.info("CdpQwen.open: Emulation.setFocusEmulationEnabled(true) sent");
        } catch (Exception e) {
            AppLogger.warn("Emulation.setFocusEmulationEnabled failed: " + e.getMessage());
        }

        enableNetworkDiagnostics();

        navigate(QWEN_URL);

        // Qwen login gate: the login marker is the only authority (no URL-keyword heuristic).
        // CdpBootstrap catches this and waits for a manual login in the visible window.
        sleep(2000L);
        if (!checkLoggedIn()) {
            throw new IllegalStateException("Qwen login required: " + QwenSelectors.LOGIN_MARKER + " absent after navigate to " + QWEN_URL + "; log in inside the Chrome window");
        }



                try {
            waitForInput(15_000L);
        } catch (TimeoutException te) {
            AppLogger.warn("CdpQwen.open: waitForInput 15s timeout, dumping diagnostics + retry 30s: " + te.getMessage());
            dumpTimeoutDiagnostic();
            try {
                waitForInput(30_000L);
            } catch (TimeoutException te2) {
                AppLogger.warn("CdpQwen.open: waitForInput retry 30s timeout: " + te2.getMessage());
                dumpTimeoutDiagnostic();
                throw new IllegalStateException("input field not found after navigate (15s+30s): " + te2.getMessage(), te2);
            }
        }


        String layoutHtmlClass = evaluate("String(document.documentElement.className)");
        String layoutWmsStr = evaluate("String(document.querySelectorAll('[class*=" + QwenSelectors.DESKTOP_PREFIX + "]').length)");
        int layoutWms = 0;
        try { layoutWms = Integer.parseInt(layoutWmsStr.trim()); } catch (Exception ignored) { }
        boolean layoutMobile = layoutHtmlClass != null && layoutHtmlClass.toLowerCase().contains("mobile");
        if (layoutMobile || layoutWms == 0) {
            throw new IllegalStateException("Qwen desktop layout required: widen the Chrome window (htmlClass=" + layoutHtmlClass + ", wms=" + layoutWms + "); mobile layout is out of scope");
        }

        int landedCount = 0;
        for (int poll = 0; poll < 4; poll++) {
            int c = countAnyMessages();
            if (c > landedCount) landedCount = c;
            if (landedCount > 0) break;
            sleep(500L);
        }

        // FIX15: unconditionally force fresh chat via clickNewChat (DOM is virtualized, history not visible)
        
        // Fix-E (C6, N-62): diagnostic — record the caller of open() so we can identify

        // unexpected invocation paths (e.g. after async start completes).

        String callerTrace = "";

        try {

            StackTraceElement[] st = Thread.currentThread().getStackTrace();

            for (int ci = 2; ci < st.length && ci < 10; ci++) {

                String cn = st[ci].getClassName();

                if (cn.startsWith("java.") || cn.startsWith("com.freemaf.agent.cdp.CdpQwen")) continue;

                callerTrace = cn + "." + st[ci].getMethodName() + ":" + st[ci].getLineNumber();

                break;

            }

        } catch (Throwable ignored) { }

        AppLogger.info("CdpQwen.open: initial count=" + landedCount + "; forcing fresh chat via clickNewChat() [caller=" + callerTrace + "]");

        String clickResult = clickNewChatWithRetry();
        AppLogger.info("CdpQwen.open: clickNewChat result = " + clickResult);
        if ("NOT_FOUND".equals(clickResult)) {
            AppLogger.warn("CdpQwen.open: clickNewChat NOT_FOUND after retries; failing fast");
            throw new IllegalStateException("CdpQwen.open: clickNewChat NOT_FOUND");
        }
        sleep(2000L);
        
try { waitForInput(10_000L); } catch (TimeoutException ignored) { }

        String postUrl = evaluate("String(location.href)");
        int postCount = countAnyMessages();
        AppLogger.info("CdpQwen.open: post-click URL=" + postUrl + " count=" + postCount);
        if (countAssistantMessages() > 0) {
            throw new IllegalStateException("CdpQwen.open: fresh chat required, assistant answers present after the fresh-chat control");
        }


    }



    private void dumpTimeoutDiagnostic() {
        try {
            String href = evaluate("String(location.href)");
            String title = evaluate("String(document.title)");
            String outerLen = evaluate("String(document.documentElement.outerHTML.length)");
            String innerLen = evaluate("String((document.body && document.body.innerText || '').length)");
            String inputCount = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.INPUT) + "\").length)");
            String answerCount = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\").length)");
            String loginCount = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.LOGIN_MARKER) + "\").length)");
            String desktopCount = evaluate("String(document.querySelectorAll('[class*=" + QwenSelectors.DESKTOP_PREFIX + "]').length)");
            String mobileCount = evaluate("String(document.querySelectorAll('[class*=" + QwenSelectors.MOBILE_PREFIX + "]').length)");
            String bodySnip = evaluate("String(((document.body && document.body.innerText) || '').substring(0, 200))");
            AppLogger.warn("CdpQwen TIMEOUT-DIAG: href=" + href + " title=" + title
                + " outerLen=" + outerLen + " innerLen=" + innerLen
                + " input=" + inputCount + " answers=" + answerCount + " login=" + loginCount
                + " desktop=" + desktopCount + " mobile=" + mobileCount
                + " bodySnippet=[" + bodySnip + "]");
        } catch (Exception e) {
            AppLogger.warn("CdpQwen TIMEOUT-DIAG failed: " + e.getMessage());
        }
    }

    private int countAnyMessages() {

        String expr = "String(document.querySelectorAll(\""

                + escapeJs(QwenSelectors.ANY_MESSAGE_OR_CODE)

                + "\").length)";

        String v = evaluate(expr);

        try {

            return Integer.parseInt(v);

        } catch (Exception e) {

            return 0;

        }

    }



    /**
     * Language-agnostic fresh chat. Primary strategy: the Qwen root URL lands on a fresh chat
     * (verified live 2026-12-14). Fallback: the first entry of the sidebar fixed list, addressed
     * structurally because its aria-label is localized. NOT_FOUND lets the bounded retry re-check.
     */
    private String clickNewChat() {
        if ("fresh".equals(freshChatState())) return "already-fresh";
        String href = evaluate("String(location.href)");
        if (href == null || !href.startsWith(QWEN_URL)) {
            try {
                navigate(QWEN_URL);
            } catch (Exception e) {
                AppLogger.warn("CdpQwen.clickNewChat: root navigate failed: " + e.getMessage());
            }
            return "NOT_FOUND";
        }
        String expr = "(function(){var l=document.querySelector('div.sidebar-entry-fixed-list');"
                + "if(!l)return 'NOT_FOUND';"
                + "var it=l.querySelector('div.sidebar-entry-fixed-list__item');"
                + "if(!it)return 'NOT_FOUND';"
                + "it.click();return 'clicked';})()";
        String clicked = evaluate(expr);
        if (!"clicked".equals(clicked)) {
            AppLogger.info("CdpQwen.clickNewChat: sidebar fresh-chat control not found");
            return "NOT_FOUND";
        }
        return "fresh".equals(freshChatState()) ? "clicked-sidebar-fresh" : "NOT_FOUND";
    }

    /** Fresh chat = composer present and zero assistant answers. */
    private String freshChatState() {
        String expr = "(function(){var i=document.querySelectorAll(\"" + escapeJs(QwenSelectors.INPUT) + "\").length;"
                + "var a=document.querySelectorAll(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\").length;"
                + "return (i>0&&a===0)?'fresh':'not-fresh';})()";
        return evaluate(expr);
    }



    /**
     * S2.2 / AUD-52: bounded retry around clickNewChat().
     * clickNewChat() has no internal retry; the DOM may not be ready immediately
     * after navigation. Up to 4 attempts with 500 ms gaps (max 2 s) before open()
     * fails fast on NOT_FOUND. InterruptedException is flagged and the loop aborts.
     */
    private String clickNewChatWithRetry() {
        String lastResult = "NOT_FOUND";
        for (int attempt = 1; attempt <= 4; attempt++) {
            lastResult = clickNewChat();
            if (!"NOT_FOUND".equals(lastResult)) {
                AppLogger.info("CdpQwen.clickNewChatWithRetry: succeeded on attempt " + attempt + " result=" + lastResult);
                return lastResult;
            }
            if (attempt < 4) {
                AppLogger.info("CdpQwen.clickNewChatWithRetry: attempt " + attempt + " NOT_FOUND, retrying in 500ms");
                sleep(500L);
                if (Thread.currentThread().isInterrupted()) {
                    throw new IllegalStateException("CdpQwen.clickNewChatWithRetry: interrupted");
                }
            }
        }
        return lastResult;
    }
    public void navigate(String url) {

        if (activeTab == null) throw new IllegalStateException("no active tab");

        Map<String, Object> params = new HashMap<>();

        params.put("url", url);

        activeTab.send("Page.navigate", params);

    }



    public boolean checkLoggedIn() {
        try {
            String has = evaluate("String(!!document.querySelector(\"" + escapeJs(QwenSelectors.LOGIN_MARKER) + "\"))");
            return "true".equals(has);
        } catch (Exception e) {
            return false;
        }
    }

    /** Account nickname for the profile pool key; empty when absent. Plan badge and avatar are never identity. */
    public String readNickname() {
        try {
            String v = evaluate("String(((document.querySelector(\"" + escapeJs(QwenSelectors.NICKNAME) + "\") || {}).textContent) || '')");
            return v == null ? "" : v.trim();
        } catch (Exception e) {
            return "";
        }
    }
    public boolean ensureSession(long loginWaitMs) throws Exception {

        if (checkLoggedIn()) return true;

        if (loginHandler == null) return false;

        boolean ok = loginHandler.ensureLoggedIn(this::checkLoggedIn, loginWaitMs);

        if (ok) {

            open();

        }

        return ok;

    }



    public void waitForInput(long timeoutMs) throws TimeoutException {
        long start = System.currentTimeMillis();
        long deadline = start + timeoutMs;
        long midLog = start + 5_000L;
        boolean midLogged = false;
        String expr = "String(!!document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\"))";
        while (System.currentTimeMillis() < deadline) {
            if ("true".equals(evaluate(expr))) return;
            long now = System.currentTimeMillis();
            if (!midLogged && now >= midLog) {
                String url = evaluate("String(location.href)");
                String hasAnswer = evaluate("String(!!document.querySelector(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\"))");
                AppLogger.info("CdpQwen.waitForInput: still waiting at 5s, url=" + url + ", hasAnswer=" + hasAnswer);
                midLogged = true;
            }
            sleep(POLL_INTERVAL_MS);
        }
        String url = evaluate("String(location.href)");
        String title = evaluate("String(document.title)");
        String rs = evaluate("String(document.readyState || 'unknown')");
        String hasAnswer = evaluate("String(!!document.querySelector(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\"))");
        String bodyLen = evaluate("String((document.body && document.body.innerText || '').length)");
        String diag = "url=" + url + " title=" + title + " readyState=" + rs + " hasAnswer=" + hasAnswer + " bodyLen=" + bodyLen;
        AppLogger.warn("CdpQwen.waitForInput TIMEOUT after " + timeoutMs + "ms: " + diag);
        throw new TimeoutException("input not found within " + timeoutMs + " ms [" + diag + "]");
    }

    public String evaluate(String expression) {

        if (activeTab == null) return "";

        try {

            Map<String, Object> params = new HashMap<>();

            params.put("expression", expression);

            params.put("returnByValue", Boolean.TRUE);

            JsonNode resp = activeTab.send("Runtime.evaluate", params);

            if (resp == null) return "";

            JsonNode result = resp.get("result");

            if (result == null) return "";

            JsonNode value = resp.path("result").path("result").path("value");

            if (value.isMissingNode()) {

                // Backward-compat: accept the flat {result: {value: ...}} shape used by some test mocks. Real Chrome uses the nested shape above.

                value = resp.path("result").path("value");

            }

            return value.isMissingNode() || value.isNull() ? "" : value.asText();

        } catch (Exception e) {

            return "";

        }

    }



    public void sendMessage(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("CdpQwen.sendMessage: prompt is null or blank");
        }
        lastPreSendCount = countAssistantMessages();
        final boolean __netDiag = "true".equalsIgnoreCase(System.getProperty("freemaf.netDiag", "true"));
        if (__netDiag) {
            netDiagSendStartMs = System.currentTimeMillis();
            netDiagApiRequests = 0;
            AppLogger.info("NET-DIAG: sendMessage start, textLen=" + text.length() + ", preCount=" + lastPreSendCount);
        }
        String snapText = readLastResponseSignal();
        lastPreSendText = (snapText == null) ? "" : snapText;

        String preHref = evaluate("String(location.href)");

        String preHasInput = evaluate("String(!!document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\"))");

        AppLogger.info("CdpQwen.sendMessage: preState href=" + preHref + " hasInput=" + preHasInput);

        String focusExpr = "(function(){var el=document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\");if(el)el.focus();return '';})()";

        evaluate(focusExpr);

        sleep(300L);

        

final int SAFE_CAP = 20000;


        String maxLenStr = evaluate("String(((document.querySelector('" + escapeJsSingleQuoted(QwenSelectors.INPUT) + "') || {}).maxLength) || 0)");


        int maxLen = 0;


        try { maxLen = Integer.parseInt(maxLenStr.trim()); } catch (Exception ignored) { maxLen = 0; }


        // textarea.maxLength is usually unset (0/-1) on Qwen; React's internal


        // character counter enforces the real limit by disabling the Send button.


        // Hard cap at SAFE_CAP regardless of maxLength to stay below the observed limit.


        int effectiveCap = (maxLen > 0 && maxLen < SAFE_CAP) ? maxLen : SAFE_CAP;


        String textForSend = text;


        if (text.length() > effectiveCap) {


            int origLen = text.length();


            int dropped = origLen - effectiveCap;


            double pct = (dropped * 100.0) / origLen;


            textForSend = text.substring(0, effectiveCap);


            AppLogger.warn("CdpQwen.sendMessage: text truncated to cap=" + effectiveCap


                    + " (maxLength=" + maxLen + ", original=" + origLen


                    + ", dropped=" + dropped + " chars, " + String.format("%.1f", pct) + "% over)");


        }
        String safe = escapeJsSingleQuoted(textForSend);

        String setterScript = "(function(){var el=document.querySelector('" + escapeJsSingleQuoted(QwenSelectors.INPUT) + "');if(!el)return 'no-input';try{var ns=Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,'value').set;ns.call(el,'" + safe + "');el.dispatchEvent(new Event('input',{bubbles:true}));return 'setter-'+el.value.length;}catch(e){return 'err-'+e.message;}})()";

        String insertResult = evaluate(setterScript);

        AppLogger.info("CdpQwen.sendMessage: insertResult=" + insertResult + " textLen=" + textForSend.length() + " originalTextLen=" + text.length() + " maxLength=" + maxLen);

        String afterInsertText = evaluate("String(((document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\") || {}).value) || '')");

        
int afterInsertLen = afterInsertText.length();

        AppLogger.info("CdpQwen.sendMessage: afterInsertLen=" + afterInsertLen);

        if (afterInsertLen == 0) {

            throw new IllegalStateException("sendMessage: setter produced empty textarea; expected=" + textForSend.length() + " chars");

        }

        if (afterInsertLen < textForSend.length()) {

            AppLogger.warn("CdpQwen.sendMessage: React truncated text after insert; expected=" + textForSend.length() + " actual=" + afterInsertLen);

        }

        sleep(500L);
        String tabAlive = evaluate("String(1)");
        if (!"1".equals(tabAlive)) {
            throw new IllegalStateException("sendMessage: active tab is closed or unresponsive");
        }
        String clickSendExpr = "(function(){var b=document.querySelector(\"" + escapeJs(QwenSelectors.SEND_BUTTON) + "\");if(!b)return 'no-button';var cls=(b.className||'').toString();if(b.disabled||b.getAttribute('aria-disabled')==='true'||/disabled/.test(cls))return 'disabled';b.click();return 'clicked';})()";
        String refireInputExpr = "(function(){var el=document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\");if(!el)return 'no-input';el.dispatchEvent(new Event('input',{bubbles:true}));return 'input-refired';})()";
        boolean sent = false;
        String lastSendState = "not-attempted";
        for (int attempt = 1; attempt <= 3 && !sent; attempt++) {
            evaluate(focusExpr);
            sleep(200L);
            String sendState = evaluate(clickSendExpr);
            lastSendState = sendState;
            AppLogger.info("CdpQwen.sendMessage: sendResult=" + sendState + " (attempt " + attempt + ")");
            if ("clicked".equals(sendState)) {
                sleep(500L);
                String checkText = evaluate("String(((document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\") || {}).value) || '')");
                if (checkText.isEmpty()) {
                    sent = true;
                } else {
                    AppLogger.warn("CdpQwen.sendMessage: textarea still has " + checkText.length() + " chars after send click (attempt " + attempt + "), retrying");
                }
            } else {
                evaluate(refireInputExpr);
                sleep(500L);
            }
        }
        if (!sent) {
            String finalText = evaluate("String(((document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\") || {}).value) || '')");
            String domMaxLen = evaluate("String(((document.querySelector('" + escapeJsSingleQuoted(QwenSelectors.INPUT) + "') || {}).maxLength) || 0)");
            try { dumpTimeoutDiagnostic(); } catch (Exception diagEx) { AppLogger.warn("dumpTimeoutDiagnostic failed: " + diagEx.getMessage()); }
            throw new IllegalStateException("sendMessage failed: textarea still contains " + finalText.length()
                    + " chars after 3 send-button attempts; lastState=" + lastSendState + "; maxLength=" + domMaxLen
                    + ", attempted=" + textForSend.length() + " chars, original=" + text.length() + " chars");
        }

        sleep(500L);

        String postText = evaluate("String(((document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\") || {}).value) || '')");

        AppLogger.info("CdpQwen.sendMessage: postTextareaLen=" + postText.length());

        if (__netDiag) {
            long __waited = System.currentTimeMillis() - netDiagSendStartMs;
            int __curCount = countAssistantMessages();
            AppLogger.info("NET-DIAG: sendMessage returned, waited=" + __waited + "ms, postTextareaLen=" + postText.length() + ", apiRequests=" + netDiagApiRequests + ", curCount=" + __curCount);
        }

    }









    /**
     * Clicks the Qwen regenerate control of the LAST assistant answer.
     * Language-agnostic structural identification, live-verified on the TEST profile:
     * the action-bar button carries the class token suffix -regenerate
     * (qwen-chat-package-comp-new-action-control-container-regenerate) and an svg use
     * referencing #qwpcicon-refresh. No localized aria-label, no legacy SVG path,
     * no Read-aloud bar fallback. Polls up to 10 s; returns true only when a click was issued.
     */
    /**
     * Displayed model name (step 1.6.1). The model is per-chat state: a root navigation restores
     * the account default, so the caller re-selects after any page load or chat switch.
     */
    public String readCurrentModel() {
        String v = evaluate(triggerScanExpr());
        return v == null ? "" : v.trim();
    }

    /** Trigger-candidate scan seam: first candidate with non-empty text and non-zero width. */
    static String triggerScanExpr() {
        return "(function(){var t=document.querySelectorAll(\"" + escapeJs(QwenSelectors.MODEL_TRIGGER) + "\");"
                + "for(var i=0;i<t.length;i++){var e=t[i];"
                + "var s=(e.innerText||e.textContent||\"\").trim();"
                + "var r=e.getBoundingClientRect();"
                + "if(s.length>0&&r.width>0)return s;}"
                + "return \"\";})()";
    }

    /** Stability decision seam: N consecutive matching polls, never a single instant read. */
    static boolean modelStable(int consecutive, int required) {
        return required > 0 && consecutive >= required;
    }

    /**
     * Selects the requested model. Waits for sidebar hydration first (1.4.1 iter9 race), then
     * picks with trusted CDP mouse events and requires a stable trigger. Re-picks up to 3 times.
     */
    public boolean ensureModel(String name) {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("model name must not be blank");
        String target = name.trim();
        if (target.equals(readCurrentModel())) return true;
        if (!waitSidebarStable()) {
            AppLogger.warn("ensureModel: sidebar hydration did not stabilize; aborting model gate");
            return false;
        }
        for (int attempt = 1; attempt <= MODEL_PICK_ATTEMPTS; attempt++) {
            if (pickModelOnce(target)) {
                AppLogger.info("ensureModel: " + target + " settled on attempt " + attempt);
                return true;
            }
            AppLogger.warn("ensureModel: attempt " + attempt + " reset or never committed; re-picking " + target);
        }
        AppLogger.warn("ensureModel: model gate failed for " + target);
        return false;
    }

    private boolean pickModelOnce(String target) {
        String triggerRect = waitStableRect(triggerRectExpr(), PICKER_OPEN_CAP_MS);
        if (triggerRect.isEmpty()) {
            AppLogger.warn("ensureModel: model trigger not found");
            return false;
        }
        if (!trustedClickAt(triggerRect)) return false;
        if (!waitOptions(true, PICKER_OPEN_CAP_MS)) {
            AppLogger.warn("ensureModel: picker did not open");
            return false;
        }
        String optionRect = waitStableRect(optionRectExpr(target), PICKER_OPEN_CAP_MS);
        if (optionRect.isEmpty()) {
            AppLogger.warn("ensureModel: option not present: " + target);
            dismissPicker();
            return false;
        }
        if (!trustedClickAt(optionRect)) {
            dismissPicker();
            return false;
        }
        AppLogger.info("ensureModel: selectedOption after click = " + readSelectedOption());
        dismissPicker();
        if (!waitModelCommitted(target)) return false;
        return waitModelSettled(target);
    }

    private String triggerRectExpr() {
        return "(function(){var t=document.querySelectorAll(\"" + escapeJs(QwenSelectors.MODEL_TRIGGER) + "\");"
                + "for(var i=0;i<t.length;i++){var e=t[i];"
                + "var s=(e.innerText||e.textContent||\"\").trim();"
                + "var r=e.getBoundingClientRect();"
                + "if(s.length===0||r.width===0||r.height===0)continue;"
                + "return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2});}"
                + "return \"\";})()";
    }

    private String optionRectExpr(String target) {
        return "(function(){var o=document.querySelectorAll(\"" + escapeJs(QwenSelectors.MODEL_OPTION) + "\");"
                + "for(var i=0;i<o.length;i++){"
                + "var n=o[i].querySelector(\"." + escapeJs(QwenSelectors.MODEL_OPTION_NAME) + "\");"
                + "if(!n)continue;"
                + "var s=(n.innerText||n.textContent||\"\").trim();"
                + "if(s!==\"" + escapeJs(target) + "\")continue;"
                + "var r=n.getBoundingClientRect();"
                + "if(r.width===0||r.height===0)continue;"
                + "return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2});}"
                + "return \"\";})()";
    }

    private String composerRectExpr() {
        return "(function(){var e=document.querySelector(\"" + escapeJs(QwenSelectors.INPUT) + "\");"
                + "if(!e)return \"\";var r=e.getBoundingClientRect();"
                + "if(r.width===0||r.height===0)return \"\";"
                + "return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2});})()";
    }

    private String sidebarStateExpr() {
        return "(function(){var a=document.querySelectorAll(\"" + escapeJs(QwenSelectors.SIDEBAR_ITEM) + "\").length;"
                + "var b=document.querySelectorAll(\"" + escapeJs(QwenSelectors.HISTORY_LINK) + "\").length;"
                + "return a+\"|\"+b;})()";
    }

    private String readSelectedOption() {
        String expr = "(function(){var o=document.querySelectorAll(\"" + escapeJs(QwenSelectors.MODEL_OPTION) + "\");"
                + "for(var i=0;i<o.length;i++){var e=o[i];"
                + "var cls=(typeof e.className===\"string\"?e.className:\"\");"
                + "if(cls.indexOf(\"" + escapeJs(QwenSelectors.MODEL_SELECTED_TOKEN) + "\")===-1"
                + "&&e.getAttribute(\"aria-selected\")!==\"true\")continue;"
                + "var n=e.querySelector(\"." + escapeJs(QwenSelectors.MODEL_OPTION_NAME) + "\");"
                + "if(n)return (n.innerText||n.textContent||\"\").trim();}"
                + "return \"\";})()";
        String v = evaluate(expr);
        return v == null ? "" : v;
    }

    private boolean waitSidebarStable() {
        long deadline = System.currentTimeMillis() + SIDEBAR_STABLE_CAP_MS;
        String expr = sidebarStateExpr();
        String prev = null;
        int same = 0;
        while (System.currentTimeMillis() < deadline) {
            String cur = evaluate(expr);
            if (cur == null || cur.isEmpty()) {
                same = 0;
                prev = null;
            } else {
                if (cur.equals(prev)) { same++; } else { same = 1; }
                prev = cur;
                if (modelStable(same, SIDEBAR_STABLE_POLLS)) return true;
            }
            sleep(PICKER_POLL_MS);
        }
        return false;
    }

    private String waitStableRect(String expr, long capMs) {
        long deadline = System.currentTimeMillis() + capMs;
        String prev = null;
        while (System.currentTimeMillis() < deadline) {
            String cur = evaluate(expr);
            if (cur != null && !cur.isEmpty() && cur.equals(prev)) return cur;
            prev = cur;
            sleep(PICKER_POLL_MS);
        }
        return "";
    }

    private boolean waitOptions(boolean present, long capMs) {
        long deadline = System.currentTimeMillis() + capMs;
        String expr = "String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.MODEL_OPTION) + "\").length)";
        while (System.currentTimeMillis() < deadline) {
            int n = 0;
            try { n = Integer.parseInt(evaluate(expr).trim()); } catch (Exception ignored) { }
            if (present && n > 0) return true;
            if (!present && n == 0) return true;
            sleep(PICKER_POLL_MS);
        }
        return false;
    }

    private boolean waitModelCommitted(String target) {
        long deadline = System.currentTimeMillis() + MODEL_COMMIT_CAP_MS;
        while (System.currentTimeMillis() < deadline) {
            if (target.equals(readCurrentModel())) return true;
            sleep(PICKER_POLL_MS);
        }
        return false;
    }

    private boolean waitModelSettled(String target) {
        long deadline = System.currentTimeMillis() + MODEL_STABLE_CAP_MS;
        int same = 0;
        while (System.currentTimeMillis() < deadline) {
            if (target.equals(readCurrentModel())) { same++; } else { same = 0; }
            if (modelStable(same, MODEL_STABLE_POLLS)) return true;
            sleep(PICKER_POLL_MS);
        }
        return false;
    }

    /** Dismiss is a trusted composer click plus a zero-option state wait; the cancel key reverts. */
    private void dismissPicker() {
        String rect = evaluate(composerRectExpr());
        if (rect != null && !rect.isEmpty()) trustedClickAt(rect);
        if (!waitOptions(false, PICKER_DISMISS_CAP_MS)) {
            AppLogger.warn("ensureModel: picker overlay still present after composer dismiss");
        }
    }

    private boolean trustedClickAt(String rectJson) {
        if (activeTab == null) return false;
        try {
            JsonNode r = MAPPER.readTree(rectJson);
            double cx = r.path("x").asDouble();
            double cy = r.path("y").asDouble();
            Map<String, Object> moved = new HashMap<>();
            moved.put("type", "mouseMoved");
            moved.put("x", cx);
            moved.put("y", cy);
            activeTab.send("Input.dispatchMouseEvent", moved);
            Map<String, Object> press = new HashMap<>();
            press.put("type", "mousePressed");
            press.put("x", cx);
            press.put("y", cy);
            press.put("button", "left");
            press.put("clickCount", 1);
            activeTab.send("Input.dispatchMouseEvent", press);
            Map<String, Object> release = new HashMap<>();
            release.put("type", "mouseReleased");
            release.put("x", cx);
            release.put("y", cy);
            release.put("button", "left");
            release.put("clickCount", 1);
            activeTab.send("Input.dispatchMouseEvent", release);
            return true;
        } catch (Exception e) {
            AppLogger.warn("ensureModel: trusted click dispatch failed: " + e.getMessage());
            return false;
        }
    }

    public boolean clickRegenerate() {
        long deadline = System.currentTimeMillis() + 10000L;
        long lastLog = 0L;
        while (System.currentTimeMillis() < deadline) {
            String expr = "(function(){var slots=document.querySelectorAll(\""
                    + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\");"
                    + "if(slots.length===0)return \"not-found\";"
                    + "var last=slots[slots.length-1];"
                    + "var btns=last.querySelectorAll(\"button\");"
                    + "for(var i=btns.length-1;i>=0;i--){"
                    + "var b=btns[i];"
                    + "if(b.disabled||b.getAttribute(\"aria-disabled\")===\"true\")continue;"
                    + "var cls=(typeof b.className===\"string\"?b.className:\"\");"
                    + "var use=b.querySelector(\"use\");"
                    + "var href=use?(use.getAttribute(\"xlink:href\")||use.getAttribute(\"href\")||\"\"):\"\";"
                    + "if(cls.indexOf(\"-regenerate\")>=0||href===\"#qwpcicon-refresh\"){"
                    + "b.click();return \"clicked-regenerate\";}"
                    + "}"
                    + "return \"not-found\";})()";
            String res = evaluate(expr);
            long now = System.currentTimeMillis();
            if (now - lastLog >= 2000L) {
                AppLogger.info("clickRegenerate attempt: " + res);
                lastLog = now;
            }
            if (res != null && res.startsWith("clicked-")) {
                AppLogger.info("clickRegenerate succeeded: " + res);
                return true;
            }
            sleep(POLL_INTERVAL_MS);
        }
        AppLogger.warn("clickRegenerate: Qwen regenerate control not found after 10s");
        return false;
    }

    /**
     * Active extraction (D35): per-block Copy plus the OS clipboard under the sentinel protocol.
     * Scopes to the LAST ASSISTANT_MESSAGE slot; counts code blocks and identified Copy buttons.
     * If blockCount != 1 or copyCount != 1 returns INVALID_RESPONSE_BLOCK_COUNT_ plus blockCount.
     * Otherwise holds CLIPBOARD_LOCK across the whole sequence: setText sentinel, verify via
     * getTextWithRetry, click the identified Copy button (trusted CDP mouse per 1.5.2), poll
     * getText at 150 ms up to 5 s until non-blank and != sentinel (up to 3 attempts).
     * On success returns the clipboard body; on exhausted failure returns the clipboard sentinel.
     * Never reads the polluted and virtualized DOM text of a code block.
     */
    public String readLastResponse() {
        int blocks = 0;
        int copies = 0;
        try {
            String countExpr = "(function(){var slots=document.querySelectorAll(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\");"
                    + "if(slots.length===0)return JSON.stringify({blocks:0,copies:0});"
                    + "var last=slots[slots.length-1];"
                    + "var pres=last.querySelectorAll(\"" + escapeJs(QwenSelectors.CODE_BLOCK) + "\");"
                    + "var btns=last.querySelectorAll(\"" + escapeJs(QwenSelectors.CODE_COPY_BUTTON) + "\");"
                    + "var c=0;"
                    + "for(var i=0;i<btns.length;i++){"
                    + "var u=btns[i].querySelector(\"use\");if(!u)continue;"
                    + "var id=u.getAttribute(\"xlink:href\")||u.getAttribute(\"href\")||\"\";"
                    + "if(id===\"" + escapeJs(QwenSelectors.CODE_COPY_ICON) + "\")c++;}"
                    + "return JSON.stringify({blocks:pres.length,copies:c});})()";
            String countJson = evaluate(countExpr);
            JsonNode cn = MAPPER.readTree(countJson);
            blocks = cn.path("blocks").asInt(0);
            copies = cn.path("copies").asInt(0);
        } catch (Exception e) {
            AppLogger.warn("CdpQwen.readLastResponse: block count unreadable: " + e.getMessage());
            return "INVALID_RESPONSE_BLOCK_COUNT_0";
        }
        if (blocks != 1 || copies != 1) {
            AppLogger.warn("CdpQwen.readLastResponse: one copyable block required, blocks="
                    + blocks + " copies=" + copies);
            return "INVALID_RESPONSE_BLOCK_COUNT_" + blocks;
        }
        ClipboardService.CLIPBOARD_LOCK.lock();
        try {
            for (int attempt = 1; attempt <= 3; attempt++) {
                String sentinel = "__FREEMAF_SENTINEL_" + System.nanoTime() + "__";
                String body = copyCodeBlockOnce(sentinel, attempt);
                if (body != null) return body;
            }
        } finally {
            ClipboardService.CLIPBOARD_LOCK.unlock();
        }
        AppLogger.warn("CdpQwen.readLastResponse: copy failed after 3 attempts");
        return "INVALID_RESPONSE_CLIPBOARD";
    }

    /** Test seam: injects a clipboard double without touching the OS clipboard. */
    void setClipboardService(ClipboardService service) {
        if (service != null) this.clipboardService = service;
    }

    private String copyCodeBlockOnce(String sentinel, int attempt) {
        try {
            clipboardService.setText(sentinel);
            if (!sentinel.equals(clipboardService.getTextWithRetry())) {
                AppLogger.warn("CdpQwen.readLastResponse: sentinel not verified, attempt " + attempt);
                return null;
            }
            if (!clickCodeCopy()) {
                AppLogger.warn("CdpQwen.readLastResponse: Copy not clickable, attempt " + attempt);
                return null;
            }
            long deadline = System.currentTimeMillis() + 5000L;
            while (System.currentTimeMillis() < deadline) {
                String v = clipboardService.getText();
                if (v != null && !v.trim().isEmpty() && !sentinel.equals(v)) return v;
                sleep(150L);
            }
            AppLogger.warn("CdpQwen.readLastResponse: clipboard unchanged, attempt " + attempt);
        } catch (Exception e) {
            AppLogger.warn("CdpQwen.readLastResponse: clipboard error, attempt " + attempt + ": " + e.getMessage());
        }
        return null;
    }

    private boolean clickCodeCopy() {
        String rectExpr = "(function(){var slots=document.querySelectorAll(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\");"
                + "if(slots.length===0)return \"\";"
                + "var last=slots[slots.length-1];"
                + "var pres=last.querySelectorAll(\"" + escapeJs(QwenSelectors.CODE_BLOCK) + "\");"
                + "if(pres.length!==1)return \"\";"
                + "var btns=pres[0].querySelectorAll(\"" + escapeJs(QwenSelectors.CODE_COPY_BUTTON) + "\");"
                + "var hit=null;"
                + "for(var i=0;i<btns.length;i++){"
                + "var u=btns[i].querySelector(\"use\");if(!u)continue;"
                + "var id=u.getAttribute(\"xlink:href\")||u.getAttribute(\"href\")||\"\";"
                + "if(id===\"" + escapeJs(QwenSelectors.CODE_COPY_ICON) + "\"){hit=btns[i];break;}}"
                + "if(!hit)return \"\";"
                + "if(hit.disabled===true||hit.getAttribute(\"aria-disabled\")===\"true\")return \"\";"
                + "hit.scrollIntoView({block:\"center\",inline:\"nearest\"});"
                + "var r=hit.getBoundingClientRect();"
                + "if(r.width===0||r.height===0)return \"\";"
                + "return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2});})()";
        String rectJson = evaluate(rectExpr);
        if (rectJson == null || !rectJson.contains("x")) return false;
        try {
            JsonNode rj = MAPPER.readTree(rectJson);
            double cx = rj.path("x").asDouble();
            double cy = rj.path("y").asDouble();
            Map<String, Object> moved = new HashMap<>();
            moved.put("type", "mouseMoved");
            moved.put("x", cx);
            moved.put("y", cy);
            activeTab.send("Input.dispatchMouseEvent", moved);
            Map<String, Object> press = new HashMap<>();
            press.put("type", "mousePressed");
            press.put("x", cx);
            press.put("y", cy);
            press.put("button", "left");
            press.put("clickCount", 1);
            activeTab.send("Input.dispatchMouseEvent", press);
            Map<String, Object> release = new HashMap<>();
            release.put("type", "mouseReleased");
            release.put("x", cx);
            release.put("y", cy);
            release.put("button", "left");
            release.put("clickCount", 1);
            activeTab.send("Input.dispatchMouseEvent", release);
            return true;
        } catch (Exception e) {
            AppLogger.warn("CdpQwen.clickCodeCopy: dispatch failed: " + e.getMessage());
            return false;
        }
    }

    /** Code presence in the last slot: O2 completeness evidence for collapsed code-only answers. */
    private boolean lastSlotHasCodeBlock() {
        String expr = "(function(){var s=document.querySelectorAll(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\");"
                + "if(s.length===0)return \"0\";"
                + "var last=s[s.length-1];"
                + "var n=last.querySelectorAll(\"" + escapeJs(QwenSelectors.CODE_BLOCK) + "\").length;"
                + "return n>0?\"1\":\"0\";})()";
        return "1".equals(evaluate(expr));
    }

    public String waitForResponse(long timeoutMs) throws TimeoutException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        int preCount = lastPreSendCount;
        String preText = lastPreSendText == null ? "" : lastPreSendText;
        int emptyEvalCount = 0;
        long lastDiagMs = 0L;
        String last = "";
        int stableCount = 0;

        while (System.currentTimeMillis() < deadline) {
            String tabAlive = evaluate("String(1)");
            if (!"1".equals(tabAlive)) {
                emptyEvalCount++;
                if (emptyEvalCount >= 3) {
                    throw new IllegalStateException("waitForResponse: active tab is closed or unresponsive");
                }
            } else {
                emptyEvalCount = 0;
            }

            if (EmergencyStop.isStopped() || Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("waitForResponse aborted by user stop or thread interrupt");
            }

            // Quota banner short-circuit: never click Upgrade, never wait the full timeout.
            String bannerCount = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.QUOTA_BANNER) + "\").length)");
            int bannerN = 0;
            try { bannerN = Integer.parseInt(bannerCount.trim()); } catch (Exception ignored) { }
            if (bannerN > 0) {
                AppLogger.warn("CdpQwen.waitForResponse: quota banner detected (count=" + bannerN + "), short-circuiting");
                throw new IllegalStateException("Qwen quota banner detected: " + QwenSelectors.QUOTA_BANNER + " present; generation limit reached");
            }

            // Dual variants: collapse to a single answer before stabilization (step 1.4.2).
            String dualCount = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.DUAL_MESSAGE) + "\").length)");
            int dualN = 0;
            try { dualN = Integer.parseInt(dualCount.trim()); } catch (Exception ignored) { }
            if (dualN > 0) {
                AppLogger.info("CdpQwen.waitForResponse: dual message detected (count=" + dualN + "); collapsing");
                handleDualVariants(deadline);
            }

            int curCount = countAssistantMessages();
            if (curCount < preCount) {
                AppLogger.warn("CdpQwen.waitForResponse: count dropped from " + preCount + " to " + curCount + "; treating as DOM virtualization, updating baseline");
                preCount = curCount;
                String newPre = readLastResponseSignal();
                if (newPre != null && !newPre.isEmpty() && !newPre.equals(preText)) {
                    preText = newPre;
                }
                sleep(POLL_INTERVAL_MS);
                continue;
            }

            long nowMs = System.currentTimeMillis();
            if (nowMs - lastDiagMs >= 5000L) {
                lastDiagMs = nowMs;
                try {
                    String stopC = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.STOP_BUTTON) + "\").length)");
                    AppLogger.info("CdpQwen.waitForResponse diag: cur=" + curCount + " pre=" + preCount + " preLen=" + preText.length() + " stop=" + stopC + " dual=" + dualN + " banner=" + bannerN + " lastLen=" + (last == null ? 0 : last.length()));
                } catch (Exception diagEx) {
                    AppLogger.warn("CdpQwen.waitForResponse diag error: " + diagEx.getMessage());
                }
            }

            // Generation-in-progress = STOP_BUTTON present.
            boolean streaming = countStreaming() > 0L;
            if (streaming) {
                stableCount = 0;
                sleep(POLL_INTERVAL_MS);
                continue;
            }

            // Use interim signal snapshot for stabilization (not final extraction).
            String cur = readLastResponseSignal();
            if (cur != null && !cur.isEmpty()) {
                boolean isNew = computeIsNew(cur, preText, curCount, preCount, false);
                if (isNew) {
                    boolean complete = isResponseComplete(cur) || lastSlotHasCodeBlock();
                    if (complete && cur.equals(last)) {
                        stableCount++;
                        if (stableCount >= 8) {
                            return readLastResponse();
                        }
                    } else {
                        stableCount = 0;
                    }
                    last = cur;
                }
            }

            sleep(POLL_INTERVAL_MS);
        }

        throw new TimeoutException("response did not stabilize within " + timeoutMs + " ms [preCount=" + preCount + " cur=" + countAssistantMessages() + " lastLen=" + (last == null ? 0 : last.length()) + "]");
    }



    /**

     * Decides whether the current DOM text represents a genuinely new assistant response.

     *

     * Rules:

     *  - Text differs from preText: new (covers normal answers, edits in place, regenerate output).

     *  - Text equals preText, curCount grew beyond originalPreCount, and no virtualization happened

     *    since sendMessage: new (covers deterministic identical answers, e.g. short fixed scripts).

     *  - Text equals preText, curCount grew but virtualization happened: NOT new (the count recovery

     *    after DOM pruning is not evidence of a new message).

     *  - Text equals preText and curCount did not grow: NOT new (still waiting).

     *

     * Package-private static for unit testing.

     */

    static boolean computeIsNew(String cur, String preText, int curCount, int originalPreCount, boolean virtualizationOccurred) {

        if (cur == null) return false;

        String base = preText == null ? "" : preText;

        if (!cur.equals(base)) return true;

        return curCount > originalPreCount && !virtualizationOccurred;

    }

    static boolean isResponseComplete(String raw) {

        if (raw == null || raw.isEmpty()) return false;

        if (raw.startsWith("INVALID_RESPONSE_")) return true;

        if (raw.contains("Write-Output") && (raw.contains("USER_MSG:") || raw.contains("AGENT_PAUSE:") || raw.contains("AGENT_STOP:") || raw.contains("AGENT_DONE:") || raw.contains("AGENT_SESSION_MIGRATE_START") || raw.contains("AGENT_SESSION_MIGRATE_CONFIRM"))) return true;

        if (raw.contains("USER_CHAT:")) return true;

        if (raw.contains("AGENT_PAUSE:")) return true;

        if (raw.contains("AGENT_STOP:")) return true;

        if (raw.contains("AGENT_DONE:")) return true;

        if (raw.contains("AGENT_SESSION_MIGRATE_")) return true;

        if (raw.length() > 100) return true;

        return false;

    }

    /** Interim Qwen stabilization signal only; never a faithful code source. Final extraction lands in 1.5. */
    private String readLastResponseSignal() {
        String expr = "(function(){var slots=document.querySelectorAll(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\");"
                + "if(slots.length===0)return '';"
                + "var last=slots[slots.length-1];"
                + "var code=last.querySelector(\"" + escapeJs(QwenSelectors.CODE_BLOCK) + "\");"
                + "var text=(last.innerText||'').trim();"
                + "return text.length===0&&code?'[code-present]':text;})()";
        String v = evaluate(expr);
        return v == null ? "" : v;
    }

    private int countAssistantMessages() {
        String expr = "String(document.querySelectorAll(\""
                + escapeJs(QwenSelectors.ASSISTANT_MESSAGE)
                + "\").length)";
        String v = evaluate(expr);
        try {
            return Integer.parseInt(v);
        } catch (Exception e) {
            return 0;
        }
    }

    public int getAssistantMessageCount() {         return countAssistantMessages();     }

    private long countStreaming() {
        String expr = "String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.STOP_BUTTON) + "\").length)";
        String v = evaluate(expr);
        try {
            return Long.parseLong(v);
        } catch (Exception e) {
            return 0L;
        }
    }

    private void handleDualVariants(long deadline) {
        String cardsExpr = "(function(){var ws=document.querySelectorAll(\"" + escapeJs(QwenSelectors.DUAL_MESSAGE) + "\");"
                + "if(ws.length===0)return \"no-dual\";"
                + "var w=ws[ws.length-1];var all=w.querySelectorAll(\"[class*=smrm-card]\");var out=[];"
                + "for(var i=0;i<all.length;i++){var c=all[i];"
                + "if(!c.classList||!c.classList.contains(\"smrm-card\"))continue;"
                + "var b=c.querySelector(\"" + escapeJs(QwenSelectors.PREFER_BUTTON) + "\");"
                + "var slot=c.querySelector(\"" + escapeJs(QwenSelectors.ASSISTANT_MESSAGE) + "\");"
                + "var loading=c.querySelectorAll(\"[class*=response-loading]\").length;"
                + "var len=slot?(slot.innerText||\"\").trim().length:0;"
                + "var dis=(b&&(b.disabled===true||b.getAttribute(\"aria-disabled\")===\"true\"))?1:0;"
                + "out.push(loading+\"|\"+len+\"|\"+dis);}return out.join(\";\");})()";
        String stopExpr = "(function(){var b=document.querySelector(\"" + escapeJs(QwenSelectors.STOP_BUTTON) + "\");"
                + "if(!b)return \"no-stop\";"
                + "if(b.disabled===true||b.getAttribute(\"aria-disabled\")===\"true\")return \"disabled\";"
                + "b.click();return \"clicked-stop\";})()";
        int idx = -1;
        boolean preferClicked = false;
        long lastLog = 0L;
        while (System.currentTimeMillis() < deadline) {
            if (EmergencyStop.isStopped() || Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("handleDualVariants aborted by user stop or thread interrupt");
            }
            String snap = evaluate(cardsExpr);
            if (snap == null) {
                sleep(DUAL_POLL_MS);
                continue;
            }
            if ("no-dual".equals(snap)) {
                if (countAssistantMessages() > 0) {
                    AppLogger.info("handleDualVariants: dual collapsed, card=" + idx + " preferClicked=" + preferClicked);
                    return;
                }
                sleep(DUAL_POLL_MS);
                continue;
            }
            String[] cards = snap.split(";");
            if (!preferClicked && idx < 0) {
                for (int i = 0; i < cards.length; i++) {
                    String[] f = cards[i].split("\\|");
                    if (f.length < 3) continue;
                    int loading = -1;
                    int len = -1;
                    try {
                        loading = Integer.parseInt(f[0].trim());
                        len = Integer.parseInt(f[1].trim());
                    } catch (Exception ignored) {
                        continue;
                    }
                    if (loading == 0 && len > 0) {
                        idx = i;
                        break;
                    }
                }
                if (idx >= 0) {
                    String stopRes = evaluate(stopExpr);
                    AppLogger.info("handleDualVariants: first finished card=" + idx + " stop=" + stopRes + " snapshot=" + snap);
                }
            } else if (!preferClicked && idx < cards.length) {
                String[] f = cards[idx].split("\\|");
                if (f.length >= 3 && "0".equals(f[2].trim())) {
                    String preferExpr = "(function(){var ws=document.querySelectorAll(\"" + escapeJs(QwenSelectors.DUAL_MESSAGE) + "\");"
                            + "if(ws.length===0)return \"no-dual\";"
                            + "var w=ws[ws.length-1];var all=w.querySelectorAll(\"[class*=smrm-card]\");var k=0;"
                            + "for(var i=0;i<all.length;i++){var c=all[i];"
                            + "if(!c.classList||!c.classList.contains(\"smrm-card\"))continue;"
                            + "if(k++!==" + idx + ")continue;"
                            + "var b=c.querySelector(\"" + escapeJs(QwenSelectors.PREFER_BUTTON) + "\");"
                            + "if(!b)return \"no-prefer\";"
                            + "if(b.disabled===true||b.getAttribute(\"aria-disabled\")===\"true\")return \"disabled\";"
                            + "b.click();return \"clicked-prefer\";}return \"no-prefer\";})()";
                    String res = evaluate(preferExpr);
                    if ("clicked-prefer".equals(res)) {
                        preferClicked = true;
                    }
                    AppLogger.info("handleDualVariants: prefer click card=" + idx + " result=" + res);
                }
            }
            long now = System.currentTimeMillis();
            if (now - lastLog >= 2000L) {
                lastLog = now;
                AppLogger.info("handleDualVariants diag: card=" + idx + " preferClicked=" + preferClicked + " snapshot=" + snap);
            }
            sleep(DUAL_POLL_MS);
        }
        throw new IllegalStateException("Qwen dual variants did not collapse before the response deadline: card=" + idx + " preferClicked=" + preferClicked);
    }



    public void closeActiveTab() {
        disableNetworkDiagnostics();

        try {

            if (activeTabInfo != null) session.closeTab(activeTabInfo);

        } catch (Exception ignored) {

            // best effort

        }

        try {

            if (activeTab != null) activeTab.close();

        } catch (Exception ignored) {

            // best effort

        }

        activeTab = null;

        activeTabInfo = null;

    }



    public TabSession activeTab() {

        return activeTab;

    }



    public CdpTabInfo activeTabInfo() {

        return activeTabInfo;

    }



    // NET-DIAG: default ON for this diagnostic session. Pass -Dfreemaf.netDiag=false to disable.
    // TODO(fix): flip default to "false" once the WAF/React no-op issue is resolved.

    private void enableNetworkDiagnostics() {

        if (activeTab == null) return;

        if (!"true".equalsIgnoreCase(System.getProperty("freemaf.netDiag", "true"))) return;

        if (netDiagSubscribed) return;

        try {

            Map<String, Object> params = new HashMap<>();

            params.put("maxTotalBufferSize", Integer.valueOf(100000000));

            params.put("maxResourceBufferSize", Integer.valueOf(10000000));

            params.put("maxPostDataSize", Integer.valueOf(10000000));

            activeTab.send("Network.enable", params);

            AppLogger.info("NET-DIAG: Network.enable sent (large buffers)");

        } catch (Exception e) {

            AppLogger.warn("NET-DIAG: Network.enable failed: " + e.getMessage());

            return;

        }

        try {

            activeTab.send("Runtime.enable", new HashMap<>());

            AppLogger.info("NET-DIAG: Runtime.enable sent");

        } catch (Exception e) {

            AppLogger.warn("NET-DIAG: Runtime.enable failed: " + e.getMessage());

        }

        try {

            Map<String, Object> cacheParams = new HashMap<>();

            cacheParams.put("cacheDisabled", Boolean.TRUE);

            activeTab.send("Network.setCacheDisabled", cacheParams);

            AppLogger.info("NET-DIAG: Network.setCacheDisabled(true)");

        } catch (Exception e) {

            AppLogger.warn("NET-DIAG: setCacheDisabled failed: " + e.getMessage());

        }

        netReqHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                JsonNode req = p.get("request");

                if (req == null) return;

                String url = req.path("url").asText("");

                if (!url.contains("qwen.ai")) return;
                String m = req.path("method").asText("?");

                String reqId = p.path("requestId").asText("?");

                netDiagApiRequests++;

                AppLogger.info("NET-DIAG req: " + m + " " + url + " reqId=" + reqId);

            } catch (Exception ignored) { }

        };

        netRespHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                JsonNode resp = p.get("response");

                if (resp == null) return;

                String url = resp.path("url").asText("");

                if (!url.contains("qwen.ai")) return;
                int status = resp.path("status").asInt(0);

                String reqId = p.path("requestId").asText("?");

                long elapsed = netDiagSendStartMs > 0 ? (System.currentTimeMillis() - netDiagSendStartMs) : -1L;

                String mime = resp.path("mimeType").asText("");

                AppLogger.info("NET-DIAG resp: status=" + status + " url=" + url + " reqId=" + reqId + " elapsed=" + elapsed + "ms mime=" + mime);

                if (url.contains("/chat/completion") || url.contains("/chat/regenerate") || mime.contains("event-stream") || mime.contains("websocket")) {

                    netTrackedReqs.put(reqId, url + " [mime=" + mime + "]");

                    AppLogger.info("NET-DIAG: tracking reqId=" + reqId + " url=" + url + " mime=" + mime);

                }

            } catch (Exception ignored) { }

        };

        netFailHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String reqId = p.path("requestId").asText("?");

                String errText = p.path("errorText").asText("?");

                String blocked = p.path("blockedReason").asText("");

                long elapsed = netDiagSendStartMs > 0 ? (System.currentTimeMillis() - netDiagSendStartMs) : -1L;

                AppLogger.warn("NET-DIAG fail: reqId=" + reqId + " errorText=" + errText + " blockedReason=" + blocked + " elapsed=" + elapsed + "ms");

            } catch (Exception ignored) { }

        };

        netDataReceivedHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String reqId = p.path("requestId").asText("?");

                if (!netTrackedReqs.containsKey(reqId)) return;

                long dataLen = p.path("dataLength").asLong(0);

                Long prev = netDataTotals.get(reqId);

                long total = (prev == null ? 0L : prev.longValue()) + dataLen;

                netDataTotals.put(reqId, Long.valueOf(total));

                Integer prevCnt = netChunkCounts.get(reqId);

                int cnt = (prevCnt == null ? 0 : prevCnt.intValue()) + 1;

                netChunkCounts.put(reqId, Integer.valueOf(cnt));

                if (cnt <= 8 || cnt % 20 == 0) {

                    AppLogger.info("NET-DIAG dataReceived " + reqId + " chunk#" + cnt + "=" + dataLen + " total=" + total);

                }

            } catch (Exception ignored) { }

        };

        netLoadingFinishedHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String reqId = p.path("requestId").asText("?");

                if (!netTrackedReqs.containsKey(reqId)) return;

                long encodedLen = p.path("encodedDataLength").asLong(0);

                String trackedUrl = netTrackedReqs.get(reqId);

                Long total = netDataTotals.get(reqId);

                long totVal = total == null ? 0L : total.longValue();

                AppLogger.info("NET-DIAG loadingFinished " + reqId + " url=" + trackedUrl + " encodedLen=" + encodedLen + " totalReceived=" + totVal);
        // N-103: skip getResponseBody for SSE/WS/known stream URLs.
        // Network.getResponseBody blocks until EOF; SSE streams have no EOF
        // within CdpWebSocket.SEND_TIMEOUT_MS (5s), so each call throws
        // TimeoutException AND blocks the WebSocket listener thread for 5s,
        // delaying subsequent CDP messages (incl. Runtime.evaluate).
        if (trackedUrl != null && (trackedUrl.startsWith("WS:")
                || trackedUrl.contains("event-stream")
                || trackedUrl.contains("/query")
                || trackedUrl.contains("/chat/completion")
                || trackedUrl.contains("/chat/regenerate"))) {
            AppLogger.info("NET-DIAG body " + reqId + " skipped (stream/ws)");
            return;
        }

                Map<String, Object> gb = new HashMap<>();

                gb.put("requestId", reqId);

                JsonNode resp = activeTab.send("Network.getResponseBody", gb);

                if (resp != null && resp.get("error") == null) {

                    String bodyStr = resp.path("result").path("body").asText("");

                    String truncated = bodyStr.length() > 1500 ? bodyStr.substring(0, 1500) + "...[trunc " + bodyStr.length() + "]" : bodyStr;

                    AppLogger.info("NET-DIAG body " + reqId + " (" + bodyStr.length() + " chars): " + truncated);

                } else {

                    AppLogger.warn("NET-DIAG getResponseBody " + reqId + " unavailable (error=" + (resp == null ? "null" : resp.get("error")) + ")");

                }

            } catch (Exception ex) {

                AppLogger.debug("NET-DIAG loadingFinished handler: " + ex.getMessage());

            }

        };

        netWsCreatedHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String url = p.path("url").asText("?");

                if (!url.contains("qwen.ai")) return;
                String reqId = p.path("requestId").asText("?");

                AppLogger.info("NET-DIAG ws created: url=" + url + " reqId=" + reqId);

                netTrackedReqs.put(reqId, "WS:" + url);

            } catch (Exception ignored) { }

        };

        netWsClosedHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String reqId = p.path("requestId").asText("?");

                if (!netTrackedReqs.containsKey(reqId)) return;

                AppLogger.warn("NET-DIAG ws closed: reqId=" + reqId);

            } catch (Exception ignored) { }

        };

        netWsFrameHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String reqId = p.path("requestId").asText("?");

                if (!netTrackedReqs.containsKey(reqId)) return;

                Integer prev = netChunkCounts.get("ws-" + reqId);

                int cnt = (prev == null ? 0 : prev.intValue()) + 1;

                netChunkCounts.put("ws-" + reqId, Integer.valueOf(cnt));

                if (cnt > 10) return;

                String payload = p.path("response").path("payloadData").asText("");

                String truncated = payload.length() > 300 ? payload.substring(0, 300) + "..." : payload;

                AppLogger.info("NET-DIAG ws frame#" + cnt + " " + reqId + ": " + truncated);

            } catch (Exception ignored) { }

        };

        netConsoleHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                String type = p.path("type").asText("?");

                if (!"error".equals(type) && !"warning".equals(type)) return;

                JsonNode args = p.path("args");

                StringBuilder sb = new StringBuilder();

                for (JsonNode a : args) {

                    String v = a.path("value").asText("");

                    if (v.isEmpty()) v = a.path("description").asText("");

                    if (sb.length() > 0) sb.append(" | ");

                    sb.append(v.length() > 300 ? v.substring(0, 300) + "..." : v);

                }

                
                String __payload = sb.toString();
                AppLogger.warn("NET-DIAG console." + type + ": " + __payload);

            } catch (Exception ignored) { }

        };

        netExceptionHandler = node -> {

            try {

                JsonNode p = node.get("params");

                if (p == null) return;

                JsonNode ex = p.path("exceptionDetails");

                String textEx = ex.path("text").asText("");

                String desc = ex.path("exception").path("description").asText("");

                String truncDesc = desc.length() > 800 ? desc.substring(0, 800) + "..." : desc;

                AppLogger.warn("NET-DIAG uncaught: " + textEx + " | " + truncDesc);

            } catch (Exception ignored) { }

        };

        activeTab.on("Network.requestWillBeSent", netReqHandler);

        activeTab.on("Network.responseReceived", netRespHandler);

        activeTab.on("Network.loadingFailed", netFailHandler);

        activeTab.on("Network.dataReceived", netDataReceivedHandler);

        activeTab.on("Network.loadingFinished", netLoadingFinishedHandler);

        activeTab.on("Network.webSocketCreated", netWsCreatedHandler);

        activeTab.on("Network.webSocketClosed", netWsClosedHandler);

        activeTab.on("Network.webSocketFrameReceived", netWsFrameHandler);

        activeTab.on("Runtime.consoleAPICalled", netConsoleHandler);

        activeTab.on("Runtime.exceptionThrown", netExceptionHandler);

        netDiagSubscribed = true;

        AppLogger.info("NET-DIAG: subscribed extended (Network + Runtime + WS)");

    }



    private void disableNetworkDiagnostics() {

        if (!netDiagSubscribed) return;

        if (activeTab != null) {

            try { activeTab.off("Network.requestWillBeSent", netReqHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.responseReceived", netRespHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.loadingFailed", netFailHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.dataReceived", netDataReceivedHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.loadingFinished", netLoadingFinishedHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.webSocketCreated", netWsCreatedHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.webSocketClosed", netWsClosedHandler); } catch (Exception ignored) { }

            try { activeTab.off("Network.webSocketFrameReceived", netWsFrameHandler); } catch (Exception ignored) { }

            try { activeTab.off("Runtime.consoleAPICalled", netConsoleHandler); } catch (Exception ignored) { }

            try { activeTab.off("Runtime.exceptionThrown", netExceptionHandler); } catch (Exception ignored) { }

        }

        netDiagSubscribed = false;

        netTrackedReqs.clear();

        netDataTotals.clear();

        netChunkCounts.clear();

        AppLogger.info("NET-DIAG: unsubscribed");

    }

    private static void sleep(long ms) {

        try {

            Thread.sleep(ms);

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

        }

    }



    private static String escapeJsSingleQuoted(String s) {

        if (s == null) return "";

        return s.replace("\\", "\\\\")

                .replace("'", "\\'")

                .replace("\n", "\\n")

                .replace("\r", "\\r");

    }



    private static String escapeJs(String s) {

        if (s == null) return "";

        return s.replace("\\", "\\\\").replace("\"", "\\\"");

    }






    
public void attachFile(Path path) throws CdpAttachException {

        if (path == null) {

            throw new CdpAttachException("validate", "path is null", null);

        }

        if (!Files.isRegularFile(path)) {

            throw new CdpAttachException("validate", "not a regular file: " + path, null);

        }

        if (activeTab == null) {

            throw new CdpAttachException("state", "no active tab", null);

        }

        String abs = path.toAbsolutePath().toString();

        long start = System.currentTimeMillis();

        long bytes = -1L;

        try { bytes = Files.size(path); } catch (Exception ignored) { }



        // FIX28: composer blob-img baseline before attach

        String baselineJson = evaluate("String((function(){var t=document.querySelector(" + escapeJs(QwenSelectors.INPUT) + ");if(!t)return '{\"total\":0,\"composer\":0}';function inComposer(el){var p=el;for(var i=0;i<8&&p;i++){if(p.querySelector&&p.querySelector(" + escapeJs(QwenSelectors.INPUT) + "))return true;p=p.parentElement;}return false;}var imgs=document.querySelectorAll('img[src^=\"blob:\"]');var total=imgs.length;var comp=0;for(var k=0;k<imgs.length;k++){if(inComposer(imgs[k]))comp++;}return JSON.stringify({total:total,composer:comp});})())");



        AppLogger.info("FIX28: baseline blob-img = " + baselineJson);



        int baselineComposer = 0;

        try {

            com.fasterxml.jackson.databind.JsonNode bj = new com.fasterxml.jackson.databind.ObjectMapper().readTree(baselineJson);

            baselineComposer = bj.path("composer").asInt(0);

        } catch (Exception ignored) { }



        Integer rootNodeId = nodeIdOfDocument();

        if (rootNodeId == null) {

            throw new CdpAttachException("query-input", "DOM.getDocument returned no root nodeId", null);

        }

        Integer inputNodeId = querySelectorNodeId(rootNodeId, QwenSelectors.FILE_INPUT);



        int attempts = 0;

        while (inputNodeId == null && attempts < ATTACH_CLICK_ATTEMPTS) {

            attempts++;

            try {

                String rectJson = evaluate("String((function(){var b=document.querySelector('[class*='icon-button'], [class*='paperclip'], button[aria-label*='attach' i], button[aria-label*='file' i]');if(!b)return '' ;var r=b.getBoundingClientRect();return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2});})())");

                if (rectJson != null && rectJson.contains("x")) {

                    com.fasterxml.jackson.databind.JsonNode rj = new com.fasterxml.jackson.databind.ObjectMapper().readTree(rectJson);

                    double cx = rj.path("x").asDouble();

                    double cy = rj.path("y").asDouble();

                    Map<String, Object> press = new HashMap<>();

                    press.put("type", "mousePressed");

                    press.put("x", cx);

                    press.put("y", cy);

                    press.put("button", "left");

                    press.put("clickCount", 1);

                    activeTab.send("Input.dispatchMouseEvent", press);

                    Map<String, Object> release = new HashMap<>();

                    release.put("type", "mouseReleased");

                    release.put("x", cx);

                    release.put("y", cy);

                    release.put("button", "left");

                    release.put("clickCount", 1);

                    activeTab.send("Input.dispatchMouseEvent", release);

                    AppLogger.info("CdpQwen.attachFileViaChooser: dispatched CDP mouse click at " + cx + "," + cy);

                } else {

                    AppLogger.warn("CdpQwen.attachFileViaChooser: attach button rect not found, falling back to element.click()");

                    String fix18Result = evaluate("(function(){var i=document.querySelector('input[type=file]');if(!i)return 'no-input';i.click();return 'input-clicked';})()");

                    AppLogger.info("FIX18: input.click() result = " + fix18Result);

                    if (!"input-clicked".equals(fix18Result)) {

                        String cnResult = clickNearInput();

                        AppLogger.info("FIX18: clickNearInput() result = " + cnResult);

                        if ("not-found".equals(cnResult) || "no-input".equals(cnResult)) {

                            String cnResult19 = clickNearInput();

                            AppLogger.info("FIX19: clickNearInput() result = " + cnResult19);

                            if ("not-found".equals(cnResult19) || "no-input".equals(cnResult19)) {

                                String icResult19 = evaluate("(function(){var i=document.querySelector('input[type=file]');if(!i)return 'no-input';i.click();return 'input-clicked';})()");

                                AppLogger.info("FIX19: input.click() result = " + icResult19);

                                if (!"input-clicked".equals(icResult19)) {

                                    clickAttachButton();

                                }

                            }

                        }

                    }

                }

            } catch (Exception mce) {

                AppLogger.warn("CdpQwen.attachFileViaChooser: CDP mouse click failed: " + mce.getMessage());

                clickAttachButton();

            }

            sleep(300L);

            rootNodeId = nodeIdOfDocument();

            if (rootNodeId != null) {

                inputNodeId = querySelectorNodeId(rootNodeId, QwenSelectors.FILE_INPUT);

            }

        }



        if (inputNodeId == null) {

            attachFileViaChooser(abs, bytes, start);

            return;

        }



        Map<String, Object> params = new HashMap<>();

        params.put("files", List.of(abs));

        params.put("nodeId", inputNodeId);

        JsonNode resp;

        try {

            resp = activeTab.send("DOM.setFileInputFiles", params);

        } catch (Exception e) {

            throw new CdpAttachException("set-files",

                    "DOM.setFileInputFiles exception: " + e.getMessage(), e);

        }

        if (resp == null || resp.get("error") != null) {

            throw new CdpAttachException("set-files",

                    "DOM.setFileInputFiles error: " + resp, null);

        }



        // FIX110: The call was successful. Do NOT check input.files (React clears it).

        // Just wait for the attachment to appear in the UI.

        AppLogger.info("CdpQwen.attachFile: setFileInputFiles sent, waiting for DOM...");

        try {

            waitForAttachmentVisible(5000L, baselineComposer);

            AppLogger.info("attachFile: file=" + abs + ", bytes=" + bytes + ", elapsed=" + (System.currentTimeMillis() - start) + "ms (dom)");

            return;

        } catch (CdpAttachException e) {

            AppLogger.warn("CdpQwen.attachFile: attachment did not appear after setFileInputFiles, trying DataTransfer fallback");

        }



        attachFileViaFallbacks(path, baselineComposer);

        long elapsedDt = System.currentTimeMillis() - start;

        AppLogger.info("attachFile: file=" + abs + ", bytes=" + bytes + ", elapsed=" + elapsedDt + "ms (datatransfer-fallback)");

    }



    private Integer nodeIdOfDocument() {


        Map<String, Object> params = new HashMap<>();

        params.put("depth", Integer.valueOf(-1));
        params.put("pierce", Boolean.TRUE);

        JsonNode resp;

        try {

            resp = activeTab.send("DOM.getDocument", params);

        } catch (Exception e) {

            return null;

        }

        if (resp == null || resp.get("error") != null) return null;

        JsonNode result = resp.get("result");

        if (result == null) return null;

        JsonNode root = result.get("root");

        if (root == null) return null;

        JsonNode nodeId = root.get("nodeId");

        if (nodeId == null || nodeId.isNull()) return null;

        return Integer.valueOf(nodeId.asInt());

    }



    private Integer querySelectorNodeId(Integer rootNodeId, String selector) {

        Map<String, Object> params = new HashMap<>();

        params.put("nodeId", rootNodeId);

        params.put("selector", selector);

        JsonNode resp;

        try {

            resp = activeTab.send("DOM.querySelector", params);

        } catch (Exception e) {

            return null;

        }

        if (resp == null || resp.get("error") != null) return null;

        JsonNode result = resp.get("result");

        if (result == null) return null;

        JsonNode nodeId = result.get("nodeId");

        if (nodeId == null || nodeId.isNull()) return null;

        int v = nodeId.asInt();

        return v == 0 ? null : Integer.valueOf(v);

    }



    private void clickAttachButton() {

        String expr = "(function(){var b=document.querySelector(\""

                + escapeJs(QwenSelectors.ATTACH_BUTTON)

                + "\");if(!b)return '';b.focus();b.click();return 'clicked';})()";

        evaluate(expr);

    }



    private String clickNearInput() {

        String expr =

                "(function(){"

                + "var i=document.querySelector('input[type=file]');if(!i)return 'no-input';"

                + "var p=i.parentElement;"

                + "if(p){"

                + "  var sib=Array.from(p.children).filter(function(e){return e!==i && (e.tagName==='BUTTON'||e.getAttribute('role')==='button'||(e.tagName||'').toUpperCase()==='SVG');});"

                + "  if(sib.length){sib[0].click();return 'clicked-parent-'+sib[0].tagName+'.'+((sib[0].className||'').toString().slice(0,30));}"

                + "}"

                + "var gp=p&&p.parentElement;"

                + "if(gp){"

                + "  var gsib=Array.from(gp.children).filter(function(e){return e!==p && (e.tagName==='BUTTON'||e.getAttribute('role')==='button'||(e.tagName||'').toUpperCase()==='SVG');});"

                + "  if(gsib.length){gsib[0].click();return 'clicked-grandparent-'+gsib[0].tagName+'.'+((gsib[0].className||'').toString().slice(0,30));}"

                + "}"

                + "return 'not-found';"

                + "})()";

        return evaluate(expr);

    }

    private void clickComposerButton() {

        try {

            String rectJson = evaluate("String((function(){var i=document.querySelector('input[type=file]');if(!i)return '';var p=i.parentElement;if(!p)return '';var btn=null;for(var k=0;k<p.children.length;k++){var c=p.children[k];if(c===i)continue;if(c.tagName==='BUTTON'||(c.getAttribute&&c.getAttribute('role')==='button')){btn=c;break;}}if(!btn)return '';var r=btn.getBoundingClientRect();if(r.width===0||r.height===0)return '';return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2});})())");

            if (rectJson != null && rectJson.contains("x")) {

                com.fasterxml.jackson.databind.JsonNode rj = new com.fasterxml.jackson.databind.ObjectMapper().readTree(rectJson);

                double cx = rj.path("x").asDouble();

                double cy = rj.path("y").asDouble();

                Map<String, Object> press = new HashMap<>();

                press.put("type", "mousePressed");

                press.put("x", cx); press.put("y", cy);

                press.put("button", "left"); press.put("clickCount", 1);

                activeTab.send("Input.dispatchMouseEvent", press);

                sleep(50L);

                Map<String, Object> release = new HashMap<>();

                release.put("type", "mouseReleased");

                release.put("x", cx); release.put("y", cy);

                release.put("button", "left"); release.put("clickCount", 1);

                activeTab.send("Input.dispatchMouseEvent", release);

                AppLogger.info("FIX20: CDP mouse click on composer button at " + cx + "," + cy);

                return;

            }

            AppLogger.info("FIX20: composer button rect not found");

        } catch (Exception e) {

            AppLogger.warn("FIX20: clickComposerButton mouse failed: " + e.getMessage());

        }

        String cnr = clickNearInput();

        AppLogger.info("FIX20: clickNearInput() = " + cnr);

        if ("not-found".equals(cnr) || "no-input".equals(cnr)) {

            String icr = evaluate("(function(){var i=document.querySelector('input[type=file]');if(!i)return 'no-input';i.click();return 'input-clicked';})()");

            AppLogger.info("FIX20: input.click() = " + icr);

            if (!"input-clicked".equals(icr)) {

                clickAttachButton();

            }

        }

    }








    private void waitForAttachmentVisible(long timeoutMs) throws CdpAttachException {

        // Simple length check (used by attachFileViaChooser fallback; keeps backward-compat with existing test).

        long deadline = System.currentTimeMillis() + timeoutMs;

        String expr = "String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.ATTACHMENT_NODE) + "\").length)";

        while (System.currentTimeMillis() < deadline) {

            String v = evaluate(expr);

            try {

                if (v != null && Long.parseLong(v) > 0L) return;

            } catch (NumberFormatException ignored) { }

            sleep(ATTACH_POLL_MS);

        }

        throw new CdpAttachException("wait-upload",

                "attachment did not appear in DOM within " + timeoutMs + " ms", null);

    }




    private void waitForAttachmentVisible(long timeoutMs, int baselineComposer) throws CdpAttachException {

        long startMs = System.currentTimeMillis();

        long deadline = startMs + timeoutMs;

        long lastDiagMs = 0L;

        long lastDumpMs = 0L;

        while (System.currentTimeMillis() < deadline) {

            String json = evaluate("String((function(){var t=document.querySelector(" + escapeJs(QwenSelectors.INPUT) + ");if(!t)return '{\"composerBlob\":-1,\"totalBlob\":-1,\"attachNodes\":-1}';function inComposer(el){var p=el;for(var i=0;i<8&&p;i++){if(p.querySelector&&p.querySelector(" + escapeJs(QwenSelectors.INPUT) + "))return true;p=p.parentElement;}return false;}var imgs=document.querySelectorAll('img[src^=\"blob:\"]');var total=imgs.length;var comp=0;for(var k=0;k<imgs.length;k++){if(inComposer(imgs[k]))comp++;}var an=document.querySelectorAll(\"" + escapeJs(QwenSelectors.ATTACHMENT_NODE) + "\").length;return JSON.stringify({composerBlob:comp,totalBlob:total,attachNodes:an});})())");

            int curComposer = -1;

            try {

                com.fasterxml.jackson.databind.JsonNode j = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);

                curComposer = j.path("composerBlob").asInt(-1);

            } catch (Exception ignored) { }

            if (curComposer > baselineComposer) {

                AppLogger.info("FIX28: attachment appeared after " + (System.currentTimeMillis() - startMs) + "ms (composerBlob=" + curComposer + " baseline=" + baselineComposer + ")");

                return;

            }

            long now = System.currentTimeMillis();

            if (now - lastDiagMs >= 2000L) {

                lastDiagMs = now;

                AppLogger.info("FIX28: waitForAttachment " + (now - startMs) + "ms json = " + json + " baseline=" + baselineComposer);

            }

            if (now - lastDumpMs >= 6000L) {

                lastDumpMs = now;

                try {

                    String dump = evaluate("JSON.stringify(Array.from(document.querySelectorAll('img[src^=\"blob:\"]')).slice(0,10).map(function(e){var p=e.parentElement;return {cls:(e.className||'').toString().slice(0,40),alt:(e.alt||'').slice(0,20),nw:e.naturalWidth,nh:e.naturalHeight,parentTag:p?p.tagName:'?',parentCls:p?(p.className||'').toString().slice(0,40):'?'};}))");

                    AppLogger.info("FIX28: blob-img dump = " + dump);

                } catch (Exception ignoredDump) { }

            }

            sleep(ATTACH_POLL_MS);

        }

        throw new CdpAttachException("wait-upload",

                "attachment did not appear in DOM within " + timeoutMs + " ms (baseline=" + baselineComposer + ")", null);

    }



    

private void attachFileViaFallbacks(Path path, int baselineComposer) throws CdpAttachException {
    // Single method: DataTransfer with change event only. No setter, no DragEvent, no PasteEvent.
    attachFileViaDataTransfer(path);
    waitForAttachmentVisible(ATTACH_VISIBLE_TIMEOUT_MS, baselineComposer);
}

private boolean attachFileViaDragEvent(Path path) {

        try {

            String abs = path.toAbsolutePath().toString();



            // FIX25: install drop listener for diagnostics

            try {

                evaluate("(function(){window.__dropDiag={count:0,events:[]};if(window.__dropListener){document.removeEventListener('drop',window.__dropListener,true);}window.__dropListener=function(e){window.__dropDiag.count++;var dt=e.dataTransfer;window.__dropDiag.events.push({isTrusted:e.isTrusted,files:dt?dt.files.length:-1,items:dt?dt.items.length:-1,types:dt?Array.from(dt.types):[],target:e.target?(e.target.tagName+'.'+(e.target.className||'').toString().slice(0,40)):'?'});};document.addEventListener('drop',window.__dropListener,true);return 'installed';})()");

            } catch (Exception ignored) { }



            // FIX25: Playwright-style dragData (empty items, files only)

            Map<String, Object> dragData = new HashMap<>();

            dragData.put("items", List.of());

            dragData.put("files", List.of(abs));

            dragData.put("dragOperationsMask", Integer.valueOf(1));



            // FIX25: try two drop targets: viewport-center, then input-parent-center

            String[] targets = {"viewport-center", "input-parent"};

            for (String target : targets) {

                String coordJson = target.equals("viewport-center")

                        ? evaluate("JSON.stringify({x:Math.round(window.innerWidth/2),y:Math.round(window.innerHeight/2)})")

                        : evaluate("JSON.stringify((function(){var i=document.querySelector('input[type=file]');if(!i)return null;var p=i.parentElement;if(!p)return null;var r=p.getBoundingClientRect();if(r.width<=0||r.height<=0)return null;return {x:Math.round(r.left+r.width/2),y:Math.round(r.top+r.height/2)};})())");

                if (coordJson == null || !coordJson.contains("x")) {

                    AppLogger.info("FIX25: skip " + target + " (no coords)");

                    continue;

                }

                double cx;

                double cy;

                try {

                    com.fasterxml.jackson.databind.JsonNode rj = new com.fasterxml.jackson.databind.ObjectMapper().readTree(coordJson);

                    cx = rj.path("x").asDouble();

                    cy = rj.path("y").asDouble();

                } catch (Exception pe) {

                    AppLogger.warn("FIX25: parse " + target + " coords failed: " + pe.getMessage());

                    continue;

                }



                AppLogger.info("FIX25: drop attempt " + target + " at " + cx + "," + cy + " (empty-items)");

                for (String phase : new String[]{"dragEnter", "dragOver", "drop"}) {

                    Map<String, Object> params = new HashMap<>();

                    params.put("type", phase);

                    params.put("x", cx);

                    params.put("y", cy);

                    params.put("data", dragData);

                    try {

                        activeTab.send("Input.dispatchDragEvent", params);

                    } catch (Exception pe) {

                        AppLogger.warn("FIX25: " + phase + " failed: " + pe.getMessage());

                    }

                    sleep(80L);

                }

                sleep(500L);



                String cardsCount = evaluate("String(document.querySelectorAll(\"" + escapeJs(QwenSelectors.ATTACHMENT_NODE) + "\").length)");

                String inputFiles = evaluate("String((function(){var i=document.querySelector('input[type=file]');return i && i.files ? i.files.length : -1;})())");

                AppLogger.info("FIX25: after " + target + " attachNodes=" + cardsCount + " inputFiles=" + inputFiles);

                try {

                    if (Long.parseLong(cardsCount) > 0L) {

                        AppLogger.info("FIX25: SUCCESS via " + target);

                        return true;

                    }

                } catch (NumberFormatException ignored) { }

            }



            // FIX25: final diagnostic

            try {

                String diag = evaluate("JSON.stringify(window.__dropDiag)");

                AppLogger.info("FIX25: dropDiag = " + diag);

            } catch (Exception ignored) { }

            return false; // FIX27: caller decides based on DOM state

        } catch (Exception e) {

            AppLogger.warn("FIX25: dragEvent failed: " + e.getMessage());

            return false;

        }

    }



    private void attachFileViaPasteEvent(Path path) {

        try {

            byte[] fileBytes = Files.readAllBytes(path);

            String base64 = java.util.Base64.getEncoder().encodeToString(fileBytes);

            String fileName = path.getFileName().toString();

            String mimeType = java.net.URLConnection.guessContentTypeFromName(fileName);

            if (mimeType == null) mimeType = "application/octet-stream";

            String safeName = fileName.replace("\\", "\\\\").replace("'", "\\'");

            String safeMime = mimeType.replace("'", "\\'");

            StringBuilder js = new StringBuilder();

            js.append("(function(){");

            js.append("var t=document.querySelector(" + escapeJs(QwenSelectors.INPUT) + ");if(!t)return 'no-textarea';");

            js.append("try{");

            js.append("var b64='").append(base64).append("';");

            js.append("var bin=atob(b64);");

            js.append("var bytes=new Uint8Array(bin.length);");

            js.append("for(var k=0;k<bin.length;k++)bytes[k]=bin.charCodeAt(k);");

            js.append("var file=new File([bytes],'").append(safeName).append("',{type:'").append(safeMime).append("'});");

            js.append("var dt=new DataTransfer();");

            js.append("dt.items.add(file);");

            js.append("var ev=new ClipboardEvent('paste',{clipboardData:dt,bubbles:true,cancelable:true});");

            js.append("t.dispatchEvent(ev);");

            js.append("return 'paste-dispatched';");

            js.append("}catch(e){return 'err-'+e.message;}");

            js.append("})()");

            String result = evaluate(js.toString());

            AppLogger.info("FIX27: paste event result = " + result);

        } catch (Exception e) {

            AppLogger.warn("FIX27: paste event failed: " + e.getMessage());

        }

    }



    private boolean attachFileViaDataTransfer(Path path) {
        try {
            byte[] fileBytes = Files.readAllBytes(path);
            String base64 = java.util.Base64.getEncoder().encodeToString(fileBytes);
            String fileName = path.getFileName().toString();
            String mimeType = java.net.URLConnection.guessContentTypeFromName(fileName);
            if (mimeType == null) mimeType = "application/octet-stream";
            String safeName = fileName.replace("\\", "\\\\").replace("'", "\\'");
            String safeMime = mimeType.replace("'", "\\'");

            // Use a synthetic drop event on the composer textarea.
            // Legacy ComposerAttachments listens for drop, not change.
            StringBuilder a = new StringBuilder();
            a.append("(function(){");
            a.append("var t=document.querySelector(" + escapeJs(QwenSelectors.INPUT) + ");if(!t)return 'no-textarea';");
            a.append("try{");
            a.append("var b64='").append(base64).append("';");
            a.append("var bin=atob(b64);");
            a.append("var bytes=new Uint8Array(bin.length);");
            a.append("for(var k=0;k<bin.length;k++)bytes[k]=bin.charCodeAt(k);");
            a.append("var file=new File([bytes],'").append(safeName).append("',{type:'").append(safeMime).append("'});");
            a.append("var dt=new DataTransfer();");
            a.append("dt.items.add(file);");
            a.append("var ev=new DragEvent('drop',{dataTransfer:dt,bubbles:false,cancelable:true});");
            a.append("t.dispatchEvent(ev);");
            a.append("return 'drop-dispatched';");
            a.append("}catch(e){return 'err-'+e.message;}");
            a.append("})()");

            String result = evaluate(a.toString());
            AppLogger.info("FIX103: drop event result = " + result);
            return true;
        } catch (Exception e) {
            AppLogger.warn("FIX103: drop event failed: " + e.getMessage());
            return false;
        }
    }

private void attachFileViaChooser(String abs, long bytes, long start) throws CdpAttachException {

        CompletableFuture<Integer> chooserFuture = new CompletableFuture<>();

        Consumer<JsonNode> handler = node -> {

            try {

                JsonNode params = node.get("params");

                if (params == null) return;

                JsonNode bid = params.get("backendNodeId");

                if (bid == null || bid.isNull()) return;

                chooserFuture.complete(Integer.valueOf(bid.asInt()));

            } catch (Exception ignored) { /* timeout handles the rest */ }

        };



        boolean interceptEnabled = false;
        boolean handlerRegistered = false;

        try {

            Map<String, Object> enable = new HashMap<>();

            enable.put("enabled", Boolean.TRUE);

            JsonNode en = activeTab.send("Page.setInterceptFileChooserDialog", enable);

            if (en != null && en.get("error") == null) interceptEnabled = true;



            activeTab.on("Page.fileChooserOpened", handler);
            handlerRegistered = true;



            clickComposerButton();



            Integer backendNodeId;

            try {

                backendNodeId = chooserFuture.get(CHOOSER_TIMEOUT_MS, TimeUnit.MILLISECONDS);

            } catch (TimeoutException te) {

                throw new CdpAttachException("chooser",

                        "Page.fileChooserOpened not received within " + CHOOSER_TIMEOUT_MS + " ms", te);

            } catch (Exception e) {

                throw new CdpAttachException("chooser",

                        "waiting for file chooser failed: " + e.getMessage(), e);

            }



            Map<String, Object> set = new HashMap<>();

            set.put("files", List.of(abs));

            set.put("backendNodeId", backendNodeId);

            JsonNode resp;

            try {

                resp = activeTab.send("DOM.setFileInputFiles", set);

            } catch (Exception e) {

                throw new CdpAttachException("set-files",

                        "DOM.setFileInputFiles (chooser) exception: " + e.getMessage(), e);

            }

            if (resp == null || resp.get("error") != null) {

                throw new CdpAttachException("set-files",

                        "DOM.setFileInputFiles (chooser) error: " + resp, null);

            }

            waitForAttachmentVisible(ATTACH_VISIBLE_TIMEOUT_MS);

            long elapsed = System.currentTimeMillis() - start;

            AppLogger.info("attachFile: file=" + abs + ", bytes=" + bytes + ", elapsed=" + elapsed + "ms (chooser)");

        } finally {

            if (handlerRegistered) { try { activeTab.off("Page.fileChooserOpened", handler); } catch (Exception ignored) { /* best effort */ } }
            if (interceptEnabled) {

                try {

                    Map<String, Object> disable = new HashMap<>();

                    disable.put("enabled", Boolean.FALSE);

                    activeTab.send("Page.setInterceptFileChooserDialog", disable);

                } catch (Exception ignored) { /* best effort */ }

            }

        }

    }

}
