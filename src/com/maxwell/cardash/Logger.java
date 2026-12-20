package com.maxwell.cardash;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 轻量日志：logcat + 应用外部目录 dash.log（adb pull 即可取证，不依赖屏幕文字） */
public final class Logger {
    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static volatile File dir;

    private Logger() {}

    public static void init(android.content.Context ctx) {
        try {
            dir = ctx.getApplicationContext().getExternalFilesDir(null);
        } catch (Throwable ignored) {}
    }

    public static void log(final String tag, final String msg) {
        try {
            Log.i(Config.LOG_TAG, tag + " | " + msg);
        } catch (Throwable ignored) {}
        final File d = dir;
        if (d == null) return;
        final String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                + " | " + tag + " | " + msg + "\n";
        EX.execute(new Runnable() {
            @Override public void run() {
                try {
                    File f = new File(d, "dash.log");
                    if (f.length() > 2L * 1024L * 1024L) {
                        File old = new File(d, "dash.log.1");
                        if (old.exists()) old.delete();
                        f.renameTo(old);
                    }
                    FileOutputStream fo = new FileOutputStream(f, true);
                    try {
                        fo.write(line.getBytes("UTF-8"));
                    } finally {
                        fo.close();
                    }
                } catch (Throwable ignored) {}
            }
        });
    }
}
