package com.maxwell.cardash;

/** 全局常量：车况服务协议与行为开关（协议见 headunit-data-interface.md） */
public final class Config {
    private Config() {}

    // ---- 车况总线 Binder（接口 A） ----
    public static final String CAR_PKG = "com.tw.carinfoservice";
    public static final String CAR_ACTION = "com.tw.carinfoservice.CarService.Bind";
    public static final String CAR_TOKEN = "com.tw.carinfoservice.CarServiceAidl";
    public static final String CAR_CB_TOKEN = "com.tw.carinfoservice.CarServiceCallBack";

    // ---- 自动启动行为 ----
    /** 停留在主界面多久后自动拉起仪表盘（需求：10 分钟） */
    public static final long HOME_IDLE_TRIGGER_MS = 10L * 60L * 1000L;
    /** 开机后是否直接拉起仪表盘 */
    public static final boolean AUTO_SHOW_ON_BOOT = true;
    /** 开机后延迟多久拉起（等服务/系统稳定） */
    public static final long BOOT_SHOW_DELAY_MS = 8000L;
    /** 拉起失败后的重试冷却 */
    public static final long LAUNCH_RETRY_COOLDOWN_MS = 30000L;

    // ---- 车速显示 / 行程统计 ----
    /** 车速新鲜期：3 秒内高亮 */
    public static final long SPEED_FRESH_MS = 3000L;
    /** 车速保留期：30 秒内仍按旧值显示（变暗） */
    public static final long SPEED_KEEP_MS = 30000L;
    /** 车辆总线车速丢失时，是否用 GPS 速度兜底显示（界面会标注「GPS 推算」） */
    public static final boolean GPS_SPEED_FALLBACK = true;
    /** 算作「行驶中」的最低车速 km/h（用于行驶时间累计） */
    public static final float MOVING_KMH = 2.0f;
    /** 距离累计的最低车速 km/h */
    public static final float DIST_MIN_KMH = 0.5f;

    // ---- 航向 ----
    /** 电子罗盘方位角额外偏移（设备坐标特殊时再调，默认 0） */
    public static final float HEADING_OFFSET_DEG = 0f;
    /** 磁偏角修正（度）：电子罗盘是磁北，换算真北用；深圳约 -3°，华北约 -6°，按所在城市调整 */
    public static final float MAG_DECLINATION_DEG = -3.0f;
    /** 电子罗盘死区：变化小于该角度不更新显示，抑制静止抖动 */
    public static final float HEADING_DEADBAND_DEG = 1.5f;
    /** GPS 速度高于此值（m/s）且有 bearing 时才用 GPS 航向覆盖电子罗盘 */
    public static final float GPS_HEADING_MIN_MS = 2.5f;

    // ---- 日/夜模式 ----
    /** 切换滞回：跨过日出/日落边界后再等 2 分钟才切换，避免边界抖动 */
    public static final long DAY_NIGHT_HYSTERESIS_MS = 2L * 60L * 1000L;
    /** 窗口亮度（0..1）：日间 / 夜间 / 久停屏保 */
    public static final float BRIGHTNESS_DAY = 0.75f;
    public static final float BRIGHTNESS_NIGHT = 0.35f;
    public static final float BRIGHTNESS_SAVER = 0.06f;

    // ---- 今日实况天气（Open-Meteo，免 key，HTTPS）----
    /** 定时刷新间隔 */
    public static final long WEATHER_REFRESH_MS = 10L * 60L * 1000L;
    /** 失败重试间隔 */
    public static final long WEATHER_RETRY_MS = 60L * 1000L;
    /** 位置移动超过该公里数时提前刷新（最短间隔 30 秒） */
    public static final float WEATHER_MOVE_KM = 20f;

    // ---- 连续驾驶提醒 ----
    /** 连续驾驶每满该时长弹窗 + 语音提醒（需求：每 2 小时） */
    public static final long CONTINUOUS_DRIVE_REMIND_MS = 2L * 60L * 60L * 1000L;
    /** 停车连续满该时长视为休息，连续驾驶计时清零（短暂等红灯不清零） */
    public static final long REST_RESET_MS = 15L * 60L * 1000L;

    // ---- 屏保 / 隐藏退出手势 ----
    /** 无车速且无触摸超过该时长 → 纯时钟屏保，点屏唤醒 */
    public static final long SCREENSAVER_IDLE_MS = 30L * 60L * 1000L;
    /** 左下角连点次数与窗口：达到即退回桌面 */
    public static final int EXIT_TAP_COUNT = 5;
    public static final long EXIT_TAP_WINDOW_MS = 2500L;

    // ---- 日志 ----
    public static final String LOG_TAG = "CarDash";
}
