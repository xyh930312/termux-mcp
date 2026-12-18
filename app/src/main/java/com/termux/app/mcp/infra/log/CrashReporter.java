package com.termux.app.mcp.infra.log;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

/**
 * 闪退留证据：未捕获异常写一份到 files/crash-时间戳.txt，同时保留一份 mcp-crash.txt 供界面读取。
 *
 * <p>三处改动，都是为了"出事之后能回答为什么"：
 * <ol>
 *   <li>以前是覆盖写，连续崩两次只剩最后一次；现在按时间戳分文件，保留最近 5 份。</li>
 *   <li>以前只有堆栈；现在带上版本号、pid、可用内存、<b>崩溃前最近 200 条日志</b>——
 *       否则进程一死，环形缓冲里的现场全没了。</li>
 *   <li>文件头有版本/pid/内存，能区分"闪退"和"被系统杀掉后重启"。</li>
 * </ol>
 */
public final class CrashReporter {

    private static final int KEEP = 5;
    private static final int TAIL_LOGS = 200;

    private CrashReporter() {
    }

    public static void install(final Context app) {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    write(app, t, e);
                } catch (Throwable ignored) {
                    // 写崩溃文件本身失败也不能挡住系统默认处理
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    private static void write(Context app, Thread t, Throwable e) {
        StringBuilder sb = new StringBuilder(16 * 1024);
        sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .format(new Date())).append("  ");
        sb.append("v").append(versionCode(app)).append("  ");
        sb.append("pid=").append(android.os.Process.myPid()).append("  ");
        sb.append(memText(app)).append('\n');
        sb.append("thread=").append(t.getName()).append('\n');

        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        e.printStackTrace(pw);
        pw.flush();
        sb.append(sw);

        Entry[] all = BridgeLog.snapshot();
        int from = Math.max(0, all.length - TAIL_LOGS);
        sb.append("----- 崩溃前最近 ").append(all.length - from).append(" 条日志 -----\n");
        for (int i = from; i < all.length; i++) {
            sb.append(all[i].line()).append('\n');
        }

        File dir = app.getFilesDir();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String body = sb.toString();
        writeFile(new File(dir, "crash-" + stamp + ".txt"), body);
        writeFile(new File(dir, "mcp-crash.txt"), body);
        prune(dir);
    }

    /** 只留最近 KEEP 份，文件名本身就是 yyyyMMdd-HHmmss，按名字排序即按时间排序。 */
    private static void prune(File dir) {
        File[] list = dir.listFiles((d, name) -> name.startsWith("crash-") && name.endsWith(".txt"));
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

    private static void writeFile(File f, String body) {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f, false);
            out.write(body.getBytes("UTF-8"));
        } catch (Throwable ignored) {
        } finally {
            try {
                if (out != null) out.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String versionCode(Context app) {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return String.valueOf(pi.versionCode);
        } catch (Throwable e) {
            return "?";
        }
    }

    private static String memText(Context app) {
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return "mem=?";
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return "mem=" + (mi.availMem / 1024 / 1024) + "MB可用/"
                + (mi.totalMem / 1024 / 1024) + "MB总"
                + (mi.lowMemory ? " LOW" : "");
        } catch (Throwable e) {
            return "mem=?";
        }
    }

    /** 最近一次崩溃内容，界面展示用。 */
    public static String read(Context c) {
        try {
            File f = new File(c.getFilesDir(), "mcp-crash.txt");
            if (!f.exists()) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            String s = bos.toString("UTF-8").trim();
            return s.isEmpty() ? null : s;
        } catch (Throwable e) {
            return null;
        }
    }

    public static void clear(Context c) {
        try {
            new File(c.getFilesDir(), "mcp-crash.txt").delete();
            File[] list = c.getFilesDir()
                .listFiles((d, name) -> name.startsWith("crash-") && name.endsWith(".txt"));
            if (list != null) for (File f : list) f.delete();
        } catch (Throwable ignored) {
        }
    }
}
