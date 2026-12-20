package com.maxwell.cardash;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Address;
import android.location.Geocoder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 今日实况天气：Open-Meteo（免费、免 API key、HTTPS）。
 * 随 GPS 位置刷新（定位变化 > WEATHER_MOVE_KM 提前刷，否则 10 分钟一次），失败 60 秒重试；
 * 结果写入 DashState 并持久化，冷启动先显示缓存再后台更新。网络失败不影响其他功能。
 */
public final class WeatherTracker {

    private static final String API = "https://api.open-meteo.com/v1/forecast"
            + "?latitude=%.4f&longitude=%.4f"
            + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,"
            + "cloud_cover,wind_speed_10m,wind_direction_10m,is_day"
            + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max"
            + "&timezone=auto&forecast_days=1";
    /** 免费免 key 的反向地理编码（返回 locality / adminLevel 6 区县名） */
    private static final String GEO_API = "https://api-bdc.io/data/reverse-geocode-client"
            + "?latitude=%.4f&longitude=%.4f&localityLanguage=zh";
    private static final long PLACE_RETRY_MS = 5L * 60L * 1000L;

    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static volatile boolean inFlight = false;
    private static volatile long lastAttemptWall = 0;
    private static volatile long lastPlaceAttemptWall = 0;
    private static volatile double lastFetchLat = Double.NaN;
    private static volatile double lastFetchLon = Double.NaN;
    private static volatile double placeLat = Double.NaN;
    private static volatile double placeLon = Double.NaN;

    private static final String[] WIND_DIRS = {"北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"};

    private WeatherTracker() {}

    /** 服务启动时恢复缓存（跨重启保留，联网后再更新） */
    public static void restore(SharedPreferences prefs, DashState st) {
        if (prefs == null) return;
        try {
            long ts = prefs.getLong("wx_ts", 0L);
            if (ts <= 0) return;
            float temp = prefs.getFloat("wx_temp", Float.NaN);
            if (Float.isNaN(temp)) return;
            st.weatherTs = ts;
            st.weatherTemp = temp;
            st.weatherFeels = prefs.getFloat("wx_feels", temp);
            st.weatherHum = prefs.getInt("wx_hum", -1);
            st.weatherWindDeg = prefs.getFloat("wx_wdir", Float.NaN);
            st.weatherWindKmh = prefs.getFloat("wx_wspd", Float.NaN);
            st.weatherCloud = prefs.getInt("wx_cloud", -1);
            st.weatherPrecip = prefs.getInt("wx_pop", -1);
            st.weatherCode = prefs.getInt("wx_code", -1);
            st.weatherMax = prefs.getFloat("wx_max", Float.NaN);
            st.weatherMin = prefs.getFloat("wx_min", Float.NaN);
            st.weatherIsDay = prefs.getBoolean("wx_isday", true);
            st.weatherPlace = prefs.getString("wx_place", "");
            st.weatherOk = true;
            lastFetchLat = Double.longBitsToDouble(prefs.getLong("wx_lat_bits", Double.doubleToRawLongBits(Double.NaN)));
            lastFetchLon = Double.longBitsToDouble(prefs.getLong("wx_lon_bits", Double.doubleToRawLongBits(Double.NaN)));
            placeLat = Double.longBitsToDouble(prefs.getLong("wx_plat_bits", Double.doubleToRawLongBits(Double.NaN)));
            placeLon = Double.longBitsToDouble(prefs.getLong("wx_plon_bits", Double.doubleToRawLongBits(Double.NaN)));
        } catch (Throwable ignored) {}
    }

    /** 由 DashService 每 500ms 调用；满足条件才发请求（异步，不阻塞主线程） */
    public static void maybeRefresh(Context ctx, final SharedPreferences prefs, final DashState st, long nowWall) {
        if (inFlight) return;
        double lat = st.gpsHasFix && st.gpsTs > 0 && nowWall - st.gpsTs < 30L * 60L * 1000L ? st.lat : st.lastLat;
        double lon = st.gpsHasFix && st.gpsTs > 0 && nowWall - st.gpsTs < 30L * 60L * 1000L ? st.lon : st.lastLon;
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90.0 || Math.abs(lon) > 180.0) return;

