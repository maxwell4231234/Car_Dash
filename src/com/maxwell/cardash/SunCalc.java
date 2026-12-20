package com.maxwell.cardash;

import java.util.Calendar;

/**
 * 用简化天文公式计算当天日出 / 日落（本地时区毫秒时间戳），用于日/夜模式自动切换。
 * 无位置或极昼/极夜时退回本地 06:00–18:00。
 */
public final class SunCalc {
    private SunCalc() {}

    /** 返回 [日出, 日落] 的本地毫秒时间戳 */
    public static long[] sunTimes(double lat, double lon, long now) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 89.0) return fallback(now);
        double jd = now / 86400000.0 + 2440587.5;
        double n = jd - 2451545.0 + 0.0008;
        double jStar = n - lon / 360.0;
        double M = norm360(357.5291 + 0.98560028 * jStar);
        double Mr = Math.toRadians(M);
        double C = 1.9148 * Math.sin(Mr) + 0.0200 * Math.sin(2 * Mr) + 0.0003 * Math.sin(3 * Mr);
        double lambda = norm360(M + C + 180.0 + 102.9372);
        double lr = Math.toRadians(lambda);
        double jTransit = 2451545.0 + jStar + 0.0053 * Math.sin(Mr) - 0.0069 * Math.sin(2 * lr);
        double sinDec = Math.sin(lr) * Math.sin(Math.toRadians(23.44));
        double cosDec = Math.cos(Math.asin(sinDec));
        double latR = Math.toRadians(lat);
        double cosW = (Math.sin(Math.toRadians(-0.833)) - Math.sin(latR) * sinDec) / (Math.cos(latR) * cosDec);
        if (cosW > 1.0 || cosW < -1.0) return fallback(now);
        double w = Math.toDegrees(Math.acos(cosW));
        long sr = (long) ((jTransit - w / 360.0 - 2440587.5) * 86400000.0);
        long ss = (long) ((jTransit + w / 360.0 - 2440587.5) * 86400000.0);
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

    private static double norm360(double d) {
        d = d % 360.0;
        if (d < 0) d += 360.0;
        return d;
    }
}
