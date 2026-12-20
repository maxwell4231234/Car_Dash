package com.maxwell.cardash;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * 公历转农历（1900–2100，查表法，无外部依赖）。
 * 仅用于时钟卡日期后显示「农历月日」；超出范围返回空串，界面自动省略。
 */
final class Lunar {
    /** 1900–2100 年农历压缩表：低 4 位闰月月份（0 为无闰），0x10000 位闰月大小（1=30 天），
     *  0x8000..0x10 位当年 12 个农历月大小（1=30 天，0=29 天）。 */
    private static final int[] INFO = {
            0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
            0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
            0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
            0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
            0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
            0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
            0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
            0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
            0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570,
            0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0,
            0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
            0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930,
            0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530,
            0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
            0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0,
            0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0,
            0x0a2e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4,
            0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0,
            0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160,
            0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
            0x0d520
    };
    private static final String[] MONTHS = {"正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二"};
    private static final String[] TENS = {"初", "十", "廿"};

    private Lunar() {
    }

    /** 例：2026-12-19 → 「农历十一月十一」；闰月为「农历闰六月初一」 */
    static String dayText(long millis) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(millis);
        return dayText(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    static String dayText(int year, int month, int day) {
        if (year < 1900 || year > 2100) return "";
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Calendar base = Calendar.getInstance(utc);
        base.clear();
        base.set(1900, Calendar.JANUARY, 31);
        Calendar cur = Calendar.getInstance(utc);
        cur.clear();
        cur.set(year, month - 1, day);
        long offset = (cur.getTimeInMillis() - base.getTimeInMillis()) / 86400000L;
        if (offset < 0) return "";

        int ly = 1900;
        while (ly < 2100) {
            int yd = yearDays(ly);
            if (offset < yd) break;
            offset -= yd;
            ly++;
        }
        int leap = leapMonth(ly);
        int pos = 1;
        while (pos <= 13) {
            boolean isLeap = false;
            int rm;
            int ld;
            if (leap != 0 && pos == leap + 1) {
                isLeap = true;
                rm = leap;
                ld = leapDays(ly);
            } else {
                rm = (leap == 0 || pos <= leap) ? pos : pos - 1;
                ld = monthDays(ly, rm);
            }
            if (offset < ld) {
                int d = (int) offset + 1;
                return "农历" + (isLeap ? "闰" : "") + MONTHS[rm - 1] + "月" + dayName(d);
            }
            offset -= ld;
            pos++;
        }
        return "";
    }

    private static String dayName(int d) {
        if (d == 20) return "二十";
        if (d == 30) return "三十";
        int t = (d - 1) / 10;
        int o = (d - 1) % 10 + 1;
        return TENS[t] + (o == 10 ? "十" : "一二三四五六七八九".substring(o - 1, o));
    }

    private static int leapMonth(int y) {
        return INFO[y - 1900] & 0xf;
    }

    private static int leapDays(int y) {
        if (leapMonth(y) == 0) return 0;
        return (INFO[y - 1900] & 0x10000) != 0 ? 30 : 29;
    }

    private static int monthDays(int y, int m) {
        return ((INFO[y - 1900] >> (16 - m)) & 1) != 0 ? 30 : 29;
    }

    private static int yearDays(int y) {
        int sum = 348;
        for (int i = 0x8000; i > 0x8; i >>= 1) {
            if ((INFO[y - 1900] & i) != 0) sum++;
        }
        return sum + leapDays(y);
    }
}
