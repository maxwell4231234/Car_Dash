package com.maxwell.cardash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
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
        /** 点击右上角车型图：语音控制测试入口 */
        void onVoiceTap();
    }

    private static final float DW = 1280f, DH = 720f;
    private static final float CARD_R = 26f;

    // 三列等宽各占 1/3：左=方位角+位置，中=车速，右=时间+今日实况
    private static final RectF R_COMPASS = new RectF(28, 104, 424, 692);
    private static final RectF R_SPEED = new RectF(442, 104, 838, 692);
    private static final RectF R_CLOCK = new RectF(856, 104, 1252, 300);
    private static final RectF R_WEATHER = new RectF(856, 316, 1252, 692);

    /** 清零长按只认「本次行程」里程信息区域（车速卡分隔线以下） */
    private static final float TRIP_L = 442f, TRIP_T = 500f, TRIP_R = 838f, TRIP_B = 692f;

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
    // 罗盘高对比主题：夜间「香槟琥珀金」（低蓝光低眩光）/ 日间深蓝；主色 → 深色、盘底、读数、指北红、盘沿侧壁
    private static final int N_COMPASS = 0xFFF3C06A;
    private static final int N_COMPASS_DEEP = 0xFFC98A35;
    private static final int N_COMPASS_BG = 0xFF0B1017;
    private static final int N_COMPASS_TEXT = 0xFFFFF0D2;
    private static final int N_COMPASS_RED = 0xFFFF7A6B;
    private static final int N_COMPASS_WALL_TOP = 0xFF8A5A22;
    private static final int N_COMPASS_WALL_BOT = 0xFF3D260D;
    private static final int D_COMPASS = 0xFF0B4E96;
    private static final int D_COMPASS_DEEP = 0xFF083C75;
    private static final int D_COMPASS_BG = 0xFFE9F1FA;
    private static final int D_COMPASS_TEXT = 0xFF0E1B2A;
    private static final int D_COMPASS_RED = 0xFFD1453B;
    private static final int D_COMPASS_WALL_TOP = 0xFF0E4D90;
    private static final int D_COMPASS_WALL_BOT = 0xFF072E58;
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
    // 时间 / 天气 / GPS 模块点缀色（夜间柔和亮色 / 日间白底深饱和色）
    private static final int N_CLOCK = 0xFF8FD8FF, D_CLOCK = 0xFF0B4E96;
    private static final int N_VIOLET = 0xFFB9A6FF, D_VIOLET = 0xFF5B45C4;
    private static final int N_LUNAR = 0xFFFFC46B, D_LUNAR = 0xFFB46A00;
    private static final int N_TEMP_ICE = 0xFFA6E9FF, D_TEMP_ICE = 0xFF0E7FA8;
    private static final int N_TEMP_COLD = 0xFF7FC8FF, D_TEMP_COLD = 0xFF1D6FD0;
    private static final int N_TEMP_COOL = 0xFF5FD4F0, D_TEMP_COOL = 0xFF0885A8;
    private static final int N_TEMP_WARM = 0xFFFFC46B, D_TEMP_WARM = 0xFFB46A00;
    private static final int N_TEMP_HOT = 0xFFFF9A5B, D_TEMP_HOT = 0xFFC2540A;
    private static final int N_TEMP_RED = 0xFFFF6B6B, D_TEMP_RED = 0xFFD1453B;
    private static final int N_COND_SUN = 0xFFFFC46B, D_COND_SUN = 0xFFB46A00;
    private static final int N_COND_CLOUD = 0xFFA9C8FF, D_COND_CLOUD = 0xFF355C9C;
    private static final int N_COND_RAIN = 0xFF6FB6FF, D_COND_RAIN = 0xFF1D6FD0;
    private static final int N_COND_SNOW = 0xFF9BE7FF, D_COND_SNOW = 0xFF0E7FA8;
    private static final int N_COND_STORM = 0xFFC4A5FF, D_COND_STORM = 0xFF5B45C4;
    private static final int N_WX_HUM = 0xFF6FB6FF, D_WX_HUM = 0xFF1D6FD0;
    private static final int N_WX_WIND = 0xFF5BE49B, D_WX_WIND = 0xFF128C5E;
    private static final int N_WX_CLOUD = 0xFFB9A6FF, D_WX_CLOUD = 0xFF5B45C4;
    private static final int N_WX_PRECIP = 0xFF5FD4F0, D_WX_PRECIP = 0xFF0885A8;
    private static final int N_GPS_SAT = 0xFF5FD4F0, D_GPS_SAT = 0xFF0885A8;
    private static final int N_GPS_ALT = 0xFF5BE49B, D_GPS_ALT = 0xFF128C5E;
    private static final int N_GPS_COORD = 0xFF9DB9FF, D_GPS_COORD = 0xFF2D4F9E;
    // 3D 透视前倾：罗盘与速度读数同角度（绕水平轴，上沿后仰 / 下沿靠近），设计坐标下透视距离 760
    private static final float COMPASS_TILT = 30f, COMPASS_PERSP = 760f;
    private static final float SPEED_TILT = 30f, SPEED_PERSP = 760f;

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
    // 顶栏右上角车型图（去背景透明 PNG）：与车标同一套日/夜亮度（夜间压暗 0.60 防眩光，日间全亮）
    private static final float CAR_RIGHT = 1252f, CAR_CENTER_Y = 56f, CAR_WIDTH = 156f, CAR_GAP = 8f;
    private final Paint carPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final ColorMatrix carMat = new ColorMatrix();
    private Bitmap carBmp;
    private float carShown = -1f;
    private final RectF tmp = new RectF();
    private final Calendar cal = Calendar.getInstance();
    private final Calendar calUtc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));

    private final Typeface tfLight = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface tfMed = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    // 数字用 sans-serif（Roboto：0 干净空心无点无斜线）+ tnum 等宽数字，替代带点 0 的 monospace
    // 全局取消粗体（700→500）：数字统一用 medium（500）字重 + tnum
    private final Typeface tfMono = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface tfMonoR = Typeface.create("sans-serif", Typeface.NORMAL);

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
        try {
            carBmp = BitmapFactory.decodeResource(getResources(), R.drawable.car_malibu);
        } catch (Throwable ignored) {
            carBmp = null;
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

    private boolean isMono(Typeface tf) {
        return tf == tfMono || tf == tfMonoR;
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Typeface tf, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tf);
        p.setFontFeatureSettings(isMono(tf) ? "tnum" : null);
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        p.setStrokeCap(Paint.Cap.BUTT);
        c.drawText(s, x, y, p);
    }

    private float measure(String s, float size, Typeface tf) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tf);
        p.setFontFeatureSettings(isMono(tf) ? "tnum" : null);
        p.setTextSize(size);
        return p.measureText(s);
    }

    private float fitSize(String s, float maxW, float base, Typeface tf) {
        float w = measure(s, base, tf);
        if (w <= maxW || w <= 0) return base;
        return base * maxW / w;
    }

    /** 多色分段文字的一段：文本 + 颜色 */
    private static final class Seg {
        final String t; final int c;
        Seg(String t, int c) { this.t = t; this.c = c; }
    }

    /** 多色分段文字（左对齐）：整体超宽时等比缩放字号；返回绘制宽度 */
    private float textSegs(Canvas c, float x, float y, float size, float maxW, Typeface tf, Seg... segs) {
        float total = 0f;
        for (Seg s : segs) total += measure(s.t, size, tf);
        if (maxW > 0f && total > maxW && total > 0f) size *= maxW / total;
        float cx = x;
        for (Seg s : segs) {
            if (s.t.isEmpty()) continue;
            text(c, s.t, cx, y, size, s.c, tf, Paint.Align.LEFT);
            cx += measure(s.t, size, tf);
        }
        return cx - x;
    }

    /** 多色分段文字（水平居中）：整体超宽时等比缩放字号；返回绘制宽度 */
    private float textCenterSegs(Canvas c, float centerX, float y, float size, float maxW, Typeface tf, Seg... segs) {
        float total = 0f;
        for (Seg s : segs) total += measure(s.t, size, tf);
        if (maxW > 0f && total > maxW && total > 0f) {
            size *= maxW / total;
            total = 0f;
            for (Seg s : segs) total += measure(s.t, size, tf);
        }
        float cx = centerX - total / 2f;
        for (Seg s : segs) {
            if (s.t.isEmpty()) continue;
            text(c, s.t, cx, y, size, s.c, tf, Paint.Align.LEFT);
            cx += measure(s.t, size, tf);
        }
        return total;
    }

    /** 多色分段文字（右对齐）：返回总宽 */
    private float textRightSegs(Canvas c, float rx, float y, float size, Typeface tf, Seg... segs) {
        return textRightSegs(c, rx, y, size, 0f, tf, segs);
    }

    /** 多色分段文字（右对齐）：整体超宽时等比缩放字号；返回总宽 */
    private float textRightSegs(Canvas c, float rx, float y, float size, float maxW, Typeface tf, Seg... segs) {
        float total = 0f;
        for (Seg s : segs) total += measure(s.t, size, tf);
        if (maxW > 0f && total > maxW && total > 0f) {
            size *= maxW / total;
            total = 0f;
            for (Seg s : segs) total += measure(s.t, size, tf);
        }
        float cx = rx - total;
        for (Seg s : segs) {
            if (s.t.isEmpty()) continue;
            text(c, s.t, cx, y, size, s.c, tf, Paint.Align.LEFT);
            cx += measure(s.t, size, tf);
        }
        return total;
    }

    /**
     * 透视前倾矩阵：绕 (cx,cy) 水平轴旋转 deg（上沿后仰、下沿靠近），设计坐标下透视距离 persp。
     * 输出必须回到盘心原位：x'' = cx + (x-cx)/w，y'' = cy + cos*(y-cy)/w，w = 1 - k*(y-cy)。
     * 矩阵行主序展开（含齐次 w）：
     *   x' = x + cx*(w-1) = x - cx*k*y + cx*k*cy
     *   y' = cos*y + cy*(w-cos) = (cos-cy*k)*y + cy*(1-cos+k*cy)
     *   w  = -k*y + 1 + k*cy
     * 注意：不能只写平移 -cx/-cy 不写回程平移，否则 (cx,cy) 会被投到画布原点（左上角）。
     */
    private static Matrix tiltMatrix(float cx, float cy, float deg, float persp) {
        double rad = Math.toRadians(deg);
        float cos = (float) Math.cos(rad);
        float k = (float) (Math.sin(rad) / persp);
        Matrix m = new Matrix();
        m.setValues(new float[]{
                1f, -cx * k, cx * k * cy,
                0f, cos - cy * k, cy * (1f - cos + k * cy),
                0f, -k, 1f + k * cy
        });
        return m;
    }

    /** 倾斜平面内纵向偏移 dy 处的透视缩放系数（与 tiltMatrix 同一投影，供不倾斜文字层定位） */
    private static float tiltScaleAt(float dy, float deg, float persp) {
        double rad = Math.toRadians(deg);
        float z = dy * (float) Math.sin(rad);
        return persp / (persp - z);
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
        final float cx = 640f, yH = 181f, yB = 480f;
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
        int cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER);
        int cRed = col(N_RED, D_RED), cBlue = col(N_SPEED_BLUE, D_SPEED_BLUE);
        int cClock = col(N_CLOCK, D_CLOCK), cViolet = col(N_VIOLET, D_VIOLET);

        text(c, "车速", 474, 150, 26, cDim, tfMed, Paint.Align.LEFT);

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
        text(c, srcTag, 808, 150, 17, srcColor, tfMed, Paint.Align.RIGHT);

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
        // 速度数字字号较原 200 缩小 30%（200 → 140；无数据占位按同比例 150 → 105）
        float spdSize = have ? fitSize(spdStr, 330f, 140f, tfLight) : 105f;
        // 车速数字按区间着色：0–50 蓝、51–100 绿、101–125 橙、126+ 红（按显示出的整数判定）
        int shownSpd = have ? Math.round(animSpeed) : -1;
        int rangeColor = speedRangeColor(shownSpd, cBlue, cGreen, cAmber, cRed);
        int spdColor = have ? (fresh ? rangeColor : alpha(rangeColor, 0.55f)) : cFaint;

        String ageStr;
        if (have) {
            ageStr = fresh ? ("更新 " + Math.max(0L, ageMs / 1000L) + " 秒前")
                    : ("数据滞留 " + Math.max(0L, ageMs / 1000L) + " 秒");
        } else {
            ageStr = st.busBound ? "已连接车辆总线 · 等待车速" : "车辆总线未连接";
        }

        // 速度读数（数字 / km/h / 时龄）整体绕 (640,335) 水平轴前倾 30°，与 3D 车道同一消失方向
        // 车速显示区高度 +50px：车道 yB 480、透视中心 335、基线 377/412/441
        c.save();
        c.concat(tiltMatrix(640f, 335f, SPEED_TILT, SPEED_PERSP));
        text(c, spdStr, 640, 377, spdSize, spdColor, tfLight, Paint.Align.CENTER);
        text(c, "km/h", 640, 412, 30, cDim, tfMed, Paint.Align.CENTER);
        text(c, ageStr, 640, 441, 18, cFaint, tfMonoR, Paint.Align.CENTER);
        c.restore();

        // 分隔线（里程信息上移至车速底部；与右列定位/天气模块顶线统一 y=500）
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(col(N_STROKE, D_STROKE));
        c.drawLine(474, 500, 808, 500, p);
        p.setStyle(Paint.Style.FILL);

        // 本次行程：行驶时间（蓝，与时钟同色系）/ 里程（紫）；标签灰、单位次级灰
        // 行距加大适应模块高度：标签 526 / 主值 578 / 均速最高 628 / 今日 672
        text(c, "行驶时间", 474, 526, 21.6f, cDim, tfMed, Paint.Align.LEFT);
        String tStr = fmtDuration(st.driveMs);
        float tSize = fitSize(tStr, 168f, 40.8f, tfMono);
        text(c, tStr, 474, 578, tSize, cClock, tfMono, Paint.Align.LEFT);

        text(c, "行驶里程", 666, 526, 21.6f, cDim, tfMed, Paint.Align.LEFT);
        String dStr = String.format(Locale.US, "%.2f", st.distanceKm);
        float dSize = fitSize(dStr, 104f, 40.8f, tfMono);
        text(c, dStr, 666, 578, dSize, cViolet, tfMono, Paint.Align.LEFT);
        float dw = measure(dStr, dSize, tfMono);
        text(c, "km", 666 + dw + 5, 578, 21.6f, cDim, tfMed, Paint.Align.LEFT);

        // 本次均速 / 最高车速：数字按车速区间色（蓝≤50 / 绿≤100 / 橙≤125 / 红>125），单位次级灰
        double avgV = st.driveMs >= 10000L
                ? Math.min(999.0, st.distanceKm / (st.driveMs / 3600000.0)) : Double.NaN;
        float maxV = st.tripMaxKmh > 0.5f ? st.tripMaxKmh : Float.NaN;
        java.util.ArrayList<Seg> spdSegs = new java.util.ArrayList<>();
        spdSegs.add(new Seg("均速 ", cDim));
        if (Double.isNaN(avgV)) {
            spdSegs.add(new Seg("--", cFaint));
        } else {
            int av = (int) Math.round(avgV);
            spdSegs.add(new Seg(String.format(Locale.US, "%d", av), speedRangeColor(av, cBlue, cGreen, cAmber, cRed)));
            spdSegs.add(new Seg(" km/h", cDim));
        }
        spdSegs.add(new Seg(" · ", cFaint));
        spdSegs.add(new Seg("最高 ", cDim));
        if (Float.isNaN(maxV)) {
            spdSegs.add(new Seg("--", cFaint));
        } else {
            int mv = Math.round(maxV);
            spdSegs.add(new Seg(String.format(Locale.US, "%d", mv), speedRangeColor(mv, cBlue, cGreen, cAmber, cRed)));
            spdSegs.add(new Seg(" km/h", cDim));
        }
        textSegs(c, 474, 628, 25f, 332f, tfMed, spdSegs.toArray(new Seg[0]));

        // 今日行程（跨重启保留，跨天清零）：时长蓝、里程紫，与上方本次行程同色系
        textSegs(c, 474, 672, 25f, 332f, tfMed,
                new Seg("今日 ", cDim),
                new Seg(fmtDuration(st.todayDriveMs), cClock),
                new Seg(" · ", cFaint),
                new Seg(String.format(Locale.US, "%.2f", st.todayDistanceKm), cViolet),
                new Seg(" km", cDim));
    }

    private static int speedRangeColor(int v, int blue, int green, int amber, int red) {
        return v <= 50 ? blue : v <= 100 ? green : v <= 125 ? amber : red;
    }

    // ======================= 方位角 + 位置卡（左列，占 1/3 版面） =======================

    private void drawCompassPosCard(Canvas c, long now, float dt) {
        card(c, R_COMPASS, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        int cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cAccent = col(N_ACCENT, D_ACCENT), cRed = col(N_RED, D_RED);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER);
        // 罗盘主题：夜间香槟琥珀金 / 日间深蓝
        int cCompass = col(N_COMPASS, D_COMPASS);
        int cCompassDeep = col(N_COMPASS_DEEP, D_COMPASS_DEEP);
        int cDial = col(N_COMPASS_BG, D_COMPASS_BG);
        int cCompassText = col(N_COMPASS_TEXT, D_COMPASS_TEXT);
        int cCompassRed = col(N_COMPASS_RED, D_COMPASS_RED);
        int cGpsSat = col(N_GPS_SAT, D_GPS_SAT), cGpsAlt = col(N_GPS_ALT, D_GPS_ALT), cGpsCoord = col(N_GPS_COORD, D_GPS_COORD);

        // ---------- 上半：方位角 ----------
        text(c, "方位角", 56, 150, 24, cDim, tfMed, Paint.Align.LEFT);
        // 右上角原「GPS 航向」：改为卫星信息（卫星数 + 北斗/GPS 星座计数），超 252 等比缩字号
        boolean hasGnss = st.gnssTs > 0 && st.gnssTotal > 0;
        java.util.ArrayList<Seg> tagSegs = new java.util.ArrayList<>();
        if (hasGnss) {
            tagSegs.add(new Seg("卫星 ", cDim));
            tagSegs.add(new Seg(String.format(Locale.US, "%d/%d", st.gnssUsed, st.gnssTotal),
                    st.gnssUsed > 0 ? cGpsSat : cFaint));
            StringBuilder cs = new StringBuilder();
            if (st.gnssUsed > 0) {
                if (st.gnssBd > 0) cs.append("北斗 ").append(st.gnssBd);
                if (st.gnssGps > 0) {
                    if (cs.length() > 0) cs.append(" · ");
                    cs.append("GPS ").append(st.gnssGps);
                }
                if (cs.length() == 0 && st.gnssGlo > 0) cs.append("GLONASS ").append(st.gnssGlo);
                if (cs.length() == 0 && st.gnssGal > 0) cs.append("Galileo ").append(st.gnssGal);
            }
            if (cs.length() > 0) tagSegs.add(new Seg(" · " + cs, cDim));
        } else {
            tagSegs.add(new Seg("卫星 --", cFaint));
        }
        textRightSegs(c, 396, 150, 16f, 252f, tfMed, tagSegs.toArray(new Seg[0]));

        // 罗盘整体上移 50px（中心 363 → 313）并放大 20%（半径 123 → 147.6）
        float cx = 226f, cy = 313f, R = 147.6f;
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

        float spin = hasH ? -animHeading : 0f;
        float cosT = (float) Math.cos(Math.toRadians(COMPASS_TILT));

        // 投影：倾斜盘面投在卡片上的径向柔影（夜间黑 / 日间蓝灰；0.78R→1.16R，0 / .55 / 1 三段）
        c.save();
        c.translate(cx, cy + 12f);
        c.scale(1f, Math.max(0.05f, cosT));
        p.setStyle(Paint.Style.FILL);
        int sh0 = col(alpha(0xFF000000, 0.64f), alpha(0xFF1B3154, 0.30f));
        int sh1 = col(alpha(0xFF000000, 0.52f), alpha(0xFF1B3154, 0.22f));
        p.setShader(new RadialGradient(0f, 0f, R * 1.16f,
                new int[]{sh0, sh0, sh1, 0x00000000},
                new float[]{0f, 0.6724f, 0.8526f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, R * 1.16f, p);
        p.setShader(null);
        c.restore();

        // 盘面几何（盘沿厚度 / 盘底 / 外环 / 刻度 / 基准标）在倾斜平面内绕盘心水平轴前倾 30°
        c.save();
        c.concat(tiltMatrix(cx, cy, COMPASS_TILT, COMPASS_PERSP));

        // 盘沿厚度：向下偏移侧壁圆柱（倾斜后底部露出月牙形侧沿）+ 底缘细高光
        float th = 7.2f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0f, cy + R * 0.4f, 0f, cy + R + th,
                col(N_COMPASS_WALL_TOP, D_COMPASS_WALL_TOP),
                col(N_COMPASS_WALL_BOT, D_COMPASS_WALL_BOT), Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy + th, R, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        p.setColor(col(alpha(N_COMPASS, 0.50f), alpha(D_COMPASS, 0.45f)));
        c.drawCircle(cx, cy + th, R - 0.72f, p);

        // 表盘底 + 高对比外环（主色→深色渐变）+ 内衬细环
        p.setStyle(Paint.Style.FILL);
        p.setColor(cDial);
        c.drawCircle(cx, cy, R, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeWidth(3.6f);
        p.setShader(new LinearGradient(cx - R, cy - R, cx + R, cy + R, cCompass, cCompassDeep, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R - 1.8f, p);
        p.setShader(null);
        p.setStrokeWidth(1.44f);
        p.setColor(alpha(cCompassDeep, 0.55f));
        c.drawCircle(cx, cy, R - 7.8f, p);

        // 刻度随航向整体旋转，使当前朝向始终对准正上方；主/中/次刻度分色
        for (int deg = 0; deg < 360; deg += 15) {
            boolean major = deg % 90 == 0, mid = deg % 45 == 0;
            float len = major ? 19.2f : mid ? 13.2f : 7.2f;
            p.setStrokeWidth(major ? 3.36f : mid ? 2.64f : 1.92f);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setColor(major ? cCompass : mid ? alpha(cCompass, 0.85f) : alpha(cCompassDeep, 0.85f));
            c.save();
            c.rotate(spin + deg, cx, cy);
            c.drawLine(cx, cy - R + 10.8f, cx, cy - R + 10.8f + len, p);
            c.restore();
        }
        p.setStrokeCap(Paint.Cap.BUTT);

        // 顶部固定基准标（移到盘内）：当前朝向永远指向它
        path.reset();
        path.moveTo(cx, cy - R + 10.8f);
        path.lineTo(cx - 10.8f, cy - R + 30f);
        path.lineTo(cx + 10.8f, cy - R + 30f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(hasH ? cCompass : cFaint);
        c.drawPath(path, p);
        c.restore();

        // 外圈方位字（不倾斜，仅按盘面投影定位，文字始终水平正放）；放大 20% 后 37px，略内收 lr=172.5
        String[] labels = {"北", "东", "南", "西"};
        float lr = 172.5f;
        for (int i = 0; i < 4; i++) {
            double a = Math.toRadians(spin + i * 90f);
            float dx = (float) (Math.sin(a) * lr), dy = -(float) (Math.cos(a) * lr);
            float s = tiltScaleAt(dy, COMPASS_TILT, COMPASS_PERSP);
            float lx = cx + dx * s, ly = cy + dy * cosT * s;
            text(c, labels[i], lx, ly + 12.4f, 37, i == 0 ? cCompassRed : cCompass, tfMed, Paint.Align.CENTER);
        }

        // 盘内四向度数（0/90/180/270，不带 ° 单位；不倾斜，随盘面投影定位）
        String[] degLabels = {"0", "90", "180", "270"};
        float dr = 96f;
        for (int i = 0; i < 4; i++) {
            double a = Math.toRadians(spin + i * 90f);
            float dx = (float) (Math.sin(a) * dr), dy = -(float) (Math.cos(a) * dr);
            float s = tiltScaleAt(dy, COMPASS_TILT, COMPASS_PERSP);
            float lx = cx + dx * s, ly = cy + dy * cosT * s;
            text(c, degLabels[i], lx, ly + 8.4f, 27, i == 0 ? cCompassRed : cCompass, tfMono, Paint.Align.CENTER);
        }

        // 中心当前角度（三位整数，不带 °）
        String hStr = hasH ? String.format(Locale.US, "%03d", Math.round(norm(animHeading)) % 360) : "--";
        text(c, hStr, cx, cy + 22.8f, 68.4f, hasH ? cCompassText : cFaint, tfMono, Paint.Align.CENTER);

        // ---------- 下半：GPS 分栏（顶线 y=500 与里程/天气下半部统一，底 692，高 192） ----------
        boolean hasFix = st.gpsHasFix;
        boolean hasLast = !Double.isNaN(st.lastLat) && !Double.isNaN(st.lastLon);
        boolean show = hasFix || hasLast;

        int cStroke = col(N_STROKE, D_STROKE);

        // 顶部分隔线
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(cStroke);
        c.drawLine(56, 500, 396, 500, p);
        p.setStyle(Paint.Style.FILL);

        // 顶行左侧：GPS 信号强度（5 根信号柱 + 「信号 xx dB」）
        String sig = "信号 --";
        if (hasGnss && st.gnssUsed > 0 && !Float.isNaN(st.gnssCn0)) {
            sig = String.format(Locale.US, "信号 %.0f dB", st.gnssCn0);
        }
        int barLevel = 0;
        if (hasGnss && st.gnssUsed > 0 && !Float.isNaN(st.gnssCn0)) {
            float cn = st.gnssCn0;
            barLevel = cn >= 40f ? 5 : cn >= 36f ? 4 : cn >= 32f ? 3 : cn >= 28f ? 2 : 1;
        }
        int barOn = barLevel <= 0 ? cFaint : barLevel <= 2 ? cAmber : cGreen;
        float barBase = 532f;
        for (int i = 0; i < 5; i++) {
            float bh = 7.5f + i * 3.6f;
            tmp.set(56 + i * 6.6f, barBase - bh, 56 + i * 6.6f + 4.2f, barBase);
            p.setStyle(Paint.Style.FILL);
            p.setColor(i < barLevel ? barOn : cStroke);
            c.drawRoundRect(tmp, 1.4f, 1.4f, p);
        }
        text(c, sig, 56 + 30.6f + 8f, barBase, 21.6f, cDim, tfMed, Paint.Align.LEFT);

        // 顶行右侧：定位状态（右对齐，超 164 等比缩小）
        String status;
        int sc;
        if (!st.gpsEnabled) {
            status = "GPS 已关闭";
            sc = cRed;
        } else if (hasFix) {
            status = st.accuracy > 0 ? String.format(Locale.US, "已定位 · ±%.0fm", st.accuracy) : "已定位";
            sc = cGreen;
        } else if (hasLast) {
            status = "上次位置 · 等待定位";
            sc = cAmber;
        } else {
            status = "等待定位…";
            sc = cAmber;
        }
        float stSize = fitSize(status, 164f, 21.6f, tfMed);
        float stW = measure(status, stSize, tfMed);
        text(c, status, 396, barBase, stSize, sc, tfMed, Paint.Align.RIGHT);
        p.setStyle(Paint.Style.FILL);
        p.setColor(sc);
        c.drawCircle(396 - stW - 11f, barBase - 5.5f, 4.5f, p);

        // 横线 y=638（随经纬度行上移 10px 同步上移，保持字顶约 10px 间距；去掉原竖线与「卫星 12/18」后，海拔单格占整行）
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        p.setColor(cStroke);
        c.drawLine(56, 638, 396, 638, p);
        p.setStyle(Paint.Style.FILL);

        // 中间行：海拔（标签 + 数值同行，单格整行，主数值 40.8）
        final float LBL = 21.6f, GAP = 6f, ROW_Y = 608f;
        double altV = hasFix ? st.alt : st.lastAlt;
        boolean hasAlt = show && !Double.isNaN(altV);
        String alt = hasAlt ? String.format(Locale.US, "%.1f m", altV) : "--";
        int altColor = hasFix ? cGpsAlt : hasLast ? cDim : cFaint;
        int vc = hasFix ? cGpsCoord : hasLast ? cDim : cFaint;
        float labW = measure("海拔", LBL, tfMed);
        float valSize = fitSize(alt, 340f - labW - GAP, 40.8f, tfMono);
        text(c, "海拔", 56, ROW_Y, LBL, cDim, tfMed, Paint.Align.LEFT);
        text(c, alt, 56 + labW + GAP, ROW_Y, valSize, altColor, tfMono, Paint.Align.LEFT);

        // 底部：经纬度同一行，加大到 31.5px（标签与数字间不留空格），基线 681→671 上移 10px
        double latV = hasFix ? st.lat : st.lastLat;
        double lonV = hasFix ? st.lon : st.lastLon;
        String coordStr;
        if (show) {
            String lat = String.format(Locale.US, "%s%.2f°", latV >= 0 ? "北纬" : "南纬", Math.abs(latV));
            String lon = String.format(Locale.US, "%s%.2f°", lonV >= 0 ? "东经" : "西经", Math.abs(lonV));
            coordStr = lat + " " + lon;
        } else {
            coordStr = "--";
        }
        text(c, coordStr, 56, 671, fitSize(coordStr, 340f, 31.5f, tfMono), vc, tfMono, Paint.Align.LEFT);
    }

    // ======================= 时钟卡（右列上） =======================

    private void drawClockCard(Canvas c, long now) {
        card(c, R_CLOCK, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        int cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cAccent = col(N_ACCENT, D_ACCENT);
        int cClock = col(N_CLOCK, D_CLOCK), cViolet = col(N_VIOLET, D_VIOLET), cLunar = col(N_LUNAR, D_LUNAR);

        text(c, "时间", 884, 150, 22, cAccent, tfMed, Paint.Align.LEFT);

        cal.setTimeInMillis(now);
        // 右上角显示 UTC 时间值（“UTC”+ 24 小时制 HH:mm:ss，00–23 无 AM/PM，与本地时间同秒刷新）
        // calUtc 时区已是 UTC，直接 setTimeInMillis(now)；HOUR_OF_DAY 恒为 24 小时制，不受系统 12/24 小时设置影响
        calUtc.setTimeInMillis(now);
        String utcStr = String.format(Locale.US, "%02d:%02d:%02d",
                calUtc.get(Calendar.HOUR_OF_DAY), calUtc.get(Calendar.MINUTE), calUtc.get(Calendar.SECOND));
        textRightSegs(c, 1224, 150, 15f, tfMono, new Seg("UTC ", cDim), new Seg(utcStr, cClock));
        // 时 / 分 / 秒三色（夜间冰蓝 / 紫 / 暖金；日间深蓝 / 紫 / 棕金），冒号次级灰；水平居中（卡片中心 x=1054），超宽等比缩
        // 常规字重（400）让笔画较粗体瘦约 30%
        textCenterSegs(c, 1054f, 222, 58f, 340f, tfMonoR,
                new Seg(String.format(Locale.US, "%02d", cal.get(Calendar.HOUR_OF_DAY)), cClock),
                new Seg(":", cDim),
                new Seg(String.format(Locale.US, "%02d", cal.get(Calendar.MINUTE)), cViolet),
                new Seg(":", cDim),
                new Seg(String.format(Locale.US, "%02d", cal.get(Calendar.SECOND)), cLunar));

        // 日期灰、星期紫、农历金（超宽自动等比缩字号）
        String datePart = String.format(Locale.US, "%04d-%02d-%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
        String week = WEEK[cal.get(Calendar.DAY_OF_WEEK) - 1];
        String lunar = Lunar.dayText(now);
        java.util.ArrayList<Seg> segs = new java.util.ArrayList<>();
        segs.add(new Seg(datePart, cDim));
        segs.add(new Seg("  ", cDim));
        segs.add(new Seg(week, cViolet));
        if (!lunar.isEmpty()) {
            segs.add(new Seg(" · ", cFaint));
            segs.add(new Seg(lunar, cLunar));
        }
        textSegs(c, 884, 270, 19f, 340f, tfMed, segs.toArray(new Seg[0]));
    }

    // ======================= 今日实况卡（右列下，时间模块下方） =======================

    private void drawWeatherCard(Canvas c, long now) {
        card(c, R_WEATHER, col(N_CARD, D_CARD), col(N_STROKE, D_STROKE));
        int cDim = col(N_DIM, D_DIM), cFaint = col(N_FAINT, D_FAINT);
        int cGreen = col(N_GREEN, D_GREEN), cAmber = col(N_AMBER, D_AMBER), cAccent = col(N_ACCENT, D_ACCENT);

        boolean ok = st.weatherOk && st.weatherTs > 0 && !Float.isNaN(st.weatherTemp);
        boolean hasPos = st.gpsHasFix || (!Double.isNaN(st.lastLat) && !Double.isNaN(st.lastLon));

        String place = st.weatherPlace == null ? "" : st.weatherPlace.trim();
        String wTitle = place.isEmpty() ? "天气实况" : place + " 天气实况";
        float wSize = fitSize(wTitle, 230f, 22f, tfMed);
        text(c, wTitle, 884, 358, wSize, cAccent, tfMed, Paint.Align.LEFT);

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

        // 天气图标（与主题同色系）
        drawWeatherIcon(c, 916f, 424f, ok ? st.weatherCode : -1,
                cAmber, cAccent, cDim, cFaint);

        // 天气现象（晴/多云…）放大并按类型着色；主温度数字 72px 按冷暖着色，
        // 单位 °C 缩为其 2/3；宽度不够时整体等比缩小避免与现象文字相撞
        String cond = ok ? WeatherTracker.codeName(st.weatherCode) : "无实况数据";
        float condSize = fitSize(cond, 140f, 34f, tfMed);
        float condW = measure(cond, condSize, tfMed);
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
        int tempColor = ok ? tempTone(st.weatherTemp) : cFaint;
        text(c, tempNum, 962, 452, tempSize, tempColor, tfLight, Paint.Align.LEFT);
        text(c, tempUnit, 962 + numW + 2f, 452, tempSize * unitRatio, tempColor, tfLight, Paint.Align.LEFT);

        text(c, cond, 1224, 428, condSize, ok ? condTone(st.weatherCode) : cFaint, tfMed, Paint.Align.RIGHT);
        // 体感：标签灰 + 数值按冷暖着色（右对齐分段）
        if (ok && !Float.isNaN(st.weatherFeels)) {
            textRightSegs(c, 1224, 458, 16f, tfMed,
                    new Seg("体感 ", cDim),
                    new Seg(String.format(Locale.US, "%d°C", Math.round(st.weatherFeels)), tempTone(st.weatherFeels)));
        } else {
            text(c, "体感 --", 1224, 458, 16, cDim, tfMed, Paint.Align.RIGHT);
        }

        // 分隔线（与里程/定位模块顶线统一 y=500）
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(col(N_STROKE, D_STROKE));
        c.drawLine(884, 500, 1224, 500, p);
        p.setStyle(Paint.Style.FILL);

        // 下半部分（500..692 高 192）：行距 52 均匀，整体再下移 20px：三行基线 568 / 620 / 672
        // 最高/最低：提示前缀 25 + 主数值 40.8 同行；左列 x=884 / 右列 x=1060 对齐，列宽 164
        boolean hasRange = ok && !Float.isNaN(st.weatherMax) && !Float.isNaN(st.weatherMin);
        String hiHint = "最高", loHint = "最低";
        String hiVal = hasRange ? String.format(Locale.US, "%d°C", Math.round(st.weatherMax)) : "--°C";
        String loVal = hasRange ? String.format(Locale.US, "%d°C", Math.round(st.weatherMin)) : "--°C";
        drawHintValue(c, hiHint, hiVal, 884, 568, cDim, hasRange ? col(N_TEMP_WARM, D_TEMP_WARM) : cFaint,
                false, 164f, 25f, 40.8f, 7f);
        drawHintValue(c, loHint, loVal, 1060, 568, cDim, hasRange ? col(N_TEMP_COLD, D_TEMP_COLD) : cFaint,
                false, 164f, 25f, 40.8f, 7f);

        // 四格：标签 21.6 + 数值 40.8 同行（风把方向并入标签「风 东北风」，数值只留「N 级」）
        boolean hasHum = ok && st.weatherHum >= 0;
        String hum = hasHum ? (st.weatherHum + "%") : "--";
        boolean hasWind = ok && !Float.isNaN(st.weatherWindDeg) && !Float.isNaN(st.weatherWindKmh);
        String windDir = hasWind ? WeatherTracker.windName(st.weatherWindDeg) : "";
        String windVal = hasWind ? (WeatherTracker.windLevel(st.weatherWindKmh) + " 级") : "--";
        boolean hasCloud = ok && st.weatherCloud >= 0;
        String cloud = hasCloud ? (st.weatherCloud + "%") : "--";
        boolean hasPop = ok && st.weatherPrecip >= 0;
        String popV = hasPop ? (st.weatherPrecip + "%") : "--";

        drawHintValue(c, "湿度", hum, 884, 620, cDim, hasHum ? col(N_WX_HUM, D_WX_HUM) : cFaint,
                true, 164f, 21.6f, 40.8f, 6f);
        drawHintValue(c, windDir.isEmpty() ? "风" : ("风 " + windDir), windVal, 1060, 620, cDim,
                hasWind ? col(N_WX_WIND, D_WX_WIND) : cFaint,
                false, 164f, 21.6f, 40.8f, 6f);
        drawHintValue(c, "云量", cloud, 884, 672, cDim, hasCloud ? col(N_WX_CLOUD, D_WX_CLOUD) : cFaint,
                true, 164f, 21.6f, 40.8f, 6f);
        drawHintValue(c, "降水概率", popV, 1060, 672, cDim, hasPop ? col(N_WX_PRECIP, D_WX_PRECIP) : cFaint,
                true, 164f, 21.6f, 40.8f, 6f);
    }

    /** 主温度按冷暖着色：冰蓝→冷蓝→青→暖金→橙→红 */
    private int tempTone(float t) {
        if (Float.isNaN(t)) return col(N_FAINT, D_FAINT);
        if (t < 0f) return col(N_TEMP_ICE, D_TEMP_ICE);
        if (t < 10f) return col(N_TEMP_COLD, D_TEMP_COLD);
        if (t < 20f) return col(N_TEMP_COOL, D_TEMP_COOL);
        if (t < 30f) return col(N_TEMP_WARM, D_TEMP_WARM);
        if (t < 35f) return col(N_TEMP_HOT, D_TEMP_HOT);
        return col(N_TEMP_RED, D_TEMP_RED);
    }

    /** 天气现象按类型着色：晴暖金、云蓝灰、雨蓝、雪冰青、雷暴紫 */
    private int condTone(int code) {
        if (code < 0) return col(N_FAINT, D_FAINT);
        if (code == 0 || code == 1) return col(N_COND_SUN, D_COND_SUN);
        if (code == 2 || code == 3 || code == 45 || code == 48) return col(N_COND_CLOUD, D_COND_CLOUD);
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return col(N_COND_SNOW, D_COND_SNOW);
        if (code >= 95) return col(N_COND_STORM, D_COND_STORM);
        return col(N_COND_RAIN, D_COND_RAIN);
    }

    /** 提示标签（小）+ 主数值（大）同行绘制；超出列宽时整体等比缩小 */
    private void drawHintValue(Canvas c, String hint, String value, float x, float y, int hc, int vc,
                               boolean monoV, float maxW, float hintSize, float valueSize, float gap) {
        float pS = hintSize, vS = valueSize, g = gap;
        boolean hasHint = hint != null && !hint.isEmpty();
        Typeface vf = monoV ? tfMono : tfMed;
        float pw = hasHint ? measure(hint, pS, tfMed) : 0f;
        float vw = measure(value, vS, vf);
        float total = pw + (hasHint ? g : 0f) + vw;
        if (maxW > 0f && total > maxW && total > 0f) {
            float k = maxW / total;
            pS *= k;
            vS *= k;
            g *= k;
            pw *= k;
            vw *= k;
        }
        if (hasHint) text(c, hint, x, y, pS, hc, tfMed, Paint.Align.LEFT);
        text(c, value, x + (hasHint ? pw + g : 0f), y, vS, vc, vf, Paint.Align.LEFT);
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

    /** 顶栏右上角车型图（透明 PNG）：日/夜亮度与车标一致，随昼夜平滑过渡；宽度自适应避让状态胶囊 */
    private void drawCar(Canvas c, float leftLimit) {
        if (carBmp == null) return;
        float bright = LOGO_BRIGHT_NIGHT + (LOGO_BRIGHT_DAY - LOGO_BRIGHT_NIGHT) * mode;
        if (Math.abs(bright - carShown) > 0.004f) {
            carShown = bright;
            carMat.setScale(bright, bright, bright, 1f);
            carPaint.setColorFilter(new ColorMatrixColorFilter(carMat));
        }
        float w = Math.min(CAR_WIDTH, Math.max(96f, CAR_RIGHT - leftLimit - CAR_GAP));
        float h = w * carBmp.getHeight() / carBmp.getWidth();
        tmp.set(CAR_RIGHT - w, CAR_CENTER_Y - h / 2f, CAR_RIGHT, CAR_CENTER_Y + h / 2f);
        c.drawBitmap(carBmp, null, tmp, carPaint);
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
        if (modeChipR > 0f) drawCar(c, modeChipR);
        else drawCar(c, 214f);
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
        text(c, "清零", cx, cy + 9f, 26, cText, tfMed, Paint.Align.CENTER);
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
        text(c, "!", icx, icy + 16f, 46, cAmber, tfMed, Paint.Align.CENTER);

        int hours = Math.max(1, st.breakReminderHours);
        text(c, "连续驾驶提醒", 640f, 310f, 24, cDim, tfMed, Paint.Align.CENTER);
        text(c, "已连续驾驶 " + hours + " 小时", 640f, 380f, 46, cText, tfMed, Paint.Align.CENTER);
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

    /** 语音测试用：在底部提示条显示识别/执行状态 */
    public void showVoiceBanner(String s, long durMs) {
        showBanner(s, durMs);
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
                    } else if (dx >= CAR_RIGHT - CAR_WIDTH - 4f && dx <= CAR_RIGHT
                            && dy >= CAR_CENTER_Y - 38f && dy <= CAR_CENTER_Y + 38f
                            && listener != null) {
                        // 右上角车型图：语音控制测试入口
                        listener.onVoiceTap();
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
