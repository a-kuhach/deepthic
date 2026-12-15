package com.freemaf.agent.cdp;
/**
 * Hard-coded Qwen Chat DOM selectors. Calibration is not used in the CDP path.
 * The class name stays QwenSelectors until the mechanical rename in step 1.7.
 * All selectors are language-agnostic: chat.qwen.ai aria-labels are localized.
 * Verified live on 2026-12-14 against the logged-in TEST profile in the wide desktop layout.
 */
public final class QwenSelectors {

    private QwenSelectors() {}

    /** Message composer textarea. Never the Monaco decoy textarea.inputarea / .ime-text-area. */
    public static final String INPUT = "textarea.message-input-textarea";

    /** Assistant answer slot: exactly one element per assistant answer, none inside user messages. */
    public static final String ASSISTANT_MESSAGE = "div.chat-response-message-right";

    /** Broad detector for rendered chat content - used by open() to detect restored history. */
    public static final String ANY_MESSAGE_OR_CODE = "div.chat-response-message-right, pre.qwen-markdown-code";

    /** Code block inside an assistant answer. DOM text is polluted and virtualized; not a copy source. */
    public static final String CODE_BLOCK = "pre.qwen-markdown-code";

    /** Container div class of the code-block header; NOT the Copy/Download button token. */
    public static final String CODE_HEADER_TOKEN = "qwen-markdown-code-header";

    /** Candidate Copy/Download header action buttons; icon id is the discriminator (measured 1.5.2). */
    public static final String CODE_COPY_BUTTON = "button.qwen-markdown-code-header-action-item";

    /** Structural Copy discriminator: svg use id. Download is #qwpcicon-download. */
    public static final String CODE_COPY_ICON = "#qwpcicon-copy";

    /** Send button. Rendered only while the composer is non-empty. */
    public static final String SEND_BUTTON = "button.send-button";

    /** Stop button. Presence is the only generation-in-progress signal. */
    public static final String STOP_BUTTON = "button.stop-button";

    /** Quota banner occupying the assistant slot. Short-circuits the wait; never clicked. */
    public static final String QUOTA_BANNER = "section[data-testid=exceed-limit-error-card]";

    /** Logged-in marker; absent when the profile is signed out. */
    public static final String LOGIN_MARKER = "div.user-content";

    /** Account nickname. The plan badge and the base64 avatar are not identity. */
    public static final String NICKNAME = "div.user-menu-btn-text";

    /** Desktop layout class prefix; a wide window is mandatory. */
    public static final String DESKTOP_PREFIX = "wms-";

    /** Mobile layout class prefix; out of scope, detected only to fail fast. */
    public static final String MOBILE_PREFIX = "mms-";

    /** Dual-variant answer wrapper. */
    public static final String DUAL_MESSAGE = "[class*=qwen-chat-message-dual-message]";

    /** Variant selection button, one per dual card. */
    public static final String PREFER_BUTTON = "button.smrm-card__prefer-btn";

    /** Sibling variant counter text (1/2, 2/2). */
    public static final String SIBLINGS_TEXT = "[class*=qwen-chat-ui-packages-siblings-text]";

    /** Model picker trigger candidates; first with non-empty text and non-zero width wins. */
    public static final String MODEL_TRIGGER = "[class*=wms-trigger]";

    /** Model picker option rows. Standard ARIA role only; localized labels are never used. */
    public static final String MODEL_OPTION = "[role=option]";

    /** Class token of the model name text; the trusted click targets its centre, not the row. */
    public static final String MODEL_OPTION_NAME = "wms-list__name-text";

    /** Selected-option modifier, read right after the pick without reopening the picker. */
    public static final String MODEL_SELECTED_TOKEN = "--selected";

    /** Target model at session open (D29). The generation-16 switch is S2.4. */
    public static final String MODEL_NAME_QWEN4_MAX = "Qwen4-Max";

    /** Sidebar fixed-list item count; part of the hydration-stability signal (1.4.1 iter9). */
    public static final String SIDEBAR_ITEM = "div.sidebar-entry-fixed-list__item";

    /** History link count; part of the hydration-stability signal (1.4.1 iter9). */
    public static final String HISTORY_LINK = "a.chat-item-drag-link";

    /** File input for DOM.setFileInputFiles. Qwen verification is step 1.6. */
    public static final String FILE_INPUT = "input[type='file']";

    /** Attach button fallback. Qwen verification is step 1.6. */
    public static final String ATTACH_BUTTON = "button[aria-label*='attach'], button[aria-label*='\u0444\u0430\u0439\u043b'], button[aria-label*='Attach'], [data-testid='attach-button']";

    /** Attachment node after upload. Qwen verification is step 1.6. */
    public static final String ATTACHMENT_NODE = "[data-file-name], [class*='attachment'], [class*='file-item'], [class*='file-card'], [class*='file-preview'], [class*='attach'], [class*='upload'], [data-testid*='file'], [data-testid*='attach'], [class*='image-preview'], [class*='thumbnail']";
}