        boolean moved = st.weatherOk && !Double.isNaN(lastFetchLat) && !Double.isNaN(lastFetchLon)
                && distanceKm(lastFetchLat, lastFetchLon, lat, lon) > Config.WEATHER_MOVE_KM;
        // 当前县/区名：空、或位置变动超过 WEATHER_MOVE_KM 时重新反查
        boolean needPlace = st.weatherPlace == null || st.weatherPlace.isEmpty()
                || Double.isNaN(placeLat) || Double.isNaN(placeLon)
                || distanceKm(placeLat, placeLon, lat, lon) > Config.WEATHER_MOVE_KM;
        boolean placeDue = needPlace && (lastPlaceAttemptWall == 0
                || nowWall - lastPlaceAttemptWall >= PLACE_RETRY_MS);
        long wait = (st.weatherOk && !placeDue) ? Config.WEATHER_REFRESH_MS : Config.WEATHER_RETRY_MS;
        if (lastAttemptWall != 0) {
            long gap = (moved || placeDue) ? 30000L : wait;
            if (nowWall - lastAttemptWall < gap) return;
        }
        lastAttemptWall = nowWall;
        inFlight = true;

        final double fLat = lat, fLon = lon;
        final boolean fetchPlace = needPlace;
        final Context app = ctx.getApplicationContext();
        EX.execute(new Runnable() {
            @Override public void run() {
                HttpURLConnection conn = null;
                try {
                    // 先反查当前县/区（geocoder 不可用则走 HTTP），失败不影响天气
                    if (fetchPlace) {
                        lastPlaceAttemptWall = System.currentTimeMillis();
                        try {
                            String district = geocodeDistrict(app, fLat, fLon);
                            if (district.isEmpty()) district = reverseGeocodeHttp(fLat, fLon);
                            if (!district.isEmpty()) {
                                st.weatherPlace = district;
                                placeLat = fLat;
                                placeLon = fLon;
                                if (prefs != null) {
                                    try {
                                        prefs.edit()
                                                .putString("wx_place", district)
                                                .putLong("wx_plat_bits", Double.doubleToRawLongBits(fLat))
                                                .putLong("wx_plon_bits", Double.doubleToRawLongBits(fLon))
                                                .apply();
                                    } catch (Throwable ignored) {}
                                }
                                Logger.log("wx", "place=" + district + " lat="
                                        + String.format(Locale.US, "%.4f", fLat) + " lon="
                                        + String.format(Locale.US, "%.4f", fLon));
                                DashState.notifyChanged();
                            } else {
                                Logger.log("wx", "place fail");
                            }
                        } catch (Throwable t) {
                            Logger.log("wx", "place err " + t);
                        }
                    }

                    URL url = new URL(String.format(Locale.US, API, fLat, fLon));
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(10000);
                    conn.setRequestProperty("User-Agent", "CarDash/1.0 (Android)");
                    conn.setRequestProperty("Accept", "application/json");
                    int rc = conn.getResponseCode();
                    if (rc != 200) throw new IllegalStateException("http=" + rc);
                    String body;
                    InputStream in = conn.getInputStream();
                    try {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] buf = new byte[2048];
                        int n;
                        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                        body = new String(bo.toByteArray(), "UTF-8");
                    } finally {
                        try { in.close(); } catch (Throwable ignored) {}
                    }

                    JSONObject root = new JSONObject(body);
                    JSONObject cur = root.getJSONObject("current");
                    float temp = (float) cur.getDouble("temperature_2m");
                    if (Float.isNaN(temp) || temp < -80f || temp > 60f) throw new IllegalStateException("bad temp=" + temp);
                    float feels = (float) cur.optDouble("apparent_temperature", temp);
                    int hum = cur.optInt("relative_humidity_2m", -1);
                    int wcode = cur.optInt("weather_code", -1);
                    int cloud = cur.optInt("cloud_cover", -1);
                    float wdir = (float) cur.optDouble("wind_direction_10m", Double.NaN);
                    float wspd = (float) cur.optDouble("wind_speed_10m", Double.NaN);
                    boolean isDay = cur.optInt("is_day", 1) == 1;

                    float max = Float.NaN, min = Float.NaN;
                    int pop = -1;
                    JSONObject daily = root.optJSONObject("daily");
                    if (daily != null) {
                        JSONArray aMax = daily.optJSONArray("temperature_2m_max");
                        if (aMax != null && aMax.length() > 0 && !aMax.isNull(0)) max = (float) aMax.getDouble(0);
                        JSONArray aMin = daily.optJSONArray("temperature_2m_min");
                        if (aMin != null && aMin.length() > 0 && !aMin.isNull(0)) min = (float) aMin.getDouble(0);
                        JSONArray aPop = daily.optJSONArray("precipitation_probability_max");
                        if (aPop != null && aPop.length() > 0 && !aPop.isNull(0)) pop = (int) Math.round(aPop.getDouble(0));
                    }

                    long now = System.currentTimeMillis();
                    st.weatherTemp = temp;
                    st.weatherFeels = feels;
                    st.weatherHum = hum;
                    st.weatherWindDeg = wdir;
                    st.weatherWindKmh = wspd;
                    st.weatherCloud = cloud;
                    st.weatherPrecip = pop;
                    st.weatherCode = wcode;
                    st.weatherMax = max;
                    st.weatherMin = min;
                    st.weatherIsDay = isDay;
                    st.weatherTs = now;
                    st.weatherOk = true;
                    lastFetchLat = fLat;
                    lastFetchLon = fLon;

                    if (prefs != null) {
                        try {
                            prefs.edit()
                                    .putLong("wx_ts", now)
                                    .putFloat("wx_temp", temp)
                                    .putFloat("wx_feels", feels)
                                    .putInt("wx_hum", hum)
                                    .putFloat("wx_wdir", wdir)
                                    .putFloat("wx_wspd", wspd)
                                    .putInt("wx_cloud", cloud)
                                    .putInt("wx_pop", pop)
                                    .putInt("wx_code", wcode)
                                    .putFloat("wx_max", max)
                                    .putFloat("wx_min", min)
                                    .putBoolean("wx_isday", isDay)
                                    .putLong("wx_lat_bits", Double.doubleToRawLongBits(fLat))
                                    .putLong("wx_lon_bits", Double.doubleToRawLongBits(fLon))
                                    .apply();
                        } catch (Throwable ignored) {}
                    }
                    Logger.log("wx", String.format(Locale.US,
                            "ok lat=%.2f lon=%.2f temp=%.1f feels=%.1f hum=%d code=%d wind=%.0f/%.1f cloud=%d pop=%d max=%.1f min=%.1f",
                            fLat, fLon, temp, feels, hum, wcode, wdir, wspd, cloud, pop, max, min));
                    DashState.notifyChanged();
                } catch (Throwable t) {
                    Logger.log("wx", "fail " + t + " (lat=" + String.format(Locale.US, "%.2f", fLat)
                            + " lon=" + String.format(Locale.US, "%.2f", fLon) + ")");
                } finally {
                    try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
                    inFlight = false;
                }
            }
        });
    }

    /** 区/县级地名：以 区 / 县 / 旗 结尾，排除省级自治区、特别行政区与街道乡镇 */
    private static boolean isCounty(String s) {
        if (s == null) return false;
        s = s.trim();
        if (s.isEmpty() || s.length() > 12) return false;
        if (s.endsWith("自治区") || s.endsWith("特别行政区")) return false;
        if (s.endsWith("街道") || s.endsWith("镇") || s.endsWith("乡")) return false;
        return s.endsWith("区") || s.endsWith("县") || s.endsWith("旗");
    }

    /** 系统 Geocoder（部分车机无服务，失败/无结果返回空串） */
    private static String geocodeDistrict(Context ctx, double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) return "";
            Geocoder g = new Geocoder(ctx, Locale.CHINA);
            List<Address> list = g.getFromLocation(lat, lon, 1);
            if (list == null || list.isEmpty()) return "";
            Address a = list.get(0);
            String[] cands = { a.getSubLocality(), a.getSubAdminArea(), a.getLocality() };
            for (String s : cands) {
                if (isCounty(s)) return s.trim();
            }
            for (String s : cands) {
                if (s != null && s.trim().endsWith("市")) return s.trim();
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /** BigDataCloud 免费反向地理编码（免 key，HTTPS） */
    private static String reverseGeocodeHttp(double lat, double lon) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(String.format(Locale.US, GEO_API, lat, lon));
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "CarDash/1.0 (Android)");
            conn.setRequestProperty("Accept", "application/json");
            if (conn.getResponseCode() != 200) return "";
            JSONObject root = new JSONObject(readBody(conn));
            JSONArray admin = null;
            JSONObject info = root.optJSONObject("localityInfo");
            if (info != null) admin = info.optJSONArray("administrative");
            if (admin != null) {
                for (int i = 0; i < admin.length(); i++) {
                    JSONObject o = admin.optJSONObject(i);
                    if (o == null) continue;
                    String name = o.optString("name", "").trim();
                    if (o.optInt("adminLevel", -1) == 6 && isCounty(name)) return name;
                }
            }
            String loc = root.optString("locality", "").trim();
            if (isCounty(loc)) return loc;
            if (admin != null) {
                for (int i = 0; i < admin.length(); i++) {
                    JSONObject o = admin.optJSONObject(i);
                    if (o == null) continue;
                    String name = o.optString("name", "").trim();
                    if (o.optInt("adminLevel", -1) >= 6 && isCounty(name)) return name;
                }
            }
            String city = root.optString("city", "").trim();
            if (!city.isEmpty()) return city;
            if (!loc.isEmpty() && loc.length() <= 8) return loc;
        } catch (Throwable ignored) {
        } finally {
            try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
        }
        return "";
    }

    private static String readBody(HttpURLConnection conn) throws Exception {
        InputStream in = conn.getInputStream();
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    private static float norm(float d) {
        d = d % 360f;
        if (d < 0) d += 360f;
        return d;
    }

    /** 风向名（来向）：北风 / 东北风 … */
    public static String windName(float deg) {
        int idx = ((int) Math.round(norm(deg) / 45f)) & 7;
        return WIND_DIRS[idx];
    }

    /** 蒲福风级 0..12（km/h → 级） */
    public static int windLevel(float kmh) {
        if (Float.isNaN(kmh) || kmh < 1f) return 0;
        double ms = kmh / 3.6;
        int b = (int) Math.round(Math.pow(ms / 0.836, 2.0 / 3.0));
        if (b < 0) b = 0;
        if (b > 12) b = 12;
        return b;
    }

    /** WMO weather code → 中文天气现象 */
    public static String codeName(int code) {
        switch (code) {
            case 0: return "晴";
            case 1: return "晴间多云";
            case 2: return "多云";
            case 3: return "阴";
            case 45: case 48: return "雾";
            case 51: case 53: case 55: return "毛毛雨";
            case 56: case 57: return "冻毛毛雨";
            case 61: return "小雨";
            case 63: return "中雨";
            case 65: return "大雨";
            case 66: case 67: return "冻雨";
            case 71: return "小雪";
            case 73: return "中雪";
            case 75: return "大雪";
            case 77: return "米雪";
            case 80: return "小阵雨";
            case 81: return "阵雨";
            case 82: return "强阵雨";
            case 85: return "小阵雪";
            case 86: return "大阵雪";
            case 95: return "雷阵雨";
            case 96: case 99: return "雷暴冰雹";
            default: return "未知";
        }
    }

    /** 图标类型：0 无数据 / 1 晴 / 2 晴间多云 / 3 阴云 / 4 雾 / 5 雨 / 6 雪 / 7 雷 */
    public static int iconType(int code) {
        if (code < 0) return 0;
        if (code == 0) return 1;
        if (code == 1 || code == 2) return 2;
        if (code == 3) return 3;
        if (code == 45 || code == 48) return 4;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return 6;
        if (code >= 95) return 7;
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return 5;
        return 3;
    }
}
