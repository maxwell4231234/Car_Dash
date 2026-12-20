package com.maxwell.cardash;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import java.util.HashSet;

/**
 * 无障碍服务：只记录「当前前台窗口的包名」，用来判断车机是否停留在主界面。
 * 不读取、不保存任何屏幕内容。需要在系统设置 → 无障碍里开启一次。
 */
public class HomeWatchService extends AccessibilityService {

    public static volatile boolean connected = false;
    public static volatile String fgPkg = "";
    public static volatile long fgTs = 0;

    private final HashSet<String> ignore = new HashSet<String>();

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
        if (ignore.isEmpty()) {
            ignore.add("com.android.systemui");
            ignore.add("android");
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    for (InputMethodInfo mi : imm.getEnabledInputMethodList()) ignore.add(mi.getPackageName());
                }
            } catch (Throwable ignored) {}
        }
        Logger.log("a11y", "connected");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        CharSequence p = e.getPackageName();
        if (p == null) return;
        String s = p.toString();
        if (s.length() == 0 || ignore.contains(s)) return;
        fgPkg = s;
        fgTs = System.currentTimeMillis();
    }

    @Override public void onInterrupt() {}

    @Override public boolean onUnbind(Intent intent) {
        connected = false;
        fgPkg = "";
        Logger.log("a11y", "unbind");
        return super.onUnbind(intent);
    }
}
