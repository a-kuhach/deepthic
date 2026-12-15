package com.freemaf.agent.cdp;
/**
 * Runtime exception for CDP file-attach failures.
 *
 * Stage identifies where the failure occurred:
 *   validate    - path is null or is not a regular file
 *   state       - no active tab
 *   drop-target - composer drop handler not mounted, or unreadable drop point
 *   drag-drop   - Input.dispatchDragEvent phase failed or returned an error
 *   wait-upload - attachment not ready within the cap, or the site rejected the drop
 */
public final class CdpAttachException extends RuntimeException {

    private final String stage;
    private final String detail;

    public CdpAttachException(String stage, String detail, Throwable cause) {
        super("CDP attach [" + stage + "]: " + detail, cause);
        this.stage = stage;
        this.detail = detail;
    }

    public String getStage() { return stage; }

    public String getDetail() { return detail; }
}
