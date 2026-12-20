package com.maxwell.cardash;

import java.util.Calendar;

/**
 * 用 NOAA 简化天文公式计算本地当天日出 / 日落（本地时区毫秒时间戳），用于日/夜模式自动切换。
 * 无位置或极昼/极夜时退回本地 06:00–18:00。
 */
public final class SunCalc {
    private SunCalc() {}

    /** 返回 [日出, 日落] 的本地毫秒时间戳 */
    public static long[] sunTimes(double lat, double lon, long now) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 89.0) return fallback(now);

        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        int dayOfYear = cal.get(Calendar.DAY_OF_YEAR);
        boolean leap = (cal.get(Calendar.YEAR) % 4 == 0 && cal.get(Calendar.YEAR) % 100 != 0)
                || cal.get(Calendar.YEAR) % 400 == 0;
        int daysInYear = leap ? 366 : 365;

        // 以本地当天为基准的分数年，够日出日落用（误差约 1 分钟）
        double gamma = 2.0 * Math.PI / daysInYear * (dayOfYear - 1);
        double eqTime = 229.18 * (0.000075 + 0.001868 * Math.cos(gamma)
                - 0.032077 * Math.sin(gamma) - 0.014615 * Math.cos(2 * gamma)
                - 0.040849 * Math.sin(2 * gamma));
        double decl = 0.006918 - 0.399912 * Math.cos(gamma) + 0.070257 * Math.sin(gamma)
                - 0.006758 * Math.cos(2 * gamma) + 0.000907 * Math.sin(2 * gamma)
                - 0.002697 * Math.cos(3 * gamma) + 0.00148 * Math.sin(3 * gamma);

        double latR = Math.toRadians(lat);
        double cosHa = (Math.cos(Math.toRadians(90.833))
                / (Math.cos(latR) * Math.cos(decl))) - Math.tan(latR) * Math.tan(decl);
        if (cosHa > 1.0 || cosHa < -1.0) return fallback(now);   // 极夜 / 极昼
        double ha = Math.toDegrees(Math.acos(cosHa));

        // 分钟（UTC 时角基准，经度东正）：720 - 4*(lon±ha) - eqTime
        double srMinUtc = 720.0 - 4.0 * (lon + ha) - eqTime;
        double ssMinUtc = 720.0 - 4.0 * (lon - ha) - eqTime;

        Calendar mid = Calendar.getInstance();
        mid.setTimeInMillis(now);
        mid.set(Calendar.HOUR_OF_DAY, 0);
        mid.set(Calendar.MINUTE, 0);
        mid.set(Calendar.SECOND, 0);
        mid.set(Calendar.MILLISECOND, 0);
        long localMidnight = mid.getTimeInMillis();
        int offsetMs = mid.get(Calendar.ZONE_OFFSET) + mid.get(Calendar.DST_OFFSET);

        long sr = localMidnight + offsetMs + (long) (srMinUtc * 60000.0);
        long ss = localMidnight + offsetMs + (long) (ssMinUtc * 60000.0);
        return new long[]{sr, ss};
    }

    public static boolean isDay(double lat, double lon, long now) {
        long[] t = sunTimes(lat, lon, now);
        return now >= t[0] && now < t[1];
    }

    private static long[] fallback(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 6);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long sr = c.getTimeInMillis();
        c.set(Calendar.HOUR_OF_DAY, 18);
        long ss = c.getTimeInMillis();
        return new long[]{sr, ss};
    }
}
