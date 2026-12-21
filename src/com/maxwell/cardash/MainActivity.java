package com.maxwell.cardash;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;

/** 全屏仪表盘 */
public class MainActivity extends Activity implements DashView.Listener {

    private static final int REQ_LOC = 1001;
    private static final int REQ_AUDIO = 1002;
    private DashView view;
    private boolean hintShown = false;
    private float lastBrightness = Float.NaN;
    // 语音控制测试：点右上角车型图触发；用系统 SpeechRecognizer（联网时用在线识别，离线视 ROM 引擎而定）
    private SpeechRecognizer recognizer;
    private boolean voiceListening = false;
    private boolean voiceHintShown = false;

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
        if (!voiceHintShown) {
            voiceHintShown = true;
            view.postDelayed(() -> {
                if (!isFinishing()) Toast.makeText(this, "点右上角车型图可开始语音控制测试", Toast.LENGTH_LONG).show();
            }, 1500L);
        }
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
        } else if (req == REQ_AUDIO) {
            boolean ok = results != null && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            Logger.log("voice", "mic permission granted=" + ok);
            if (ok) startVoiceListening();
            else {
                Toast.makeText(this, "未授予麦克风权限，无法使用语音控制", Toast.LENGTH_LONG).show();
                view.showVoiceBanner("需要麦克风权限", 2500);
            }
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

    @Override protected void onPause() {
        super.onPause();
        if (voiceListening && recognizer != null) {
            try { recognizer.cancel(); } catch (Throwable ignored) {}
            voiceListening = false;
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (Throwable ignored) {}
            recognizer = null;
        }
    }

    // ======================= 语音控制（测试版：点右上角车型图触发） =======================

    private boolean hasMic() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestMic() {
        try {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
        } catch (Throwable ignored) {}
    }

    /** 点右上角车型图：开始/取消一次语音识别 */
    @Override public void onVoiceTap() {
        if (voiceListening && recognizer != null) {
            try { recognizer.cancel(); } catch (Throwable ignored) {}
            voiceListening = false;
            view.showVoiceBanner("已取消语音", 1500);
            return;
        }
        if (!hasMic()) {
            requestMic();
            return;
        }
        startVoiceListening();
    }

    private void startVoiceListening() {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                Logger.log("voice", "no recognition service available");
                view.showVoiceBanner("本机没有可用的语音识别服务", 3500);
                Toast.makeText(this, "本机没有可用的语音识别服务", Toast.LENGTH_LONG).show();
                return;
            }
            if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(recListener);
            Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN");
            it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            voiceListening = true;
            view.showVoiceBanner("正在听… 说：日间模式 / 夜间模式 / 清零行程 / 回桌面", 8000);
            recognizer.startListening(it);
            Logger.log("voice", "startListening");
        } catch (Throwable t) {
            voiceListening = false;
            Logger.log("voice", "start fail " + t);
            view.showVoiceBanner("语音启动失败：" + t.getClass().getSimpleName(), 3000);
        }
    }

    private final RecognitionListener recListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) {
            if (view != null) view.showVoiceBanner("请说指令…", 6000);
        }
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float rmsdB) {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {
            if (view != null) view.showVoiceBanner("识别中…", 2500);
        }
        @Override public void onError(int error) {
            voiceListening = false;
            String msg;
            switch (error) {
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    msg = "没听清，请再说一次"; break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                    msg = "网络异常，语音识别不可用"; break;
                case SpeechRecognizer.ERROR_AUDIO:
                    msg = "麦克风录音失败"; break;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    msg = "识别服务忙，请稍后再试"; break;
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    msg = "缺少麦克风权限"; break;
                case SpeechRecognizer.ERROR_CLIENT:
                    msg = "已取消"; break;
                default:
                    msg = "语音识别出错(" + error + ")"; break;
            }
            Logger.log("voice", "onError " + error + " -> " + msg);
            if (view != null) view.showVoiceBanner(msg, 2500);
            if (error != SpeechRecognizer.ERROR_CLIENT && error != SpeechRecognizer.ERROR_NO_MATCH
                    && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        }
        @Override public void onResults(Bundle results) {
            voiceListening = false;
            ArrayList<String> list = results == null ? null
                    : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            String text = (list != null && !list.isEmpty()) ? list.get(0) : "";
            Logger.log("voice", "result: " + text);
            handleVoiceResult(text);
        }
        @Override public void onPartialResults(Bundle partial) {
            ArrayList<String> list = partial == null ? null
                    : partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (list != null && !list.isEmpty() && !list.get(0).isEmpty() && view != null) {
                view.showVoiceBanner("听到：" + list.get(0), 3500);
            }
        }
        @Override public void onEvent(int eventType, Bundle params) {}
    };

    private void handleVoiceResult(String text) {
        int act = VoiceRouter.route(text);
        Logger.log("voice", "route [" + text + "] -> " + act);
        DashState st = DashState.get();
        switch (act) {
            case VoiceRouter.ACT_MODE_DAY:
                applyVoiceMode(1);
                speakAndShow("已切换到日间模式", "已切换到日间模式");
                break;
            case VoiceRouter.ACT_MODE_NIGHT:
                applyVoiceMode(2);
                speakAndShow("已切换到夜间模式", "已切换到夜间模式");
                break;
            case VoiceRouter.ACT_MODE_AUTO:
                applyVoiceMode(0);
                speakAndShow("已恢复自动日夜模式", "已恢复自动日/夜模式");
                break;
            case VoiceRouter.ACT_RESET_TRIP:
                onResetLongPress();
                speakAndShow("行程已清零", "行程已清零");
                break;
            case VoiceRouter.ACT_EXIT:
                speakAndShow("已返回桌面", "回桌面");
                onExitTap();
                break;
            case VoiceRouter.ACT_ASK_TIME: {
                Calendar cal = Calendar.getInstance();
                int hh = cal.get(Calendar.HOUR_OF_DAY), mm = cal.get(Calendar.MINUTE);
                String banner = String.format(Locale.US, "当前时间 %02d:%02d", hh, mm);
                speakAndShow("现在是" + hh + "点" + mm + "分", banner);
                break;
            }
            case VoiceRouter.ACT_ASK_WEATHER: {
                boolean ok = st.weatherOk && st.weatherTs > 0 && !Float.isNaN(st.weatherTemp);
                if (!ok) {
                    speakAndShow("暂无天气数据", "暂无天气数据");
                } else {
                    String cond = WeatherTracker.codeName(st.weatherCode);
                    StringBuilder sb = new StringBuilder("当前");
                    sb.append(Math.round(st.weatherTemp)).append("度");
                    if (cond != null && !cond.isEmpty()) sb.append("，").append(cond);
                    if (!Float.isNaN(st.weatherMax) && !Float.isNaN(st.weatherMin)) {
                        sb.append("，最高").append(Math.round(st.weatherMax)).append("度，最低")
                                .append(Math.round(st.weatherMin)).append("度");
                    }
                    if (st.weatherHum >= 0) sb.append("，湿度百分之").append(st.weatherHum);
                    if (!Float.isNaN(st.weatherWindDeg) && !Float.isNaN(st.weatherWindKmh)) {
                        sb.append("，").append(WeatherTracker.windName(st.weatherWindDeg))
                                .append(WeatherTracker.windLevel(st.weatherWindKmh)).append("级");
                    }
                    String t = sb.toString();
                    speakAndShow(t, "天气：" + t);
                }
                break;
            }
            case VoiceRouter.ACT_ASK_ALT: {
                double alt = st.gpsHasFix ? st.alt : st.lastAlt;
                if (Double.isNaN(alt)) {
                    speakAndShow("暂无海拔数据", "暂无海拔数据");
                } else {
                    String m = String.format(Locale.US, "%.0f", alt);
                    speakAndShow("当前海拔" + m + "米", "海拔 " + m + " m");
                }
                break;
            }
            default: {
                String tip = (text == null || text.isEmpty()) ? "没听清，请再说一次"
                        : "没听懂：「" + text + "」";
                if (view != null) {
                    view.showVoiceBanner(tip + "  可说：日间/夜间/自动模式、清零行程、回桌面、几点、天气", 4000);
                }
                speakAndShow("没听懂，请再说一次", tip);
                break;
            }
        }
    }

    private void applyVoiceMode(int v) {
        DashService s = DashService.INSTANCE;
        if (s != null) {
            s.setModeOverride(v);
        } else {
            DashState st = DashState.get();
            st.modeOverride = v;
            st.dayMode = v == 1 || (v == 0 && st.autoDay);
            if (v == 2) st.dayMode = false;
            DashState.notifyChanged();
        }
    }

    private void speakAndShow(String speakMsg, String bannerMsg) {
        if (view != null) view.showVoiceBanner(bannerMsg, 3200);
        DashService s = DashService.INSTANCE;
        if (s != null) {
            s.speakVoice(speakMsg);
        } else if (bannerMsg != null) {
            Toast.makeText(this, bannerMsg, Toast.LENGTH_SHORT).show();
        }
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
