package com.maxwell.cardash;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

/** 全屏仪表盘 */
public class MainActivity extends Activity implements DashView.Listener {

    private static final int REQ_LOC = 1001;
    private DashView view;
    private boolean hintShown = false;
    private float lastBrightness = Float.NaN;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 27) {
            try {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            } catch (Throwable ignored) {}
        }
        hideSystemBars();
        // 系统栏被通知栏/弹窗/音量条呼出后，自动重新隐藏（保留全屏）
        try {
            getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(vis -> {
                if ((vis & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0
                        || (vis & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) {
                    hideSystemBars();
                }
            });
        } catch (Throwable ignored) {}
        startDashService();

        view = new DashView(this, DashState.get());
        view.setListener(this);
        setContentView(view);

        if (!hasLocation()) requestLocPermission();
    }

    private void startDashService() {
        try {
            Intent s = new Intent(this, DashService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(s);
            else startService(s);
        } catch (Throwable ignored) {}
    }

    private boolean hasLocation() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocPermission() {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
        } catch (Throwable ignored) {}
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_LOC) {
            boolean ok = false;
            if (results != null) {
                for (int r : results) if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            }
            Toast.makeText(this, ok ? "定位权限已授予" : "未授予定位权限，经纬度/海拔将无法获取", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        hideSystemBars();
        startDashService();
        if (!hintShown) {
            hintShown = true;
            DashState st = DashState.get();
            if (!st.overlayOk || !(st.a11yOk || st.usageOk)) {
                Toast.makeText(this, "点顶部「自动启动」完成授权；如长时间未生效，先点一下即可", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        hideSystemBars();
    }

    private void hideSystemBars() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        } catch (Throwable ignored) {}
    }

    /** 单击顶部栏：按 定位 → 悬浮窗 → 无障碍 的顺序补齐自动启动所需授权 */
    @Override public void onSetupClick() {
        if (!hasLocation()) {
            requestLocPermission();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请允许「显示在其他应用上层」，否则后台无法自动弹出仪表盘", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {}
            return;
        }
        DashState st = DashState.get();
        if (!st.a11yOk && !st.usageOk) {
            Toast.makeText(this, "请开启无障碍服务「雪佛兰仪表 · 主界面守护」（或用 README 里的 adb 命令）", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Throwable ignored) {}
            return;
        }
        Toast.makeText(this, "自动启动授权已就绪", Toast.LENGTH_SHORT).show();
    }

    /** 长按 1.2 秒清零：界面自己画进度环 + 2 秒提示条，这里只负责改数据 */
    @Override public void onResetLongPress() {
        DashService s = DashService.INSTANCE;
        if (s != null) {
            s.resetTrip();
        } else {
            DashState st = DashState.get();
            st.driveMs = 0;
            st.distanceKm = 0;
            st.tripMaxKmh = 0f;
            st.todayDriveMs = 0;
            st.todayDistanceKm = 0;
            st.todayMaxKmh = 0f;
            DashState.notifyChanged();
        }
    }

    /** 点顶部日/夜模式胶囊：自动 → 手动日间 → 手动夜间 → 自动 */
    @Override public void onModeChipClick() {
        DashService s = DashService.INSTANCE;
        if (s != null) {
            s.cycleModeOverride();
            DashState st = DashState.get();
            String tip = st.modeOverride == 1 ? "已固定日间模式（再点切手动夜间）"
                    : st.modeOverride == 2 ? "已固定夜间模式（再点切回自动）"
                    : "已恢复自动日/夜切换";
            Toast.makeText(this, tip, Toast.LENGTH_SHORT).show();
        } else {
            DashState st = DashState.get();
            st.modeOverride = (st.modeOverride + 1) % 3;
            st.dayMode = st.modeOverride == 1 || (st.modeOverride == 0 && st.autoDay);
            DashState.notifyChanged();
        }
    }

    /** 隐藏退出手势：左下角 5 连点 → 回桌面 */
    @Override public void onExitTap() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
            Toast.makeText(this, "已退出雪佛兰仪表（后台服务继续运行，主界面停留 10 分钟或重启后自动恢复）", Toast.LENGTH_LONG).show();
            finish();
        } catch (Throwable ignored) {}
    }

    /** 按日/夜/屏保状态设置窗口亮度，不必依赖系统自动亮度 */
    @Override public void onBrightness(float b) {
        if (!Float.isNaN(lastBrightness) && Math.abs(b - lastBrightness) < 0.012f) return;
        lastBrightness = b;
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = Math.max(0.02f, Math.min(1f, b));
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }
}
