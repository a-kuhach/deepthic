package com.freemaf.agent.winapi;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;

public final class WinApiService {

    public static final User32 USER32 = Native.load("user32", User32.class);
    public static final Kernel32 KERNEL32 = Native.load("kernel32", Kernel32.class);

    public static final int CF_HDROP = 15;
    public static final int GMEM_MOVEABLE = 0x0002;

    private WinApiService() {}

    public static int dpiToPercent(int dpi) {
        if (dpi <= 0) return 0;
        return (int) Math.round(dpi / 96.0 * 100.0);
    }

    public static int systemScalePercent() {
        try {
            int dpi = USER32.GetDpiForSystem();
            return dpiToPercent(dpi);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static int windowScalePercent(Pointer hwnd) {
        if (hwnd == null) return 0;
        try {
            int dpi = USER32.GetDpiForWindow(hwnd);
            return dpiToPercent(dpi);
        } catch (Throwable t) {
            return 0;
        }
    }

    public interface User32 extends StdCallLibrary {
        int GetAsyncKeyState(int vKey);
        Pointer GetForegroundWindow();
        boolean SetForegroundWindow(Pointer hwnd);
        boolean OpenClipboard(Pointer hWndNewOwner);
        boolean CloseClipboard();
        boolean EmptyClipboard();
        Pointer SetClipboardData(int uFormat, Pointer hMem);
        boolean IsClipboardFormatAvailable(int format);
        int GetDpiForSystem();
        int GetDpiForWindow(Pointer hwnd);
    }

    public interface Kernel32 extends StdCallLibrary {
        Pointer OpenProcess(int dwDesiredAccess, boolean bInheritHandle, int dwProcessId);
        boolean CloseHandle(Pointer hObject);
        Pointer GlobalAlloc(int uFlags, int dwBytes);
        Pointer GlobalLock(Pointer hMem);
        boolean GlobalUnlock(Pointer hMem);
        Pointer GlobalFree(Pointer hMem);
    }
}
