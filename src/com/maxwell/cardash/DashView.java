package com.maxwell.cardash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Calendar;
import java.util.Locale;

/**
 * 仪表盘绘制：固定 1280×720 设计坐标系，按 Math.min(w/DW, h/DH) 等比缩放。
 * 纯 Canvas，零第三方依赖；事件驱动重绘（数据变化/整秒 + 动画期间 30fps），不再常驻 30fps。
 */
public class DashView extends View {

    public interface Listener {
        void onSetupClick();
        void onResetLongPress();
        void onModeChipClick();
        void onExitTap();
        void onBrightness(float b);
    }

    private static final float DW = 1280f, DH = 720f;
    private static final float CARD_R = 26f;

    // 三列等宽各占 1/3：左=方位角+位置，中=车速，右=时间+今日实况
    private static final RectF R_COMPASS = new RectF(28, 104, 424, 692);
    private static final RectF R_SPEED = new RectF(442, 104, 838, 692);
    private static final RectF R_CLOCK = new RectF(856, 104, 1252, 300);
    private static final RectF R_WEATHER = new RectF(856, 316, 1252, 692);

    /** 清零长按只认「本次行程」里程信息区域（车速卡分隔线以下） */
    private static final float TRIP_L = 442f, TRIP_T = 516f, TRIP_R = 838f, TRIP_B = 692f;

    // ---------- 夜间配色 ----------
    private static final int N_BG = 0xFF0E1217;
    private static final int N_CARD = 0xFF171D25;
    private static final int N_STROKE = 0xFF26313D;
    private static final int N_PANEL = 0xFF11171E;
    private static final int N_TEXT = 0xFFE9EFF6;
    private static final int N_DIM = 0xFF8494A6;
    private static final int N_FAINT = 0xFF4E5D6E;
    private static final int N_ACCENT = 0xFF5FD4F0;
    private static final int N_GREEN = 0xFF5BE49B;
    private static final int N_AMBER = 0xFFFFB454;
    private static final int N_RED = 0xFFFF6B6B;
    private static final int N_SPEED = 0xFFF3F7FB;
    private static final int N_SPEED_BLUE = 0xFF62B6FF;
    // 罗盘高对比主题色：夜间橙，日间深蓝；盘底比卡片更深/更冷以拉开层次
    private static final int N_COMPASS = 0xFFFF9A2E;
    private static final int D_COMPASS = 0xFF0B4E96;
    private static final int N_COMPASS_BG = 0xFF0A0F15;
    private static final int D_COMPASS_BG = 0xFFE9F1FA;
    // 车速卡 3D 车道背景（昼夜两套：夜间暗色路面 + 冷青标线，日间浅灰蓝路面 + 白色标线）
    private static final int N_ROAD_TOP = 0xFF121A23;
    private static final int N_ROAD_BOT = 0xFF0A0F15;
    private static final int N_ROAD_EDGE = 0xFF2B4A5E;
    private static final int N_ROAD_DASH = 0xFF3E6A85;
    private static final int D_ROAD_TOP = 0xFFF2F6FB;
    private static final int D_ROAD_BOT = 0xFFE2ECF6;
    private static final int D_ROAD_EDGE = 0xFFBCD0E5;
    private static final int D_ROAD_DASH = 0xFFFFFFFF;

    // ---------- 日间配色 ----------
    private static final int D_BG = 0xFFE9EEF4;
    private static final int D_CARD = 0xFFFFFFFF;
    private static final int D_STROKE = 0xFFD3DCE7;
    private static final int D_PANEL = 0xFFF1F5F9;
    private static final int D_TEXT = 0xFF0E1B2A;
    private static final int D_DIM = 0xFF56677A;
    private static final int D_FAINT = 0xFF93A2B3;
    private static final int D_ACCENT = 0xFF0885A8;
    private static final int D_GREEN = 0xFF128C5E;
    private static final int D_AMBER = 0xFFB46A00;
    private static final int D_RED = 0xFFD1453B;
    private static final int D_SPEED = 0xFF0E1B2A;
    private static final int D_SPEED_BLUE = 0xFF1D6FD0;

