package com.maxwell.cardash;

/** 全应用共享的实时状态（单写多读，全部 volatile） */
public final class DashState {
    private static final DashState INSTANCE = new DashState();

    /** 数据变化回调（DashView 注册，用于按需重绘；任意线程调用 postInvalidate 安全） */
    public static volatile Runnable onChange;

    public static void notifyChanged() {
        Runnable r = onChange;
        if (r != null) {
            try {
                r.run();
            } catch (Throwable ignored) {}
        }
    }

    public static DashState get() {
        return INSTANCE;
    }

    private DashState() {}

    // ---- 车辆总线（接口 A，回调 code 见 CarBus） ----
    public volatile float carSpeed = -1f;   // code 15, km/h（⚠️ 文档标注待实车高速验证）
    public volatile long carSpeedTs = 0;
    public volatile float rpm = -1f;        // code 16
    public volatile long rpmTs = 0;
    public volatile float volt = -1f;       // code 1 float 电压
    public volatile long voltTs = 0;
    public volatile int water = -999;       // code 1 第三个 int：水温 ℃
    public volatile long waterTs = 0;
    public volatile int heartbeat = 0;      // code 3 心跳计数
    public volatile long beatTs = 0;
    public volatile long lastPacketTs = 0;
    public volatile long packets = 0;
    public volatile boolean busBound = false;
    public volatile boolean busOnline = false;
    public volatile String busMsg = "连接中…";

    // ---- GPS ----
    public volatile boolean gpsEnabled = false;
    public volatile boolean gpsHasFix = false;
    public volatile long gpsTs = 0;
    public volatile double lat = Double.NaN;
    public volatile double lon = Double.NaN;
    public volatile double alt = Double.NaN;    // m
    public volatile float gpsSpeed = 0f;        // m/s
    public volatile float gpsBearing = Float.NaN;
    public volatile boolean gpsHasBearing = false;
    public volatile float accuracy = -1f;       // m
    public volatile String gpsMsg = "等待定位…";

    // ---- GNSS 卫星（GnssStatus，API 24+；用于 GPS 卡片卫星数 / 信号格） ----
    public volatile int gnssTotal = 0;          // 可见卫星总数
    public volatile int gnssUsed = 0;           // 参与定位卫星数
    public volatile int gnssBd = 0;             // 参与定位：北斗
    public volatile int gnssGps = 0;            // 参与定位：GPS
    public volatile int gnssGlo = 0;            // 参与定位：GLONASS
    public volatile int gnssGal = 0;            // 参与定位：Galileo
    public volatile float gnssCn0 = Float.NaN;  // 参与定位卫星平均信噪比 dB-Hz
    public volatile long gnssTs = 0;

    // ---- 上次已知位置（冷启动无定位时兜底显示 / 日出日落兜底） ----
    public volatile double lastLat = Double.NaN;
    public volatile double lastLon = Double.NaN;
    public volatile double lastAlt = Double.NaN;
    public volatile long lastFixTs = 0;

    // ---- 航向 ----
    public volatile float sensorAz = Float.NaN; // 电子罗盘方位角（北 0 东 90）
    public volatile long sensorAzTs = 0;
    public volatile float heading = Float.NaN;
    public volatile int headingSrc = 0;         // 0 无 / 1 电子罗盘 / 2 GPS 航向

    // ---- 行程（本次 = 同一次开机周期；今日 = 按本地日期跨重启累计） ----
    public volatile long driveMs = 0;
    public volatile double distanceKm = 0;
    public volatile float tripMaxKmh = 0f;
    public volatile String todayKey = "";       // yyyyMMdd（本地时区）
    public volatile long todayDriveMs = 0;
    public volatile double todayDistanceKm = 0;
    public volatile float todayMaxKmh = 0f;

    // ---- 连续驾驶提醒（每 2 小时弹窗 + 语音；停车休息 15 分钟清零） ----
    public volatile long continuousDriveMs = 0;
    public volatile boolean breakReminder = false;   // 弹窗显示中，任意点击关闭
    public volatile int breakReminderHours = 0;      // 已达连续驾驶小时数（2 / 4 / 6…）

    // ---- 今日实况天气（Open-Meteo；随定位/定时刷新，缓存跨重启） ----
    public volatile boolean weatherOk = false;
    public volatile long weatherTs = 0;
    public volatile float weatherTemp = Float.NaN;   // ℃
    public volatile float weatherFeels = Float.NaN;  // 体感 ℃
    public volatile int weatherHum = -1;             // 相对湿度 %
    public volatile float weatherWindDeg = Float.NaN;
    public volatile float weatherWindKmh = Float.NaN;
    public volatile int weatherCloud = -1;           // 云量 %
    public volatile int weatherPrecip = -1;          // 降水概率 %
    public volatile int weatherCode = -1;            // WMO weather code
    public volatile float weatherMax = Float.NaN;    // 今日最高 ℃
    public volatile float weatherMin = Float.NaN;    // 今日最低 ℃
    public volatile boolean weatherIsDay = true;
    public volatile String weatherPlace = "";         // 当前县/区名（如「福田区」），供卡片标题使用

    // ---- 日/夜与时间 ----
    public volatile boolean dayMode = true;
    public volatile boolean autoDay = true;     // 自动模式下的判定结果（滞回后）
    public volatile int modeOverride = 0;       // 0 自动 / 1 手动日间 / 2 手动夜间
    public volatile long sunriseMs = 0;
    public volatile long sunsetMs = 0;

    // ---- 系统 / 守护 ----
    public volatile boolean overlayOk = false;
    public volatile boolean a11yOk = false;
    public volatile boolean usageOk = false;
    public volatile boolean screenOn = true;
    public volatile String fgPkg = "";
    public volatile String fgSource = "none";
    public volatile long homeIdleMs = 0;
    public volatile String homePkg = "";

    public void setCarSpeed(int v) {
        carSpeed = v;
        long t = System.currentTimeMillis();
        carSpeedTs = t;
        lastPacketTs = t;
        packets++;
        notifyChanged();
    }

    public void setRpm(int v) {
        rpm = v;
        long t = System.currentTimeMillis();
        rpmTs = t;
        lastPacketTs = t;
        packets++;
        notifyChanged();
    }

    /** code 1 载荷：float 电压 + int 状态（正常恒 1）+ int 水温 */
    public void setVolt(float v, int aux, int temp) {
        long t = System.currentTimeMillis();
        volt = v;
        voltTs = t;
        lastPacketTs = t;
        if (aux == 1 && temp > -40 && temp < 150) {
            water = temp;
            waterTs = t;
        }
        packets++;
        notifyChanged();
    }

    public void setBeat(int v) {
        heartbeat = v;
        long t = System.currentTimeMillis();
        beatTs = t;
        lastPacketTs = t;
        packets++;
        notifyChanged();
    }
}
