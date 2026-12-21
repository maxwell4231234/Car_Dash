package com.maxwell.cardash;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 常驻前台服务：
 *  1) 绑定车况总线（CarBus）+ GPS（LocationTracker）+ 电子罗盘（HeadingTracker）
 *  2) 行程累计（行驶时间 / 里程，按本次开机周期持久化）
 *  3) 日出日落自动日/夜模式
 *  4) 自动启动：开机拉起仪表盘；停留在主界面满 10 分钟拉起全屏仪表盘
 */
public class DashService extends Service {
    public static volatile DashService INSTANCE;

    private static final String CH_ID = "dash";
    private final Handler h = new Handler(Looper.getMainLooper());
    private final DashState st = DashState.get();

    private CarBus bus;
    private LocationTracker loc;
    private HeadingTracker heading;
    private SharedPreferences prefs;
    private PowerManager pm;
    private UsageStatsManager usm;
    private boolean usageOk = false;
    private String usageFg = null;
    private long lastUsageQuery = 0;

    private long lastTickElapsed = 0;
    private long lastDayCalcWall = 0;
    private long lastLogWall = 0;
    private long lastTripSaveWall = 0;
    private long lastPosSaveWall = 0;
    private long lastUiSig = Long.MIN_VALUE;
    private long lastFlagsCheckWall = 0;
    private long homeIdleSince = 0;

    // 连续驾驶提醒：连续行驶满 2 小时（每 2 小时一次）弹窗 + 语音；停车满 15 分钟视为休息清零
    private long nextBreakMs = Config.CONTINUOUS_DRIVE_REMIND_MS;
    private long restStartElapsed = 0;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private volatile boolean ttsZhOk = false;
    private volatile String pendingSpeak = null;

