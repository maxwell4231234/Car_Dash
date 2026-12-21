package com.maxwell.cardash;

import java.util.Locale;

/**
 * 语音指令路由（纯文本解析，不依赖 Android，便于单元测试）。
 * 支持指令：
 *   日间模式 / 夜间模式 / 自动模式
 *   清零行程
 *   回桌面
 *   现在几点 / 今天天气 / 当前海拔
 * 允许前缀唤醒词「小6小6 / 小六小六」与常见口语说法，标点空格会被忽略。
 */
public final class VoiceRouter {

    public static final int ACT_NONE = 0;
    public static final int ACT_MODE_AUTO = 1;
    public static final int ACT_MODE_DAY = 2;
    public static final int ACT_MODE_NIGHT = 3;
    public static final int ACT_RESET_TRIP = 4;
    public static final int ACT_EXIT = 5;
    public static final int ACT_ASK_TIME = 6;
    public static final int ACT_ASK_WEATHER = 7;
    public static final int ACT_ASK_ALT = 8;

    private static final String[] WAKE_WORDS = {"小6小6", "小六小六", "小6小六", "小六小6"};

    private VoiceRouter() {}

    /** 去空白与标点、转小写，并剥离句首唤醒词 */
    public static String normalize(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        String trimmed = s.trim().toLowerCase(Locale.US);
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (Character.isWhitespace(ch)) continue;
            // 中英文标点忽略
            if (ch == ',' || ch == '.' || ch == '!' || ch == '?' || ch == ':' || ch == ';'
                    || ch == '\'' || ch == '"' || ch == '-' || ch == '_'
                    || ch == '，' || ch == '。' || ch == '！' || ch == '？' || ch == '、'
                    || ch == '：' || ch == '；' || ch == '“' || ch == '”' || ch == '‘' || ch == '’'
                    || ch == '~' || ch == '～' || ch == '…') continue;
            sb.append(ch);
        }
        String n = sb.toString();
        boolean stripped = true;
        while (stripped) {
            stripped = false;
            for (String w : WAKE_WORDS) {
                if (n.startsWith(w)) {
                    n = n.substring(w.length());
                    stripped = true;
                }
            }
        }
        return n;
    }

    public static int route(String text) {
        String n = normalize(text);
        if (n.isEmpty()) return ACT_NONE;

        // 退出 / 回桌面（放最前，避免「回桌面」其他误匹配）
        if (n.contains("回桌面") || n.contains("回到桌面") || n.contains("返回桌面")
                || n.contains("回主页") || n.contains("退出仪表") || n.contains("退出程序")
                || n.equals("退出") || n.contains("回主界面")) {
            return ACT_EXIT;
        }
        // 清零行程
        if (n.contains("清零") || n.contains("行程重置") || n.contains("重置行程")
                || (n.contains("清除") && (n.contains("行程") || n.contains("里程")))) {
            return ACT_RESET_TRIP;
        }
        // 天气
        if (n.contains("天气")) return ACT_ASK_WEATHER;
        // 海拔
        if (n.contains("海拔")) return ACT_ASK_ALT;
        // 时间
        if (n.contains("几点") || n.contains("时间") || n.contains("时刻")) return ACT_ASK_TIME;
        // 日夜模式
        if (n.contains("自动") && (n.contains("模式") || n.contains("日夜") || n.contains("切换"))) {
            return ACT_MODE_AUTO;
        }
        if (n.equals("自动") || n.contains("恢复自动") || n.contains("自动模式")) {
            return ACT_MODE_AUTO;
        }
        if (n.contains("日间") || n.contains("白天") || n.contains("白天模式")
                || n.contains("日模式") || n.contains("白天模式")) {
            return ACT_MODE_DAY;
        }
        if (n.contains("夜间") || n.contains("晚上") || n.contains("黑夜")
                || n.contains("夜晚") || n.contains("夜模式") || n.contains("暗色")) {
            return ACT_MODE_NIGHT;
        }
        return ACT_NONE;
    }
}