    private static final String[] WEEK = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
    private static final String[] DIRS = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};

    private final DashState st;
    private Listener listener;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    // 顶栏雪佛兰领结标：位图 + 日/夜亮度（ColorMatrix 压暗，随昼夜过渡平滑插值）
    private static final float LOGO_LEFT = 44f, LOGO_CENTER_Y = 56f, LOGO_WIDTH = 140f;
    private static final float LOGO_BRIGHT_DAY = 1.0f, LOGO_BRIGHT_NIGHT = 0.60f;
    private final Paint logoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final ColorMatrix logoMat = new ColorMatrix();
    private Bitmap logoBmp;
    private float logoShown = -1f;
    private final RectF tmp = new RectF();
    private final Calendar cal = Calendar.getInstance();

    private final Typeface tfLight = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface tfMed = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface tfBold = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface tfMono = Typeface.create("monospace", Typeface.BOLD);
    private final Typeface tfMonoR = Typeface.create("monospace", Typeface.NORMAL);

    private long lastFrame = 0;
    private float mode = 1f;          // 1 = 日间，0 = 夜间（平滑过渡）
    private boolean modeInit = false;
    private float animSpeed = 0f;
    private boolean animSpeedInit = false;
    private float animHeading = Float.NaN;
    private boolean frameAnim = false; // 本帧是否处于需要 30fps 的动画中

    private float scale = 1f, tx = 0f, ty = 0f;

    // 触摸：顶部模式胶囊切换日/夜；顶部其他区域 = 授权引导；长按里程信息区域 1.2s = 清零行程（带进度环）；左下角 5 连点 = 隐藏退出
    private boolean pressed = false, tripPress = false, longFired = false;
    private long downTime = 0, downWall = 0;
    private float downX = 0, downY = 0;
    private float modeChipL = 0f, modeChipR = -1f;
    private int cornerTaps = 0;
    private long cornerTapLast = 0;

    // 清零提示条
    private String bannerText = null;
    private long bannerUntil = 0;

    // 久停屏保
    private long lastActivityWall = 0;
    private boolean saverActive = false;
    private float lastBrightnessSent = Float.NaN;

    private final Runnable longPress = new Runnable() {
        @Override public void run() {
            if (pressed && tripPress && !longFired) {
                longFired = true;
                pressed = false;
                tripPress = false;
                showBanner("行程已清零", 2000L);
                if (listener != null) listener.onResetLongPress();
                postInvalidate();
            }
        }
    };

    private final Runnable redraw = new Runnable() {
        @Override public void run() {
            postInvalidate();
        }
    };

    public DashView(Context c, DashState s) {
        super(c);
        st = s;
        try {
            logoBmp = BitmapFactory.decodeResource(getResources(), R.drawable.logo_chevy);
        } catch (Throwable ignored) {
            logoBmp = null;
        }
    }

    public void setListener(Listener l) {
        listener = l;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        DashState.onChange = redraw;
        if (lastActivityWall == 0) lastActivityWall = System.currentTimeMillis();
        postInvalidate();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(longPress);
        if (DashState.onChange == redraw) DashState.onChange = null;
        super.onDetachedFromWindow();
    }

    // ======================= 调色 =======================

    private static int blend(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        int aa = (a >>> 24), ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int ba = (b >>> 24), br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) (aa + (ba - aa) * t) << 24)
                | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8)
                | (int) (ab + (bb - ab) * t);
    }

    private int col(int night, int day) {
        return blend(night, day, mode);
    }

    private static int alpha(int c, float a) {
        int al = (int) (((c >>> 24) & 255) * a);
        return (al << 24) | (c & 0x00FFFFFF);
    }

    private static float norm(float d) {
        d = d % 360f;
        if (d < 0) d += 360f;
        return d;
    }

    private float currentSpeedKmh(long now) {
        if (st.carSpeedTs > 0 && st.carSpeed >= 0 && now - st.carSpeedTs <= Config.SPEED_KEEP_MS) return st.carSpeed;
        if (Config.GPS_SPEED_FALLBACK && st.gpsHasFix && st.gpsTs > 0 && now - st.gpsTs < 6000L) {
            return st.gpsSpeed * 3.6f;
        }
        return -1f;
    }

    // ======================= 绘制入口 =======================

    @Override protected void onDraw(Canvas canvas) {
        long now = System.currentTimeMillis();
        float dt = (lastFrame == 0 || now - lastFrame > 500L) ? 0.016f
                : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        frameAnim = false;

        // 车辆移动视为活动：重置久停计时
        if (currentSpeedKmh(now) > Config.MOVING_KMH) lastActivityWall = now;

        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        scale = Math.min(w / DW, h / DH);
        tx = (w - DW * scale) / 2f;
        ty = (h - DH * scale) / 2f;

        // 久停屏保：无车速、无触摸持续 SCREENSAVER_IDLE_MS → 纯时钟
        saverActive = st.screenOn && !pressed && !st.breakReminder && lastActivityWall > 0
                && now - lastActivityWall >= Config.SCREENSAVER_IDLE_MS;

        // 窗口亮度三档：日间 / 夜间 / 屏保
        float wantB = saverActive ? Config.BRIGHTNESS_SAVER
                : (st.dayMode ? Config.BRIGHTNESS_DAY : Config.BRIGHTNESS_NIGHT);
        if (listener != null && (Float.isNaN(lastBrightnessSent)
                || Math.abs(wantB - lastBrightnessSent) > 0.012f)) {
            lastBrightnessSent = wantB;
            listener.onBrightness(wantB);
        }

        p.setStyle(Paint.Style.FILL);
        p.setColor(saverActive ? 0xFF000000 : col(N_BG, D_BG));
        canvas.drawRect(0, 0, w, h, p);

        // 防烧屏：每分钟把内容整体平移 1px（四相循环）
        int phase = (int) ((now / 60000L) % 4L);
        float sx = phase == 1 ? 1f : phase == 3 ? -1f : 0f;
        float sy = phase == 2 ? 1f : phase == 3 ? -1f : 0f;

        canvas.save();
        canvas.translate(tx, ty);
        canvas.scale(scale, scale);

        if (saverActive) {
            drawSaver(canvas, now, sx, sy);
        } else {
            canvas.save();
            canvas.translate(sx, sy);

            float target = st.dayMode ? 1f : 0f;
            if (!modeInit) {
                modeInit = true;
                mode = target;
            } else {
                mode += (target - mode) * Math.min(1f, dt * 2.2f);
            }
            if (Math.abs(target - mode) < 0.004f) {
                mode = target;
            } else {
                frameAnim = true;
            }

            drawCompassPosCard(canvas, now, dt);
            drawSpeedCard(canvas, now, dt);
            drawClockCard(canvas, now);
            drawWeatherCard(canvas, now);
            drawTopBar(canvas, now);

            if (pressed && tripPress && !longFired) drawPressRing(canvas, now);
            if (bannerText != null) {
                if (now < bannerUntil) drawBanner(canvas);
                else bannerText = null;
            }
            if (st.breakReminder) drawBreakDialog(canvas);

            canvas.restore();
        }

        canvas.restore();

        // 按需重绘：动画 / 按住进度环 → 30fps；其余对齐下一个整秒（时钟、年龄文本）
        if (isAttachedToWindow()) {
            if (frameAnim || (pressed && tripPress && !longFired)) {
                postInvalidateDelayed(33);
            } else {
                long delay = 1000L - (now % 1000L) + 8L;
                if (bannerText != null && bannerUntil > now) {
                    delay = Math.min(delay, Math.max(16L, bannerUntil - now + 16L));
                }
                postInvalidateDelayed(delay);
            }
        }
    }

    // ======================= 基础绘制工具 =======================

    private void text(Canvas c, String s, float x, float y, float size, int color, Typeface tf, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tf);
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        p.setStrokeCap(Paint.Cap.BUTT);
        c.drawText(s, x, y, p);
    }

    private float measure(String s, float size, Typeface tf) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tf);
        p.setTextSize(size);
        return p.measureText(s);
    }

    private float fitSize(String s, float maxW, float base, Typeface tf) {
        float w = measure(s, base, tf);
        if (w <= maxW || w <= 0) return base;
        return base * maxW / w;
    }

    private void card(Canvas c, RectF r, int fill, int stroke) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(fill);
        c.drawRoundRect(r, CARD_R, CARD_R, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(stroke);
        c.drawRoundRect(r, CARD_R, CARD_R, p);
        p.setStyle(Paint.Style.FILL);
    }

    private static String fmtDuration(long ms) {
        long sec = Math.max(0, ms / 1000L);
        long hh = sec / 3600L;
        long mm = (sec % 3600L) / 60L;
        long ss = sec % 60L;
        return String.format(Locale.US, "%02d:%02d:%02d", hh, mm, ss);
    }

    private static String hhmm(long ms) {
        if (ms <= 0) return "--:--";
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    private static String dirName(float deg) {
        int idx = ((int) Math.round(norm(deg) / 45f)) & 7;
        return DIRS[idx];
    }

    // ======================= 车速卡 =======================

    // 车速卡 3D 车道背景：透视梯形路面 + 两侧路缘实线 + 中央透视虚线（近宽远窄、近长远短），昼夜各自配色
    private void drawLaneBg(Canvas c) {
        final float cx = 640f, yH = 200f, yB = 512f;
        final float h0 = 26f, h1 = 186f;
        int cTop = col(N_ROAD_TOP, D_ROAD_TOP), cBot = col(N_ROAD_BOT, D_ROAD_BOT);
        int cEdge = col(N_ROAD_EDGE, D_ROAD_EDGE), cDash = col(N_ROAD_DASH, D_ROAD_DASH);

        // 路面：顶部从天际线淡入，底部略深
        path.reset();
        path.moveTo(cx - h0, yH);
        path.lineTo(cx + h0, yH);
        path.lineTo(cx + h1, yB);
        path.lineTo(cx - h1, yB);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0f, yH, 0f, yB,
                new int[]{alpha(cTop, 0f), cTop, cBot},
                new float[]{0f, 0.22f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);

        // 两侧路缘线（画在路面内侧，宽度随透视渐宽）
        final float e0 = 1.2f, e1 = 11f;
        for (int side = -1; side <= 1; side += 2) {
            path.reset();
            path.moveTo(cx + side * h0, yH);
            path.lineTo(cx + side * (h0 - e0), yH);
            path.lineTo(cx + side * (h1 - e1), yB);
            path.lineTo(cx + side * h1, yB);
            path.close();
            p.setColor(cEdge);
            c.drawPath(path, p);
        }

        // 中央透视虚线
        final int n = 11;
        for (int i = 0; i < n; i++) {
            float t0 = (float) Math.pow((i + 0.08f) / n, 1.85);
            float t1 = (float) Math.pow((i + 0.62f) / n, 1.85);
            float ya = yH + (yB - yH) * t0, yb = yH + (yB - yH) * t1;
            float ha = 0.8f + 4.6f * t0, hb = 0.8f + 4.6f * t1;
            path.reset();
            path.moveTo(cx - ha, ya);
            path.lineTo(cx + ha, ya);
            path.lineTo(cx + hb, yb);
            path.lineTo(cx - hb, yb);
            path.close();
            p.setColor(cDash);
            c.drawPath(path, p);
        }
    }

    private void drawSpeedCard(Canvas c, long now, float dt) {
        card(c, R_SPEED, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        drawLaneBg(c);
        int cText = col(N_TEXT, D_TEXT), cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER);
        int cRed = col(N_RED, D_RED), cBlue = col(N_SPEED_BLUE, D_SPEED_BLUE);

        text(c, "车速", 474, 158, 26, cDim, tfMed, Paint.Align.LEFT);

        long ageCar = st.carSpeedTs > 0 ? now - st.carSpeedTs : -1;
        boolean carKeep = st.carSpeedTs > 0 && st.carSpeed >= 0 && ageCar <= Config.SPEED_KEEP_MS;
        boolean gpsFresh = st.gpsTs > 0 && st.gpsHasFix && now - st.gpsTs < 6000L;
        float targetSpeed;
        boolean have;
        boolean fresh;
        long ageMs;
        String srcTag;
        int srcColor;
        if (carKeep) {
            targetSpeed = st.carSpeed;
            have = true;
            fresh = ageCar <= Config.SPEED_FRESH_MS;
            ageMs = ageCar;
            srcTag = fresh ? "车辆总线 · CAN" : "车辆总线 · 滞留";
            srcColor = fresh ? cGreen : cAmber;
        } else if (Config.GPS_SPEED_FALLBACK && gpsFresh) {
            targetSpeed = st.gpsSpeed * 3.6f;
            have = true;
            fresh = true;
            ageMs = now - st.gpsTs;
            srcTag = "GPS 推算 · 兜底";
            srcColor = cAmber;
        } else {
            targetSpeed = 0f;
            have = false;
            fresh = false;
            ageMs = -1;
            srcTag = "无车速数据";
            srcColor = cFaint;
        }
        text(c, srcTag, 808, 156, 17, srcColor, tfMed, Paint.Align.RIGHT);

        if (have) {
            if (!animSpeedInit) {
                animSpeed = targetSpeed;
                animSpeedInit = true;
            } else {
                animSpeed += (targetSpeed - animSpeed) * Math.min(1f, dt * 8f);
                if (Math.abs(targetSpeed - animSpeed) > 0.25f) frameAnim = true;
                else animSpeed = targetSpeed;
            }
        }
        String spdStr = have ? String.valueOf(Math.round(animSpeed)) : "--";
        float spdSize = have ? fitSize(spdStr, 330f, 200f, tfLight) : 150f;
        // 车速数字按区间着色：0–50 蓝、51–100 绿、101–125 橙、126+ 红（按显示出的整数判定）
        int shownSpd = have ? Math.round(animSpeed) : -1;
        int rangeColor = shownSpd <= 50 ? cBlue
                : shownSpd <= 100 ? cGreen
                : shownSpd <= 125 ? cAmber
                : cRed;
        int spdColor = have ? (fresh ? rangeColor : alpha(rangeColor, 0.55f)) : cFaint;
        text(c, spdStr, 640, 414, spdSize, spdColor, tfLight, Paint.Align.CENTER);
        text(c, "km/h", 640, 458, 30, cDim, tfMed, Paint.Align.CENTER);

        String ageStr;
        if (have) {
            ageStr = fresh ? ("更新 " + Math.max(0L, ageMs / 1000L) + " 秒前")
                    : ("数据滞留 " + Math.max(0L, ageMs / 1000L) + " 秒");
        } else {
            ageStr = st.busBound ? "已连接车辆总线 · 等待车速" : "车辆总线未连接";
        }
        text(c, ageStr, 640, 492, 18, cFaint, tfMonoR, Paint.Align.CENTER);

        // 分隔线
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(col(N_STROKE, D_STROKE));
        c.drawLine(474, 516, 808, 516, p);
        p.setStyle(Paint.Style.FILL);

        // 本次行程：行驶时间 / 里程
        text(c, "行驶时间", 474, 548, 18, cDim, tfMed, Paint.Align.LEFT);
        String tStr = fmtDuration(st.driveMs);
        float tSize = fitSize(tStr, 168f, 34f, tfMono);
        text(c, tStr, 474, 596, tSize, cText, tfMono, Paint.Align.LEFT);

        text(c, "行驶里程", 666, 548, 18, cDim, tfMed, Paint.Align.LEFT);
        String dStr = String.format(Locale.US, "%.2f", st.distanceKm);
        float dSize = fitSize(dStr, 96f, 34f, tfMono);
        text(c, dStr, 666, 596, dSize, cText, tfMono, Paint.Align.LEFT);
        float dw = measure(dStr, dSize, tfMono);
        text(c, "km", 666 + dw + 6, 596, 18, cDim, tfMed, Paint.Align.LEFT);

        // 本次均速 / 最高车速
        String avgStr = st.driveMs >= 10000L
                ? String.format(Locale.US, "%.0f km/h", Math.min(999.0, st.distanceKm / (st.driveMs / 3600000.0)))
                : "-- km/h";
        String maxStr = st.tripMaxKmh > 0.5f ? String.format(Locale.US, "%.0f km/h", st.tripMaxKmh) : "-- km/h";
        text(c, "均速 " + avgStr + " · 最高 " + maxStr, 474, 630, 16, cDim, tfMed, Paint.Align.LEFT);

        // 今日行程（跨重启保留，跨天清零）
        text(c, String.format(Locale.US, "今日 %s · %.2f km", fmtDuration(st.todayDriveMs), st.todayDistanceKm),
                474, 655, 16, cDim, tfMed, Paint.Align.LEFT);

        text(c, "长按此区域 1.2 秒 · 清零行程", 640, 681, 13, cFaint, tfMed, Paint.Align.CENTER);
    }

    // ======================= 方位角 + 位置卡（左列，占 1/3 版面） =======================

    private void drawCompassPosCard(Canvas c, long now, float dt) {
        card(c, R_COMPASS, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        int cText = col(N_TEXT, D_TEXT), cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cAccent = col(N_ACCENT, D_ACCENT), cRed = col(N_RED, D_RED);
        int cPanel = col(N_PANEL, D_PANEL);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER);
        // 罗盘高对比主题：夜间橙 / 日间深蓝；盘底更深（夜）/ 更冷（日）与卡片拉开层次
        int cCompass = col(N_COMPASS, D_COMPASS), cDial = col(N_COMPASS_BG, D_COMPASS_BG);

        // ---------- 上半：方位角 ----------
        text(c, "方位角", 56, 150, 24, cDim, tfMed, Paint.Align.LEFT);
        String srcTag = st.headingSrc == 2 ? "GPS 航向" : st.headingSrc == 1 ? "电子罗盘" : "无方向数据";
        text(c, srcTag, 396, 148, 16, st.headingSrc == 0 ? cFaint : cDim, tfMed, Paint.Align.RIGHT);

        float cx = 226f, cy = 337f, R = 123f;
        boolean hasH = !Float.isNaN(st.heading);
        if (hasH) {
            float hTarget = norm(st.heading);
            if (Float.isNaN(animHeading)) {
                animHeading = hTarget;
            } else {
                float d = hTarget - animHeading;
                while (d > 180f) d -= 360f;
                while (d < -180f) d += 360f;
                if (Math.abs(d) > 0.25f) {
                    animHeading = norm(animHeading + d * Math.min(1f, dt * 8f));
                    float rem = hTarget - animHeading;
                    while (rem > 180f) rem -= 360f;
                    while (rem < -180f) rem += 360f;
                    if (Math.abs(rem) > 0.25f) frameAnim = true;
                    else animHeading = hTarget;
                } else {
                    animHeading = hTarget;
                }
            }
        } else {
            animHeading = Float.NaN;
        }

        // 当前方位名：放在罗盘正上方
        if (hasH) {
            text(c, dirName(st.heading), cx, 170f, 24, cCompass, tfBold, Paint.Align.CENTER);
        } else {
            text(c, "无法获取方向", cx, 170f, 18, cFaint, tfMed, Paint.Align.CENTER);
        }

        // 表盘底 + 高对比双层外环（主环 3px 主题色，内衬细环半透明）
        p.setStyle(Paint.Style.FILL);
        p.setColor(cDial);
        c.drawCircle(cx, cy, R, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeWidth(3f);
        p.setColor(cCompass);
        c.drawCircle(cx, cy, R - 1.5f, p);
        p.setStrokeWidth(1.2f);
        p.setColor(alpha(cCompass, 0.45f));
        c.drawCircle(cx, cy, R - 6.5f, p);

        // 刻度随航向整体旋转，使当前朝向始终对准正上方；正四向刻度加长，与外圈方位字对应
        float spin = hasH ? -animHeading : 0f;
        for (int deg = 0; deg < 360; deg += 15) {
            boolean major = deg % 90 == 0, mid = deg % 45 == 0;
            float len = major ? 16f : mid ? 11f : 6f;
            p.setStrokeWidth(major ? 2.8f : mid ? 2.2f : 1.6f);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setColor(major ? cCompass : alpha(cCompass, mid ? 0.85f : 0.55f));
            c.save();
            c.rotate(spin + deg, cx, cy);
            c.drawLine(cx, cy - R + 9f, cx, cy - R + 9f + len, p);
            c.restore();
        }
        p.setStrokeCap(Paint.Cap.BUTT);

        // 四向单字标注（北/东/南/西）放到罗盘外圈：随航向绕盘心旋转，文字始终水平正放不旋转
        String[] labels = {"北", "东", "南", "西"};
        float lr = 141f;
        for (int i = 0; i < 4; i++) {
            double a = Math.toRadians(spin + i * 90f);
            float lx = cx + (float) (Math.sin(a) * lr);
            float ly = cy - (float) (Math.cos(a) * lr);
            text(c, labels[i], lx, ly + 7f, 22, i == 0 ? cRed : cCompass, tfBold, Paint.Align.CENTER);
        }

        // 四向对应度数（0°/90°/180°/270°）留在盘内：与外圈方位字同步绕盘心旋转，文字水平正放
        String[] degLabels = {"0°", "90°", "180°", "270°"};
        float dr = 80f;
        for (int i = 0; i < 4; i++) {
            double a = Math.toRadians(spin + i * 90f);
            float lx = cx + (float) (Math.sin(a) * dr);
            float ly = cy - (float) (Math.cos(a) * dr);
            text(c, degLabels[i], lx, ly + 6f, 15, i == 0 ? cRed : cCompass, tfMono, Paint.Align.CENTER);
        }

        // 顶部固定基准标（移到盘内）：当前朝向永远指向它
        path.reset();
        path.moveTo(cx, cy - R + 9f);
        path.lineTo(cx - 9f, cy - R + 25f);
        path.lineTo(cx + 9f, cy - R + 25f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(hasH ? cCompass : cFaint);
        c.drawPath(path, p);

        // 中心数值（角度留在罗盘内）
        String hStr = hasH ? String.format(Locale.US, "%03d°", Math.round(norm(animHeading)) % 360) : "--°";
        text(c, hStr, cx, cy + 13f, 38, hasH ? cText : cFaint, tfMono, Paint.Align.CENTER);

        // ---------- 下半：GPS 分栏网格（方案 B：无内嵌底板，细线分格 2×1 数据格） ----------
        long fixAge = st.gpsTs > 0 ? now - st.gpsTs : -1;
        boolean freshFix = st.gpsHasFix && fixAge >= 0 && fixAge < 5000L;
        boolean hasFix = st.gpsHasFix;
        boolean hasLast = !Double.isNaN(st.lastLat) && !Double.isNaN(st.lastLon);
        boolean show = hasFix || hasLast;

        int cStroke = col(N_STROKE, D_STROKE);

        // 顶部分隔线（替代内嵌底板边界）
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(cStroke);
        c.drawLine(56, 496, 396, 496, p);

        // 标题行：GPS 定位 ｜ ● 状态
        text(c, "GPS 定位", 56, 523, 16, cDim, tfMed, Paint.Align.LEFT);
        String status;
        int sc;
        if (!st.gpsEnabled) {
            status = "GPS 已关闭";
            sc = cRed;
        } else if (freshFix) {
            status = st.accuracy > 0 ? String.format(Locale.US, "已定位 · ±%.0fm", st.accuracy) : "已定位";
            sc = cGreen;
        } else if (hasFix) {
            status = "定位信号弱";
            sc = cAmber;
        } else if (hasLast) {
            status = "上次位置 · 等待定位";
            sc = cAmber;
        } else {
            status = "等待定位…";
            sc = cAmber;
        }
        float stSize = fitSize(status, 210f, 15f, tfMed);
        float stW = measure(status, stSize, tfMed);
        text(c, status, 396, 523, stSize, sc, tfMed, Paint.Align.RIGHT);
        p.setStyle(Paint.Style.FILL);
        p.setColor(sc);
        c.drawCircle(396 - stW - 11f, 518f, 4f, p);

        // 网格线：竖线 x=232（y 538–617）+ 横线 y=624
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        p.setColor(cStroke);
        c.drawLine(232, 538, 232, 617, p);
        c.drawLine(56, 624, 396, 624, p);
        p.setStyle(Paint.Style.FILL);

        // ---- 左格：卫星 ----
        text(c, "卫星", 56, 560, 13, cFaint, tfMed, Paint.Align.LEFT);
        boolean hasGnss = st.gnssTs > 0 && st.gnssTotal > 0;
        String satV = hasGnss ? String.format(Locale.US, "%d/%d", st.gnssUsed, st.gnssTotal) : "--";
        int satC = hasGnss && st.gnssUsed > 0 ? cText : cFaint;
        text(c, satV, 56, 594, 30, satC, tfMono, Paint.Align.LEFT);
        float satW = measure(satV, 30f, tfMono);

        int barLevel = 0;
        if (hasGnss && st.gnssUsed > 0 && !Float.isNaN(st.gnssCn0)) {
            float cn = st.gnssCn0;
            barLevel = cn >= 40f ? 5 : cn >= 36f ? 4 : cn >= 32f ? 3 : cn >= 28f ? 2 : 1;
        }
        int barOn = barLevel <= 0 ? cFaint : barLevel <= 2 ? cAmber : cGreen;
        float barX = 56f + Math.min(satW + 12f, 116f);
        for (int i = 0; i < 5; i++) {
            float bh = 7f + i * 4f;
            tmp.set(barX + i * 9f, 594f - bh, barX + i * 9f + 5f, 594f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(i < barLevel ? barOn : cStroke);
            c.drawRoundRect(tmp, 1.5f, 1.5f, p);
        }

        StringBuilder sb = new StringBuilder();
        if (hasGnss && st.gnssUsed > 0) {
            if (st.gnssBd > 0) sb.append("北斗 ").append(st.gnssBd);
            if (st.gnssGps > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append("GPS ").append(st.gnssGps);
            }
            if (sb.length() == 0 && st.gnssGlo > 0) sb.append("GLONASS ").append(st.gnssGlo);
            if (sb.length() == 0 && st.gnssGal > 0) sb.append("Galileo ").append(st.gnssGal);
        }
        if (sb.length() > 0) {
            String constStr = sb.toString();
            text(c, constStr, 56, 615, fitSize(constStr, 158f, 13f, tfMed), cDim, tfMed, Paint.Align.LEFT);
        }

        // ---- 右格：海拔 ----
        double altV = hasFix ? st.alt : st.lastAlt;
        boolean hasAlt = show && !Double.isNaN(altV);
        String alt = hasAlt ? String.format(Locale.US, "%.1f m", altV) : "--";
        int vColor = hasFix ? cText : hasLast ? cDim : cFaint;
        text(c, "海拔", 254, 560, 13, cFaint, tfMed, Paint.Align.LEFT);
        text(c, alt, 254, 594, fitSize(alt, 142f, 30f, tfMono), vColor, tfMono, Paint.Align.LEFT);
        if (hasGnss && st.gnssUsed > 0 && !Float.isNaN(st.gnssCn0)) {
            text(c, String.format(Locale.US, "信号 %.0f dB", st.gnssCn0), 254, 615, 13, cDim, tfMed, Paint.Align.LEFT);
        } else if (hasGnss) {
            text(c, "信号 --", 254, 615, 13, cDim, tfMed, Paint.Align.LEFT);
        }

        // ---- 底部：北纬 ｜ 东经 两栏并排 ----
        double latV = hasFix ? st.lat : st.lastLat;
        double lonV = hasFix ? st.lon : st.lastLon;
        String lat = show ? String.format(Locale.US, "%s %.2f°", latV >= 0 ? "北纬" : "南纬", Math.abs(latV)) : "--";
        String lon = show ? String.format(Locale.US, "%s %.2f°", lonV >= 0 ? "东经" : "西经", Math.abs(lonV)) : "--";
        text(c, lat, 56, 666, fitSize(lat, 160f, 21f, tfMono), vColor, tfMono, Paint.Align.LEFT);
        text(c, lon, 254, 666, fitSize(lon, 142f, 21f, tfMono), vColor, tfMono, Paint.Align.LEFT);
    }

    // ======================= 时钟卡（右列上） =======================

    private void drawClockCard(Canvas c, long now) {
        card(c, R_CLOCK, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        int cText = col(N_TEXT, D_TEXT), cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);

        text(c, "时间", 884, 144, 22, cDim, tfMed, Paint.Align.LEFT);
        text(c, "本地时间", 1224, 142, 14, cFaint, tfMed, Paint.Align.RIGHT);

        cal.setTimeInMillis(now);
        String clock = String.format(Locale.US, "%02d:%02d:%02d",
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND));
        float sz = fitSize(clock, 340f, 58f, tfMono);
        text(c, clock, 884, 222, sz, cText, tfMono, Paint.Align.LEFT);

        String date = String.format(Locale.US, "%04d-%02d-%02d  %s",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
                WEEK[cal.get(Calendar.DAY_OF_WEEK) - 1]);
        String lunar = Lunar.dayText(now);
        if (!lunar.isEmpty()) date = date + " · " + lunar;
        float dateSize = fitSize(date, 340f, 19f, tfMed);
        text(c, date, 884, 270, dateSize, cDim, tfMed, Paint.Align.LEFT);
    }

    // ======================= 今日实况卡（右列下，时间模块下方） =======================

    private void drawWeatherCard(Canvas c, long now) {
        card(c, R_WEATHER, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        int cText = col(N_TEXT, D_TEXT), cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER), cAccent = col(N_ACCENT, D_ACCENT);

        boolean ok = st.weatherOk && st.weatherTs > 0 && !Float.isNaN(st.weatherTemp);
        boolean hasPos = st.gpsHasFix || (!Double.isNaN(st.lastLat) && !Double.isNaN(st.lastLon));

        String place = st.weatherPlace == null ? "" : st.weatherPlace.trim();
        String wTitle = place.isEmpty() ? "天气实况" : place + " 天气实况";
        float wSize = fitSize(wTitle, 230f, 22f, tfMed);
        text(c, wTitle, 884, 358, wSize, cDim, tfMed, Paint.Align.LEFT);

        String status;
        int sc;
        if (ok) {
            long age = now - st.weatherTs;
            String t = hhmm(st.weatherTs);
            if (age <= 45L * 60L * 1000L) {
                status = "更新于 " + t;
                sc = cGreen;
            } else {
                status = "数据滞后 " + t;
                sc = cAmber;
            }
        } else if (!hasPos) {
            status = "等待定位";
            sc = cAmber;
        } else {
            status = "获取中…";
            sc = cFaint;
        }
        text(c, status, 1224, 356, 14, sc, tfMed, Paint.Align.RIGHT);

        // 天气图标
        drawWeatherIcon(c, 916f, 424f, ok ? st.weatherCode : -1,
                cAmber, cAccent, cDim, cFaint);

        // 天气现象（晴/多云…）放大；主温度数字 72px，单位 °C 缩为其 2/3，宽度不够时整体等比缩小避免与现象文字相撞
        String cond = ok ? WeatherTracker.codeName(st.weatherCode) : "无实况数据";
        float condSize = fitSize(cond, 140f, 34f, tfBold);
        float condW = measure(cond, condSize, tfBold);
        String tempNum = ok ? String.format(Locale.US, "%d", Math.round(st.weatherTemp)) : "--";
        String tempUnit = "°C";
        float unitRatio = 2f / 3f;
        float tempW = Math.max(80f, 1224f - 14f - condW - 962f);
        float tempSize = 72f;
        float numW = measure(tempNum, tempSize, tfLight);
        float unitW = measure(tempUnit, tempSize * unitRatio, tfLight);
        if (numW + unitW > tempW) {
            tempSize = tempSize * tempW / (numW + unitW);
            numW = measure(tempNum, tempSize, tfLight);
            unitW = measure(tempUnit, tempSize * unitRatio, tfLight);
        }
        int tempColor = ok ? cText : cFaint;
        text(c, tempNum, 962, 452, tempSize, tempColor, tfLight, Paint.Align.LEFT);
        text(c, tempUnit, 962 + numW + 2f, 452, tempSize * unitRatio, tempColor, tfLight, Paint.Align.LEFT);

        // 体感
        String feels = ok && !Float.isNaN(st.weatherFeels)
                ? String.format(Locale.US, "体感 %d°C", Math.round(st.weatherFeels)) : "体感 --";
        text(c, cond, 1224, 428, condSize, ok ? cText : cFaint, tfBold, Paint.Align.RIGHT);
        text(c, feels, 1224, 458, 16, cDim, tfMed, Paint.Align.RIGHT);

        // 分隔线
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(col(N_STROKE, D_STROKE));
        c.drawLine(884, 482, 1224, 482, p);
        p.setStyle(Paint.Style.FILL);

        // 今日最高 / 最低（降水概率只在下方网格显示一次，不再重复）
        boolean hasRange = ok && !Float.isNaN(st.weatherMax) && !Float.isNaN(st.weatherMin);
        String range = hasRange
                ? String.format(Locale.US, "今日 最高 %d°C · 最低 %d°C", Math.round(st.weatherMax), Math.round(st.weatherMin))
                : "今日 最高 --°C · 最低 --°C";
        text(c, range, 884, 516, 17, hasRange ? cText : cFaint, tfMed, Paint.Align.LEFT);
        boolean hasPop = ok && st.weatherPrecip >= 0;

        // 详情 2×2
        String hum = ok && st.weatherHum >= 0 ? (st.weatherHum + "%") : "--";
        String wind;
        if (ok && !Float.isNaN(st.weatherWindDeg) && !Float.isNaN(st.weatherWindKmh)) {
            wind = WeatherTracker.windName(st.weatherWindDeg) + " " + WeatherTracker.windLevel(st.weatherWindKmh) + " 级";
        } else {
            wind = "--";
        }
        String cloud = ok && st.weatherCloud >= 0 ? (st.weatherCloud + "%") : "--";
        String popV = hasPop ? (st.weatherPrecip + "%") : "--";
        int vc = ok ? cText : cFaint;

        weatherCell(c, 884, 558, "湿度", hum, 30, vc, cFaint, tfMono, 162f);
        weatherCell(c, 1060, 558, "风", wind, 26, vc, cFaint, tfMed, 164f);
        weatherCell(c, 884, 622, "云量", cloud, 30, vc, cFaint, tfMono, 162f);
        weatherCell(c, 1060, 622, "降水概率", popV, 30, vc, cFaint, tfMono, 164f);
    }

    private void weatherCell(Canvas c, float x, float y, String label, String value, float valueSize,
                             int valueColor, int labelColor, Typeface vf, float maxW) {
        text(c, label, x, y, 16, labelColor, tfMed, Paint.Align.LEFT);
        float vs = fitSize(value, maxW, valueSize, vf);
        text(c, value, x, y + 34f, vs, valueColor, vf, Paint.Align.LEFT);
    }

    /** 扁平天气图标：无数据 / 晴 / 晴间多云 / 云 / 雾 / 雨 / 雪 / 雷 */
    private void drawWeatherIcon(Canvas c, float cx, float cy, int code,
                                 int cSun, int cAccent, int cCloud, int cFaint) {
        int type = WeatherTracker.iconType(code);
        if (type == 0) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f);
            p.setColor(cFaint);
            c.drawCircle(cx, cy, 22f, p);
            p.setStyle(Paint.Style.FILL);
            return;
        }
        if (type == 1) {
            p.setColor(cSun);
            c.drawCircle(cx, cy, 12f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(cSun);
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45.0);
                float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
                c.drawLine(cx + cs * 18f, cy + sn * 18f, cx + cs * 25f, cy + sn * 25f, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL);
            return;
        }
        if (type == 2) {
            // 太阳在后，云在前
            p.setColor(cSun);
            c.drawCircle(cx + 10f, cy - 11f, 10f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(cSun);
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45.0);
                float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
                c.drawLine(cx + 10f + cs * 14f, cy - 11f + sn * 14f, cx + 10f + cs * 19f, cy - 11f + sn * 19f, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL);
            drawCloud(c, cx - 5f, cy + 5f, 1f, cCloud);
            return;
        }
        if (type == 3) {
            drawCloud(c, cx, cy, 1f, cCloud);
            return;
        }
        if (type == 4) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(cCloud);
            for (int i = -1; i <= 1; i++) c.drawLine(cx - 24f, cy + i * 11f, cx + 24f, cy + i * 11f, p);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL);
            return;
        }
        // 云 + 雨 / 雪 / 雷
        drawCloud(c, cx, cy - 6f, 1f, cCloud);
        if (type == 5) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.5f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(cAccent);
            for (int i = -1; i <= 1; i++) {
                c.drawLine(cx + i * 13f - 1f, cy + 12f, cx + i * 13f - 6f, cy + 24f, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL);
        } else if (type == 6) {
            p.setColor(cAccent);
            for (int i = -1; i <= 1; i++) c.drawCircle(cx + i * 13f, cy + 17f, 3.5f, p);
        } else if (type == 7) {
            path.reset();
            path.moveTo(cx + 3f, cy + 8f);
            path.lineTo(cx - 8f, cy + 22f);
            path.lineTo(cx - 1f, cy + 22f);
            path.lineTo(cx - 5f, cy + 34f);
            path.lineTo(cx + 10f, cy + 17f);
            path.lineTo(cx + 2f, cy + 17f);
            path.close();
            p.setColor(cSun);
            c.drawPath(path, p);
        }
    }

    private void drawCloud(Canvas c, float cx, float cy, float k, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawCircle(cx - 10f * k, cy + 2f * k, 10f * k, p);
        c.drawCircle(cx + 2f * k, cy - 4f * k, 13f * k, p);
        c.drawCircle(cx + 14f * k, cy + 3f * k, 9f * k, p);
        tmp.set(cx - 20f * k, cy + 2f * k, cx + 22f * k, cy + 12f * k);
        c.drawRoundRect(tmp, 5f * k, 5f * k, p);
    }

    // ======================= 顶部状态栏 =======================

    /** 顶栏雪佛兰领结标（位图已抠除白底）：夜间压暗防眩光，日间全亮 */
    private void drawLogo(Canvas c) {
        if (logoBmp == null) return;
        float bright = LOGO_BRIGHT_NIGHT + (LOGO_BRIGHT_DAY - LOGO_BRIGHT_NIGHT) * mode;
        if (Math.abs(bright - logoShown) > 0.004f) {
            logoShown = bright;
            logoMat.setScale(bright, bright, bright, 1f);
            logoPaint.setColorFilter(new ColorMatrixColorFilter(logoMat));
        }
        float w = LOGO_WIDTH;
        float h = w * logoBmp.getHeight() / logoBmp.getWidth();
        tmp.set(LOGO_LEFT, LOGO_CENTER_Y - h / 2f, LOGO_LEFT + w, LOGO_CENTER_Y + h / 2f);
        c.drawBitmap(logoBmp, null, tmp, logoPaint);
    }

    private void drawTopBar(Canvas c, long now) {
        int cDim = col(N_DIM, D_DIM);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER), cRed = col(N_RED, D_RED);
        int cAccent = col(N_ACCENT, D_ACCENT);

        // 标题：雪佛兰领结标（位图，日/夜亮度不同）
        drawLogo(c);

        float x = 214f;
        int dot;
        String s;

        // 1. 车辆总线
        if (st.busOnline) {
            dot = cGreen;
            s = "车辆总线 · 已连接";
        } else if (st.busBound) {
            dot = cAmber;
            s = "车辆总线 · 等待数据";
        } else {
            dot = cRed;
            s = "车辆总线 · 未连接";
        }
        x = chip(c, x, 56, s, 19, dot, 0, 0, cDim);

        // 2. GPS
        if (!st.gpsEnabled) {
            dot = cRed;
            s = "GPS · 未开启";
        } else if (st.gpsHasFix && st.gpsTs > 0 && now - st.gpsTs < 5000L) {
            dot = cGreen;
            s = "GPS · 已定位";
        } else {
            dot = cAmber;
            s = "GPS · 定位中";
        }
        x = chip(c, x, 56, s, 19, dot, 0, 0, cDim);

        // 3. 自动启动守护
        boolean ready = st.overlayOk && (st.a11yOk || st.usageOk);
        x = chip(c, x, 56, ready ? "自动启动 · 已就绪" : "自动启动 · 点击授权",
                19, ready ? cGreen : cAmber, 0, 0, cDim);

        // 4. 日/夜模式（点按切换 自动 → 手动日间 → 手动夜间）
        int icon, iconColor;
        if (st.modeOverride == 1) {
            s = "日间模式 · 手动";
            icon = 1;
            iconColor = cAmber;
        } else if (st.modeOverride == 2) {
            s = "夜间模式 · 手动";
            icon = 2;
            iconColor = cAccent;
        } else {
            s = st.dayMode
                    ? ("日间模式 · 日落 " + hhmm(st.sunsetMs))
                    : ("夜间模式 · 日出 " + hhmm(st.sunriseMs));
            icon = st.dayMode ? 1 : 2;
            iconColor = st.dayMode ? cAmber : cAccent;
        }
        modeChipL = x;
        modeChipR = -1f;
        float nx = chip(c, x, 56, s, 19, -1, icon, iconColor, cDim);
        modeChipR = nx - 12f;
    }

    /**
     * 状态胶囊。dotColor != -1 画圆点；icon: 1=太阳 2=月亮。
     * 返回下一个胶囊的起始 x。
     */
    private float chip(Canvas c, float x, float cy, String label, float size,
                       int dotColor, int icon, int iconColor, int textColor) {
        float tw = measure(label, size, tfMed);
        float h = 40f;
        float padL = 16f, padR = 16f;
        float lead = icon > 0 ? 24f : (dotColor != -1 ? 16f : 0f);
        float w = padL + lead + tw + padR;
        int fill = col(N_PANEL, D_PANEL), stroke = col(N_STROKE, D_STROKE);

        tmp.set(x, cy - h / 2f, x + w, cy + h / 2f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(fill);
        c.drawRoundRect(tmp, h / 2f, h / 2f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(stroke);
        c.drawRoundRect(tmp, h / 2f, h / 2f, p);
        p.setStyle(Paint.Style.FILL);

        float ix = x + padL;
        if (icon == 1) {
            // 太阳
            p.setColor(iconColor);
            c.drawCircle(ix + 6f, cy, 5f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(iconColor);
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45.0);
                float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
                c.drawLine(ix + 6f + cs * 8f, cy + sn * 8f, ix + 6f + cs * 12f, cy + sn * 12f, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
        } else if (icon == 2) {
            // 月亮（挖圆法）
            p.setColor(iconColor);
            c.drawCircle(ix + 6f, cy, 8f, p);
            p.setColor(fill);
            c.drawCircle(ix + 10f, cy - 3f, 7f, p);
        } else if (dotColor != -1) {
            p.setColor(dotColor);
            c.drawCircle(ix + 4f, cy, 4.5f, p);
        }
        text(c, label, x + padL + lead, cy + size * 0.36f, size, textColor, tfMed, Paint.Align.LEFT);
        return x + w + 12f;
    }

    // ======================= 叠加层：清零进度环 / 提示条 / 屏保 =======================

    private void drawPressRing(Canvas c, long now) {
        float prog = Math.max(0f, Math.min(1f, (now - downWall) / 1200f));
        int cText = col(N_TEXT, D_TEXT), cDim = col(N_DIM, D_DIM), cAccent = col(N_ACCENT, D_ACCENT);
        int cCard = col(N_CARD, D_CARD);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0x66000000);
        c.drawRect(0, 0, DW, DH, p);

        float cx = 640f, cy = 352f, r = 54f;
        p.setColor(alpha(cCard, 0.95f));
        c.drawCircle(cx, cy, r + 14f, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(alpha(cDim, 0.35f));
        c.drawCircle(cx, cy, r, p);
        if (prog > 0f) {
            tmp.set(cx - r, cy - r, cx + r, cy + r);
            p.setColor(cAccent);
            c.drawArc(tmp, -90f, Math.max(2f, 360f * prog), false, p);
        }
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
        text(c, "清零", cx, cy + 9f, 26, cText, tfBold, Paint.Align.CENTER);
        text(c, "继续按住清零 · 松手取消", cx, cy + r + 42f, 17, cDim, tfMed, Paint.Align.CENTER);
    }

    private void drawBanner(Canvas c) {
        String s = bannerText;
        if (s == null || s.isEmpty()) return;
        float size = 19f;
        float tw = measure(s, size, tfMed);
        float w = tw + 60f, h = 38f, cx = 640f, cy = 681f;
        tmp.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(col(N_ACCENT, D_ACCENT));
        c.drawRoundRect(tmp, h / 2f, h / 2f, p);
        text(c, s, cx, cy + size * 0.36f, size, col(0xFF06151B, 0xFFFFFFFF), tfMed, Paint.Align.CENTER);
    }

    /** 连续驾驶提醒弹窗：半透明遮罩 + 居中卡片，任意点击屏幕关闭 */
    private void drawBreakDialog(Canvas c) {
        int cText = col(N_TEXT, D_TEXT), cDim = col(N_DIM, D_DIM);
        int cAmber = col(N_AMBER, D_AMBER), cCard = col(N_CARD, D_CARD), cStroke = col(N_STROKE, D_STROKE);

        // 半透明遮罩
        p.setStyle(Paint.Style.FILL);
        p.setColor(col(0xB8000000, 0x99101824));
        c.drawRect(0, 0, DW, DH, p);

        // 居中卡片
        tmp.set(330f, 162f, 950f, 558f);
        p.setColor(cCard);
        c.drawRoundRect(tmp, 28f, 28f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.5f);
        p.setColor(alpha(cAmber, 0.9f));
        c.drawRoundRect(tmp, 28f, 28f, p);
        p.setStyle(Paint.Style.FILL);

        // 警示圆标
        float icx = 640f, icy = 238f, ir = 36f;
        p.setColor(alpha(cAmber, 0.16f));
        c.drawCircle(icx, icy, ir, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.5f);
        p.setColor(cAmber);
        c.drawCircle(icx, icy, ir, p);
        p.setStyle(Paint.Style.FILL);
        text(c, "!", icx, icy + 16f, 46, cAmber, tfBold, Paint.Align.CENTER);

        int hours = Math.max(1, st.breakReminderHours);
        text(c, "连续驾驶提醒", 640f, 310f, 24, cDim, tfMed, Paint.Align.CENTER);
        text(c, "已连续驾驶 " + hours + " 小时", 640f, 380f, 46, cText, tfBold, Paint.Align.CENTER);
        text(c, "请注意休息，避免疲劳驾驶", 640f, 428f, 22, cDim, tfMed, Paint.Align.CENTER);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(cStroke);
        c.drawLine(390, 464, 890, 464, p);
        p.setStyle(Paint.Style.FILL);

        text(c, "点击屏幕任意位置关闭", 640f, 508f, 19, cAmber, tfMed, Paint.Align.CENTER);
    }

    /** 久停屏保：纯黑底 + 大时钟，点屏唤醒 */
    private void drawSaver(Canvas c, long now, float sx, float sy) {
        cal.setTimeInMillis(now);
        String hm = String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
        String ss = String.format(Locale.US, ":%02d", cal.get(Calendar.SECOND));
        String date = String.format(Locale.US, "%04d-%02d-%02d  %s",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
                WEEK[cal.get(Calendar.DAY_OF_WEEK) - 1]);

        c.save();
        c.translate(sx, sy);
        float hmSize = 170f;
        float wHm = measure(hm, hmSize, tfLight);
        float ssSize = 54f;
        float wSs = measure(ss, ssSize, tfMonoR);
        float total = wHm + 10f + wSs;
        float startX = 640f - total / 2f;
        text(c, hm, startX, 398f, hmSize, 0xFFE9EFF6, tfLight, Paint.Align.LEFT);
        text(c, ss, startX + wHm + 10f, 398f, ssSize, 0xFF8494A6, tfMonoR, Paint.Align.LEFT);
        text(c, date, 640f, 468f, 28, 0xFF8494A6, tfMed, Paint.Align.CENTER);
        text(c, "轻触屏幕唤醒", 640f, 678f, 16, 0xFF4E5D6E, tfMed, Paint.Align.CENTER);
        c.restore();
    }

    private void showBanner(String s, long durMs) {
        bannerText = s;
        bannerUntil = System.currentTimeMillis() + durMs;
        postInvalidate();
    }

    // ======================= 触摸 =======================

    @Override public boolean onTouchEvent(MotionEvent e) {
        long nowWall = System.currentTimeMillis();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastActivityWall = nowWall;
                if (st.breakReminder) {   // 连续驾驶提醒中：任意点击屏幕即关闭，不触发其他交互
                    st.breakReminder = false;
                    st.breakReminderHours = 0;
                    pressed = false;
                    tripPress = false;
                    longFired = false;
                    saverActive = false;
                    removeCallbacks(longPress);
                    Logger.log("break", "dismissed by tap");
                    DashState.notifyChanged();
                    postInvalidate();
                    return true;
                }
                if (saverActive) {   // 屏保中：点屏仅唤醒，不触发清零/授权
                    saverActive = false;
                    removeCallbacks(longPress);
                    postInvalidate();
                    return true;
                }
                pressed = true;
                longFired = false;
                downTime = SystemClock.uptimeMillis();
                downWall = nowWall;
                downX = e.getX();
                downY = e.getY();
                float dx0 = (e.getX() - tx) / Math.max(scale, 0.0001f);
                float dy0 = (e.getY() - ty) / Math.max(scale, 0.0001f);
                tripPress = dx0 >= TRIP_L && dx0 <= TRIP_R && dy0 >= TRIP_T && dy0 <= TRIP_B;
                removeCallbacks(longPress);
                if (tripPress) postDelayed(longPress, 1200L);
                postInvalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pressed && (Math.abs(e.getX() - downX) > 30f || Math.abs(e.getY() - downY) > 30f)) {
                    pressed = false;
                    tripPress = false;
                    removeCallbacks(longPress);
                    postInvalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (pressed && !longFired && SystemClock.uptimeMillis() - downTime < 500L) {
                    float dx = (e.getX() - tx) / Math.max(scale, 0.0001f);
                    float dy = (e.getY() - ty) / Math.max(scale, 0.0001f);
                    if (dy >= 36f && dy <= 76f && dx >= modeChipL && dx <= modeChipR && listener != null) {
                        listener.onModeChipClick();
                    } else if (dy < 104f && listener != null) {
                        listener.onSetupClick();
                    } else if (dx < 110f && dy > 630f && listener != null) {
                        // 隐藏退出：左下角 2.5 秒内连点 5 次回桌面
                        long wall = System.currentTimeMillis();
                        if (wall - cornerTapLast <= Config.EXIT_TAP_WINDOW_MS) cornerTaps++;
                        else cornerTaps = 1;
                        cornerTapLast = wall;
                        if (cornerTaps >= Config.EXIT_TAP_COUNT) {
                            cornerTaps = 0;
                            listener.onExitTap();
                        }
                    }
                }
                pressed = false;
                tripPress = false;
                postInvalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                tripPress = false;
                removeCallbacks(longPress);
                postInvalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