    private long lastLaunchTryElapsed = -1000000L;
    private long bootAtElapsed = 0;
    private boolean bootLaunchDone = false;
    private String homePkg = null;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                doTick();
            } catch (Throwable t) {
                Logger.log("tick", "error " + t);
            }
            h.postDelayed(this, 500);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        Logger.init(this);
        ensureChannel();
        goForeground();

        prefs = getSharedPreferences("dash", MODE_PRIVATE);
        pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);

        // 上次已知位置：冷启动无定位时显示「上次位置」，并作日出日落兜底
        double savedLat = Double.longBitsToDouble(prefs.getLong("last_lat_bits", Double.doubleToRawLongBits(Double.NaN)));
        double savedLon = Double.longBitsToDouble(prefs.getLong("last_lon_bits", Double.doubleToRawLongBits(Double.NaN)));
        double savedAlt = Double.longBitsToDouble(prefs.getLong("last_alt_bits", Double.doubleToRawLongBits(Double.NaN)));
        if (!Double.isNaN(savedLat) && !Double.isNaN(savedLon)
                && Math.abs(savedLat) <= 90.0 && Math.abs(savedLon) <= 180.0) {
            st.lastLat = savedLat;
            st.lastLon = savedLon;
            st.lastAlt = savedAlt;
            st.lastFixTs = prefs.getLong("last_fix_ts", 0L);
        }

        // 行程恢复：本次行程只在同一次开机内恢复，重开车机清零；今日行程按日期跨重启保留
        long nowEl = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        long curBootWall = nowWall - nowEl;
        long savedBootWall = prefs.getLong("trip_boot_wall", -1L);
        if (savedBootWall > 0 && Math.abs(savedBootWall - curBootWall) < 10000L) {
            st.driveMs = prefs.getLong("trip_drive_ms", 0L);
            st.distanceKm = Double.longBitsToDouble(prefs.getLong("trip_dist_bits", Double.doubleToRawLongBits(0.0)));
            st.tripMaxKmh = prefs.getFloat("trip_max", 0f);
            st.continuousDriveMs = prefs.getLong("cont_drive_ms", 0L);
            nextBreakMs = prefs.getLong("break_next_ms", Config.CONTINUOUS_DRIVE_REMIND_MS);
            if (nextBreakMs < Config.CONTINUOUS_DRIVE_REMIND_MS) nextBreakMs = Config.CONTINUOUS_DRIVE_REMIND_MS;
        } else {
            st.driveMs = 0;
            st.distanceKm = 0;
            st.tripMaxKmh = 0f;
            st.continuousDriveMs = 0;
            nextBreakMs = Config.CONTINUOUS_DRIVE_REMIND_MS;
        }
        String tk = todayKey(nowWall);
        st.todayKey = tk;
        if (tk.equals(prefs.getString("today_key", ""))) {
            st.todayDriveMs = prefs.getLong("today_drive_ms", 0L);
            st.todayDistanceKm = Double.longBitsToDouble(prefs.getLong("today_dist_bits", Double.doubleToRawLongBits(0.0)));
            st.todayMaxKmh = prefs.getFloat("today_max", 0f);
        } else {
            st.todayDriveMs = 0;
            st.todayDistanceKm = 0;
            st.todayMaxKmh = 0f;
        }

        // 今日实况天气：先显示缓存，后台按定位/定时刷新（无网络不影响其他功能）
        WeatherTracker.restore(prefs, st);

        // 日/夜：手动覆盖持久化；无当前定位时用上次位置算日出日落
        st.modeOverride = prefs.getInt("mode_override", 0);
        if (st.modeOverride < 0 || st.modeOverride > 2) st.modeOverride = 0;
        double baseLat = !Double.isNaN(st.lastLat) ? st.lastLat : st.lat;
        double baseLon = !Double.isNaN(st.lastLon) ? st.lastLon : st.lon;
        st.autoDay = SunCalc.isDay(baseLat, baseLon, nowWall);
        applyMode();

        bus = new CarBus(this, st);
        bus.start();
        loc = new LocationTracker(this, st);
        loc.refresh();
        heading = new HeadingTracker(this, st);
        homePkg = resolveHomePackage();
        st.homePkg = homePkg == null ? "" : homePkg;
        lastUsageQuery = nowWall - 6L * 3600L * 1000L;
        bootAtElapsed = nowEl + Config.BOOT_SHOW_DELAY_MS;
        initTts();
        Logger.log("svc", "onCreate homePkg=" + homePkg + " restoredDriveMs=" + st.driveMs
                + " contDriveMs=" + st.continuousDriveMs);
        h.postDelayed(tick, 100);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        return START_STICKY;
    }

    private void goForeground() {
        try {
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CH_ID);
            else b = new Notification.Builder(this);
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(this, 0, i, piFlags);
            b.setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("雪佛兰仪表运行中")
                    .setContentText("主界面停留 10 分钟自动全屏显示")
                    .setOngoing(true)
                    .setContentIntent(pi);
            startForeground(1, b.build());
        } catch (Throwable t) {
            Logger.log("svc", "startForeground fail " + t);
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || nm.getNotificationChannel(CH_ID) != null) return;
            NotificationChannel ch = new NotificationChannel(CH_ID, "雪佛兰仪表后台服务", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }

    private void doTick() {
        long nowWall = System.currentTimeMillis();
        long nowEl = SystemClock.elapsedRealtime();
        long dtMs = lastTickElapsed == 0 ? 0 : Math.min(2000L, nowEl - lastTickElapsed);
        lastTickElapsed = nowEl;

        loc.refresh();

        // ---- 航向融合：行驶中优先 GPS 真北航向，静止用电子罗盘（磁北 + 磁偏角修正） ----
        boolean gpsHeading = st.gpsHasFix && st.gpsHasBearing && st.gpsTs > 0
                && nowWall - st.gpsTs < 6000L && st.gpsSpeed > Config.GPS_HEADING_MIN_MS;
        boolean sensorFresh = st.sensorAzTs > 0 && nowWall - st.sensorAzTs < 3000L;
        if (gpsHeading) {
            st.heading = norm(st.gpsBearing);
            st.headingSrc = 2;
        } else if (sensorFresh && !Float.isNaN(st.sensorAz)) {
            st.heading = norm(st.sensorAz + Config.MAG_DECLINATION_DEG);
            st.headingSrc = 1;
        } else if (st.gpsHasFix && st.gpsHasBearing && st.gpsTs > 0 && nowWall - st.gpsTs < 30000L) {
            st.heading = norm(st.gpsBearing);
            st.headingSrc = 2;
        } else {
            st.heading = Float.NaN;
            st.headingSrc = 0;
        }

        // ---- 总线在线判定（心跳 1Hz，5 秒没包算掉线） ----
        st.busBound = bus != null && bus.isBound();
        st.busOnline = st.busBound && st.lastPacketTs > 0 && nowWall - st.lastPacketTs < 5000L;

        // ---- 日期滚动：今日行程跨天清零 ----
        String tk = todayKey(nowWall);
        if (!tk.equals(st.todayKey)) {
            st.todayKey = tk;
            st.todayDriveMs = 0;
            st.todayDistanceKm = 0;
            st.todayMaxKmh = 0f;
        }

        // ---- 行程累计：本次 + 今日，含均速 / 最高车速 ----
        float vKmh = currentSpeedKmh(nowWall);
        if (dtMs > 0 && vKmh > Config.DIST_MIN_KMH) {
            double dd = vKmh * dtMs / 3600000.0;
            st.distanceKm += dd;
            st.todayDistanceKm += dd;
            if (vKmh > Config.MOVING_KMH) {
                st.driveMs += dtMs;
                st.todayDriveMs += dtMs;
            }
        }
        if (vKmh >= 0f && vKmh < 300f) {
            if (vKmh > st.tripMaxKmh) st.tripMaxKmh = vKmh;
            if (vKmh > st.todayMaxKmh) st.todayMaxKmh = vKmh;
        }
        // ---- 连续驾驶计时：行驶累计，停车休息满 15 分钟清零；每满 2 小时弹窗 + 语音提醒 ----
        if (dtMs > 0) {
            if (vKmh > Config.MOVING_KMH) {
                restStartElapsed = 0;
                st.continuousDriveMs += dtMs;
            } else if (vKmh >= 0f) {
                // 无车速数据（-1）不计休息，避免总线掉线把连续驾驶误清零
                if (restStartElapsed == 0) restStartElapsed = nowEl;
                if (nowEl - restStartElapsed >= Config.REST_RESET_MS
                        && (st.continuousDriveMs > 0 || nextBreakMs != Config.CONTINUOUS_DRIVE_REMIND_MS)) {
                    Logger.log("break", "rest reset continuous=" + st.continuousDriveMs / 1000 + "s");
                    st.continuousDriveMs = 0;
                    nextBreakMs = Config.CONTINUOUS_DRIVE_REMIND_MS;
                    saveTrip();
                }
            }
        }
        if (!st.breakReminder && st.continuousDriveMs >= nextBreakMs) {
            int hours = (int) Math.max(1L, nextBreakMs / 3600000L);
            nextBreakMs += Config.CONTINUOUS_DRIVE_REMIND_MS;
            st.breakReminderHours = hours;
            st.breakReminder = true;
            speakBreakReminder(hours);
            saveTrip();
            DashState.notifyChanged();
            Logger.log("break", "remind " + hours + "h continuous=" + st.continuousDriveMs / 60000 + "min");
            // 仪表盘不在前台时拉起，确保提示框可见（已在仪表盘则不打断）
            if (!getPackageName().equals(st.fgPkg)) {
                launchDashboard("break_reminder");
            }
        }
        if (nowWall - lastTripSaveWall > 5000L) {
            lastTripSaveWall = nowWall;
            saveTrip();
        }

        // ---- 记住最近有效定位（15 秒落盘一次） ----
        if (st.gpsHasFix && st.gpsTs > 0 && nowWall - st.gpsTs < 5000L
                && nowWall - lastPosSaveWall > 15000L) {
            lastPosSaveWall = nowWall;
            st.lastLat = st.lat;
            st.lastLon = st.lon;
            st.lastAlt = st.alt;
            st.lastFixTs = st.gpsTs;
            saveLastPos();
        }

        // ---- 今日实况天气（Open-Meteo，10 分钟或移动 >20km 刷新） ----
        WeatherTracker.maybeRefresh(this, prefs, st, nowWall);

        // ---- 日/夜模式：滞回 2 分钟防边界抖动；手动覆盖优先；无当前定位用上次位置 ----
        if (nowWall - lastDayCalcWall > 20000L) {
            lastDayCalcWall = nowWall;
            double dLat = st.gpsHasFix ? st.lat : st.lastLat;
            double dLon = st.gpsHasFix ? st.lon : st.lastLon;
            long[] t = SunCalc.sunTimes(dLat, dLon, nowWall);
            st.sunriseMs = t[0];
            st.sunsetMs = t[1];
            long hyst = Config.DAY_NIGHT_HYSTERESIS_MS;
            boolean auto;
            if (st.autoDay) {
                auto = nowWall < t[1] + hyst;                        // 已日间：过日落 +2 分钟才转夜
            } else {
                auto = nowWall >= t[0] + hyst && nowWall < t[1];     // 已夜间：过日出 +2 分钟才转日
            }
            st.autoDay = auto;
            applyMode();
        }

        // ---- 授权状态 ----
        if (nowWall - lastFlagsCheckWall > 3000L) {
            lastFlagsCheckWall = nowWall;
            st.overlayOk = canOverlay();
            st.a11yOk = HomeWatchService.connected;
            boolean was = usageOk;
            usageOk = checkUsageOps();
            st.usageOk = usageOk;
            if (usageOk && !was) lastUsageQuery = nowWall - 60000L;
            if (usageOk) pollUsage(nowWall);
        }

        // ---- 前台应用 & 主界面停留计时 ----
        boolean screenOn = pm == null || pm.isInteractive();
        st.screenOn = screenOn;
        String fg = null;
        String src = "none";
        if (HomeWatchService.connected) {
            src = "a11y";
            if (HomeWatchService.fgPkg.length() > 0) fg = HomeWatchService.fgPkg;
        } else if (usageOk) {
            src = "usage";
            fg = usageFg;
        }
        st.fgSource = src;
        st.fgPkg = fg == null ? "" : fg;
        if (!screenOn) {
            homeIdleSince = 0;
            st.homeIdleMs = 0;
        } else {
            boolean onHome = homePkg != null && homePkg.equals(fg);
            if (onHome) {
                if (homeIdleSince == 0) homeIdleSince = nowEl;
                st.homeIdleMs = nowEl - homeIdleSince;
            } else {
                homeIdleSince = 0;
                st.homeIdleMs = 0;
            }
        }

        // ---- 自动拉起 ----
        if (Config.AUTO_SHOW_ON_BOOT && !bootLaunchDone && nowEl >= bootAtElapsed) {
            bootLaunchDone = true;
            launchDashboard("boot");
        }
        if (st.homeIdleMs >= Config.HOME_IDLE_TRIGGER_MS
                && nowEl - lastLaunchTryElapsed > Config.LAUNCH_RETRY_COOLDOWN_MS) {
            launchDashboard("home_idle_" + (st.homeIdleMs / 1000L) + "s");
        }

        // ---- 周期日志（取车后可用 adb pull 核对） ----
        if (nowWall - lastLogWall >= 5000L) {
            lastLogWall = nowWall;
            Logger.log("tick", String.format(Locale.US,
                    "carSpd=%.0f carAge=%ds gpsSpd=%.1f lat=%s lon=%s alt=%s brg=%s src=%d day=%s ovr=%d fg=%s(%s) idle=%ds a11y=%s usage=%s ovl=%s tripKm=%.3f driveS=%d max=%.0f todayKm=%.3f todayS=%d contS=%d brk=%d/%d bus=%s pkt=%d wx=%s/%d sat=%d/%d cn0=%s",
                    st.carSpeed, st.carSpeedTs > 0 ? (nowWall - st.carSpeedTs) / 1000 : -1,
                    st.gpsSpeed * 3.6f, num(st.lat, 6), num(st.lon, 6), num(st.alt, 1), num(st.heading, 1),
                    st.headingSrc, st.dayMode ? "day" : "night", st.modeOverride,
                    st.fgPkg, st.fgSource, st.homeIdleMs / 1000,
                    st.a11yOk, st.usageOk, st.overlayOk, st.distanceKm, st.driveMs / 1000,
                    st.tripMaxKmh, st.todayDistanceKm, st.todayDriveMs / 1000,
                    st.continuousDriveMs / 1000, st.breakReminderHours, nextBreakMs / 3600000L,
                    st.busOnline, st.packets, num(st.weatherTemp, 1), st.weatherCode,
                    st.gnssUsed, st.gnssTotal, num(st.gnssCn0, 1)));
        }
        // 只有界面关心的派生量真的变了才通知重绘（数据本身变化已由 DashState setter / Tracker 即时通知）
        long sig = 17;
        sig = sig * 31 + Float.floatToIntBits(st.carSpeed);
        sig = sig * 31 + st.carSpeedTs;
        sig = sig * 31 + Float.floatToIntBits(st.heading);
        sig = sig * 31 + st.headingSrc;
        sig = sig * 31 + (st.busBound ? 1 : 0) + (st.busOnline ? 2 : 0);
        sig = sig * 31 + (st.dayMode ? 1 : 0) + st.modeOverride * 2L;
        sig = sig * 31 + (st.a11yOk ? 1 : 0) + (st.usageOk ? 2 : 0) + (st.overlayOk ? 4 : 0);
        sig = sig * 31 + Double.doubleToLongBits(st.distanceKm);
        sig = sig * 31 + st.driveMs;
        sig = sig * 31 + st.todayDriveMs;
        sig = sig * 31 + Double.doubleToLongBits(st.todayDistanceKm);
        sig = sig * 31 + Float.floatToIntBits(st.tripMaxKmh) + Float.floatToIntBits(st.todayMaxKmh);
        sig = sig * 31 + (st.gpsHasFix ? 3 : 0) + (st.gpsEnabled ? 1 : 0);
        sig = sig * 31 + (st.screenOn ? 1 : 0);
        sig = sig * 31 + st.homeIdleMs / 1000L;
        if (sig != lastUiSig) {
            lastUiSig = sig;
            DashState.notifyChanged();
        }
    }

    private static String todayKey(long wall) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(wall);
        return String.format(Locale.US, "%04d%02d%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** 按手动覆盖 / 自动结果刷新生效的日/夜状态 */
    private void applyMode() {
        boolean day = st.modeOverride == 1 || (st.modeOverride == 0 && st.autoDay);
        if (st.modeOverride == 2) day = false;
        if (st.dayMode != day) {
            st.dayMode = day;
            DashState.notifyChanged();
        }
    }

    /** 顶部模式胶囊：自动 → 手动日间 → 手动夜间 → 自动，持久化 */
    public void cycleModeOverride() {
        setModeOverride((st.modeOverride + 1) % 3);
    }

    /** 直接设置日/夜模式：0=自动 1=手动日间 2=手动夜间（语音控制使用），持久化 */
    public void setModeOverride(int v) {
        if (v < 0 || v > 2) v = 0;
        st.modeOverride = v;
        if (prefs != null) prefs.edit().putInt("mode_override", v).apply();
        applyMode();
        Logger.log("mode", "set override=" + st.modeOverride + " day=" + st.dayMode);
    }

    private static String num(double v, int dec) {
        if (Double.isNaN(v)) return "--";
        return String.format(Locale.US, "%." + dec + "f", v);
    }

    private static float norm(float d) {
        d = d % 360f;
        if (d < 0) d += 360f;
        return d;
    }

    /** 当前车速（km/h）：优先车辆总线 code 15，丢失时可回退 GPS 速度，源由界面另行标注 */
    private float currentSpeedKmh(long nowWall) {
        if (st.carSpeedTs > 0 && st.carSpeed >= 0 && nowWall - st.carSpeedTs <= Config.SPEED_KEEP_MS) return st.carSpeed;
        if (Config.GPS_SPEED_FALLBACK && st.gpsTs > 0 && nowWall - st.gpsTs < 6000L) return st.gpsSpeed * 3.6f;
        return -1f;
    }

    private boolean canOverlay() {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return Settings.canDrawOverlays(this);
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean checkUsageOps() {
        try {
            AppOpsManager aom = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return false;
            int mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 无障碍不可用时的降级方案：用 UsageEvents 轮询最近的前台包名 */
    private void pollUsage(long nowWall) {
        if (usm == null) return;
        if (nowWall - lastUsageQuery < 2000L) return;
        long from = lastUsageQuery;
        lastUsageQuery = nowWall;
        try {
            UsageEvents ev = usm.queryEvents(from, nowWall);
            if (ev == null) return;
            UsageEvents.Event e = new UsageEvents.Event();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) usageFg = e.getPackageName();
            }
        } catch (Throwable ignored) {}
    }

    private String resolveHomePackage() {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            PackageManager pmx = getPackageManager();
            ResolveInfo ri = pmx.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) {
                String p = ri.activityInfo.packageName;
                if (p != null && !"android".equals(p) && !getPackageName().equals(p)) return p;
            }
            List<ResolveInfo> list = pmx.queryIntentActivities(home, 0);
            if (list != null) {
                for (ResolveInfo r : list) {
                    if (r.activityInfo == null) continue;
                    String p = r.activityInfo.packageName;
                    if (!"android".equals(p) && !getPackageName().equals(p)) return p;
                }
            }
        } catch (Throwable t) {
            Logger.log("svc", "resolveHome fail " + t);
        }
        return null;
    }

    private void launchDashboard(String why) {
        lastLaunchTryElapsed = SystemClock.elapsedRealtime();
        Logger.log("launch", why + " overlay=" + canOverlay() + " homePkg=" + homePkg);
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        } catch (Throwable t) {
            Logger.log("launch", "fail " + t);
        }
    }

    private void saveTrip() {
        if (prefs == null) return;
        try {
            prefs.edit()
                    .putLong("trip_drive_ms", st.driveMs)
                    .putLong("trip_dist_bits", Double.doubleToRawLongBits(st.distanceKm))
                    .putFloat("trip_max", st.tripMaxKmh)
                    .putLong("trip_boot_wall", System.currentTimeMillis() - SystemClock.elapsedRealtime())
                    .putString("today_key", st.todayKey)
                    .putLong("today_drive_ms", st.todayDriveMs)
                    .putLong("today_dist_bits", Double.doubleToRawLongBits(st.todayDistanceKm))
                    .putFloat("today_max", st.todayMaxKmh)
                    .putLong("cont_drive_ms", st.continuousDriveMs)
                    .putLong("break_next_ms", nextBreakMs)
                    .apply();
        } catch (Throwable ignored) {}
    }

    private void saveLastPos() {
        if (prefs == null) return;
        try {
            prefs.edit()
                    .putLong("last_lat_bits", Double.doubleToRawLongBits(st.lastLat))
                    .putLong("last_lon_bits", Double.doubleToRawLongBits(st.lastLon))
                    .putLong("last_alt_bits", Double.doubleToRawLongBits(st.lastAlt))
                    .putLong("last_fix_ts", st.lastFixTs)
                    .apply();
        } catch (Throwable ignored) {}
    }

    /** 清零本次 + 今日行程（顶部长按触发，界面另有进度环与提示） */
    public void resetTrip() {
        st.driveMs = 0;
        st.distanceKm = 0;
        st.tripMaxKmh = 0f;
        st.todayDriveMs = 0;
        st.todayDistanceKm = 0;
        st.todayMaxKmh = 0f;
        saveTrip();
        DashState.notifyChanged();
        Logger.log("trip", "reset by user (trip + today)");
    }

    // ======================= 语音提醒（TTS） =======================

    private void initTts() {
        try {
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    try {
                        int lr = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                        ttsZhOk = lr != TextToSpeech.LANG_MISSING_DATA && lr != TextToSpeech.LANG_NOT_SUPPORTED;
                        tts.setSpeechRate(0.95f);
                        tts.setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build());
                        ttsReady = true;
                        Logger.log("tts", "ready zhOk=" + ttsZhOk + " lr=" + lr);
                        String msg = pendingSpeak;
                        pendingSpeak = null;
                        if (msg != null) {
                            if (ttsZhOk) speakNow(msg);
                            else fallbackBeep();
                        }
                    } catch (Throwable t) {
                        Logger.log("tts", "setup fail " + t);
                    }
                } else {
                    Logger.log("tts", "init failed status=" + status);
                    if (pendingSpeak != null) {
                        pendingSpeak = null;
                        fallbackBeep();
                    }
                }
            });
        } catch (Throwable t) {
            Logger.log("tts", "init error " + t);
            tts = null;
        }
    }

    private void speakBreakReminder(int hours) {
        String cn;
        switch (hours) {
            case 2: cn = "两"; break;
            case 4: cn = "四"; break;
            case 6: cn = "六"; break;
            case 8: cn = "八"; break;
            default: cn = String.valueOf(hours); break;
        }
        String msg = "您已连续驾驶" + cn + "小时，请注意休息，避免疲劳驾驶。";
        Logger.log("tts", "speak: " + msg);
        if (tts != null && ttsReady && ttsZhOk) speakNow(msg);
        else {
            pendingSpeak = msg;
            // 引擎尚未就绪：先响一声提示音兜底，就绪后再补播；已确认不支持中文则直接响铃
            if (ttsReady || tts == null) fallbackBeep();
        }
    }

    /** 语音控制播报（外部调用）：中文 TTS 未就绪时排队，无引擎时提示音兜底 */
    public void speakVoice(String msg) {
        if (msg == null || msg.isEmpty()) return;
        Logger.log("voice", "speak: " + msg);
        if (tts != null && ttsReady && ttsZhOk) {
            speakNow(msg);
        } else {
            pendingSpeak = msg;
            if (ttsReady || tts == null) fallbackBeep();
        }
    }

    private void speakNow(String msg) {
        try {
            if (tts == null) { fallbackBeep(); return; }
            int r = tts.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "break_reminder");
            if (r != TextToSpeech.SUCCESS) {
                Logger.log("tts", "speak fail r=" + r);
                fallbackBeep();
            }
        } catch (Throwable t) {
            Logger.log("tts", "speak error " + t);
            fallbackBeep();
        }
    }

    /** 无中文 TTS 引擎时用提示音兜底，至少保证有声音提醒 */
    private void fallbackBeep() {
        try {
            final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 700);
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try { tg.release(); } catch (Throwable ignored) {}
            }, 1000L);
            Logger.log("tts", "fallback beep");
        } catch (Throwable ignored) {}
    }

    @Override public void onDestroy() {
        Logger.log("svc", "onDestroy");
        h.removeCallbacks(tick);
        try {
            if (bus != null) bus.stop();
        } catch (Throwable ignored) {}
        try {
            if (loc != null) loc.stop();
        } catch (Throwable ignored) {}
        try {
            if (heading != null) heading.stop();
        } catch (Throwable ignored) {}
        saveTrip();
        saveLastPos();
        try {
            if (tts != null) tts.shutdown();
        } catch (Throwable ignored) {}
        tts = null;
        ttsReady = false;
        pendingSpeak = null;
        INSTANCE = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
