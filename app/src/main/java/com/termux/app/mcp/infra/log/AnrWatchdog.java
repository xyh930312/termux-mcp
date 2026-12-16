package com.termux.app.mcp.infra.log;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 主线程卡死留证据。
 *
 * <p>ANR 不走 {@code UncaughtExceptionHandler}，进程被系统杀掉时
 * {@code mcp-crash.txt} 是空的——这类"闪一下就没了"以前完全无迹可查。
 *
 * <p>做法：每 5 秒向主线程 post 一个探针，5 秒内没跑完就认为卡住，
 * 立刻把主线程堆栈 + 最近 200 条日志写进 {@code anr-时间戳.txt}。
 * 60 秒冷却，避免持续卡死时把文件写爆。
 */
public final class AnrWatchdog {

    private static volatile boolean started;
    private static volatile long lastDump;
    private static Context app;

    private static final int KEEP = 3;

    private AnrWatchdog() {
    }

    public static void start(Context context) {
        if (started) return;
        started = true;
        app = context.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                final Handler main = new Handler(Looper.getMainLooper());
                while (true) {
                    final CountDownLatch latch = new CountDownLatch(1);
                    try {
                        main.post(new Runnable() {
                            @Override public void run() {
                                latch.countDown();
                            }
                        });
                    } catch (Throwable ignored) {
                        return;
                    }
                    boolean ok = false;
                    try {
                        ok = latch.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!ok) dump();
                    try {
                        Thread.sleep(3_000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "anr-watchdog");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void dump() {
        Context c = app;
        if (c == null) return;
        long now = System.currentTimeMillis();
        if (now - lastDump < 60_000L) return;
        lastDump = now;
        try {
            Thread main = Looper.getMainLooper().getThread();
            StringBuilder sb = new StringBuilder(8 * 1024);
            sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date(now))).append("  主线程 5 秒无响应（疑似 ANR）\n");
            sb.append("thread=").append(main.getName())
                .append(" state=").append(main.getState()).append('\n');
            for (StackTraceElement el : main.getStackTrace()) {
                sb.append("\tat ").append(el).append('\n');
            }
            Entry[] all = BridgeLog.snapshot();
            int from = Math.max(0, all.length - 200);
            sb.append("----- 卡住前最近 ").append(all.length - from).append(" 条日志 -----\n");
            for (int i = from; i < all.length; i++) {
                sb.append(all[i].line()).append('\n');
            }
            File dir = c.getFilesDir();
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new Date(now));
            File f = new File(dir, "anr-" + stamp + ".txt");
            FileOutputStream out = new FileOutputStream(f, false);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
            prune(dir);
        } catch (Throwable ignored) {
            // watchdog 自己绝不能成为新的崩溃源
        }
    }

    private static void prune(File dir) {
        File[] list = dir.listFiles((d, name) -> name.startsWith("anr-") && name.endsWith(".txt"));
        if (list == null || list.length <= KEEP) return;
        Arrays.sort(list, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (int i = 0; i < list.length - KEEP; i++) {
            try {
                list[i].delete();
            } catch (Throwable ignored) {
            }
        }
    }
}
