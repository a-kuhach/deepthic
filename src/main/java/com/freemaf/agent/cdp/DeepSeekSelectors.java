package com.freemaf.agent.cdp;
/**
 * Hard-coded Qwen Chat DOM selectors. Calibration is not used in the CDP path.
 * The class name stays DeepSeekSelectors until the mechanical rename in step 1.7.
 * All selectors are language-agnostic: chat.qwen.ai aria-labels are localized.
 * Verified live on 2026-12-14 against the logged-in TEST profile in the wide desktop layout.
 */
public final class DeepSeekSelectors {

    private DeepSeekSelectors() {}

    /** Message composer textarea. Never the Monaco decoy textarea.inputarea / .ime-text-area. */
    public static final String INPUT = "textarea.message-input-textarea";

    /** Assistant answer slot: exactly one element per assistant answer, none inside user messages. */
    public static final String ASSISTANT_MESSAGE = "div.chat-response-message-right";

    /** Broad detector for rendered chat content - used by open() to detect restored history. */
    public static final String ANY_MESSAGE_OR_CODE = "div.chat-response-message-right, pre.qwen-markdown-code";

    /** Code block inside an assistant answer. DOM text is polluted and virtualized; not a copy source. */
    public static final String CODE_BLOCK = "pre.qwen-markdown-code";

    /** Class token shared by the per-block Copy and Download header actions; disambiguation lands in 1.5. */
    public static final String CODE_HEADER_TOKEN = "qwen-markdown-code-header";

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

    /** File input for DOM.setFileInputFiles. Qwen verification is step 1.6. */
    public static final String FILE_INPUT = "input[type='file']";

    /** Attach button fallback. Qwen verification is step 1.6. */
    public static final String ATTACH_BUTTON = "button[aria-label*='attach'], button[aria-label*='\u0444\u0430\u0439\u043b'], button[aria-label*='Attach'], [data-testid='attach-button']";

    /** Attachment node after upload. Qwen verification is step 1.6. */
    public static final String ATTACHMENT_NODE = "[data-file-name], [class*='attachment'], [class*='file-item'], [class*='file-card'], [class*='file-preview'], [class*='attach'], [class*='upload'], [data-testid*='file'], [data-testid*='attach'], [class*='image-preview'], [class*='thumbnail']";
}
