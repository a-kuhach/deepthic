package com.freemaf.agent;

import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import com.freemaf.agent.winapi.WinApiService;
import com.sun.jna.Pointer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Clipboard access for the active CDP extraction path and for legacy text/file input.
 *
 * Active path (D35): CdpQwen.readLastResponse clicks the per-block Copy control and reads
 * the copied code body here under the sentinel protocol. DOM pre.innerText is polluted by the
 * language label and the line-number gutter and is virtualized, so it is never a copy source.
 * CDP attachments use DOM.setFileInputFiles and never touch this class; setFiles (CF_HDROP)
 * stays for the legacy InputSimulator path until S5.
 *
 * The OS clipboard is one global resource shared by every framework instance. CLIPBOARD_LOCK
 * serializes all access and the extraction sequence holds it end to end (R2). The lock is
 * reentrant, so the coarse-grained extraction lock nests safely over these methods.
 */
// DECISION D35 [j01]: code extraction via the per-block Copy button plus the OS clipboard is the ACTIVE
//   path, so this service is un-deprecated and NOT removed with the other legacy classes. The sentinel
//   protocol guards every copy. CLIPBOARD_LOCK serializes access across browser instances because the OS
//   clipboard is one global resource, per the MASTER_PLAN clipboard risk mitigation; pre.innerText is never a source.
public final class ClipboardService {

    private static final long CLIPBOARD_TIMEOUT_MS = 2000L;

    /** Single global clipboard coordination point shared by all instances; reentrant. */
    public static final ReentrantLock CLIPBOARD_LOCK = new ReentrantLock();

    public void setText(String text) {
        CLIPBOARD_LOCK.lock();
        try {
            flushClipboard();
            getClipboard().setContents(new StringSelection(text), null);
        } finally {
            CLIPBOARD_LOCK.unlock();
        }
    }

    public String getText() throws Exception {
        CLIPBOARD_LOCK.lock();
        try {
            Transferable transferable = getClipboard().getContents(null);
            if (transferable != null && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                return (String) transferable.getTransferData(DataFlavor.stringFlavor);
            }
            throw new IllegalStateException("Clipboard text unavailable");
        } finally {
            CLIPBOARD_LOCK.unlock();
        }
    }

    public String getTextWithRetry() throws Exception {
        CLIPBOARD_LOCK.lock();
        try {
            long deadline = System.currentTimeMillis() + CLIPBOARD_TIMEOUT_MS;
            while (System.currentTimeMillis() < deadline) {
                try { return getText(); }
                catch (IllegalStateException e) { Thread.sleep(100L); }
            }
            return getText();
        } finally {
            CLIPBOARD_LOCK.unlock();
        }
    }

    public void flushClipboard() {
        CLIPBOARD_LOCK.lock();
        try {
            try { getClipboard().setContents(new StringSelection(""), null); }
            catch (RuntimeException ignored) { }
        } finally {
            CLIPBOARD_LOCK.unlock();
        }
    }

    private Clipboard getClipboard() {
        return Toolkit.getDefaultToolkit().getSystemClipboard();
    }

    public void setFiles(List<File> files) {
        CLIPBOARD_LOCK.lock();
        try {
            if (files == null || files.isEmpty()) throw new IllegalArgumentException("files must not be empty");
            byte[] data = buildDropFilesData(files);
            Pointer hMem = WinApiService.KERNEL32.GlobalAlloc(WinApiService.GMEM_MOVEABLE, data.length);
            if (hMem == null) throw new IllegalStateException("GlobalAlloc failed");
            boolean locked = false;
            try {
                Pointer p = WinApiService.KERNEL32.GlobalLock(hMem);
                if (p == null) throw new IllegalStateException("GlobalLock failed");
                locked = true;
                p.write(0L, data, 0, data.length);
            } finally {
                if (locked) WinApiService.KERNEL32.GlobalUnlock(hMem);
            }
            if (!openClipboardWithRetry(20, 50L)) {
                WinApiService.KERNEL32.GlobalFree(hMem);
                throw new IllegalStateException("OpenClipboard failed");
            }
            try {
                WinApiService.USER32.EmptyClipboard();
                Pointer result = WinApiService.USER32.SetClipboardData(WinApiService.CF_HDROP, hMem);
                if (result == null) {
                    WinApiService.KERNEL32.GlobalFree(hMem);
                    throw new IllegalStateException("SetClipboardData failed");
                }
            } finally {
                WinApiService.USER32.CloseClipboard();
            }
        } finally {
            CLIPBOARD_LOCK.unlock();
        }
    }

    private static boolean openClipboardWithRetry(int attempts, long delayMs) {
        for (int i = 0; i < attempts; i++) {
            if (WinApiService.USER32.OpenClipboard(null)) return true;
            try { Thread.sleep(delayMs); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    static byte[] buildDropFilesData(List<File> files) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLEInt(out, 20);
        writeLEInt(out, 0);
        writeLEInt(out, 0);
        writeLEInt(out, 0);
        writeLEInt(out, 1);
        for (File f : files) {
            String path = f.getAbsolutePath();
            for (int i = 0; i < path.length(); i++) writeLEShort(out, (short) path.charAt(i));
            writeLEShort(out, (short) 0);
        }
        writeLEShort(out, (short) 0);
        return out.toByteArray();
    }

    private static void writeLEInt(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 24) & 0xFF);
    }

    private static void writeLEShort(ByteArrayOutputStream out, short v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
    }
}
