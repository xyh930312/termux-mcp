package com.termux.app.mcp.infra.log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 系统侧日志：读 logcat 里<b>本进程</b>的输出。
 *
 * <p>桥自己写的日志走 {@link BridgeLog}，但很多问题不经过桥：WebView 渲染进程崩溃、
 * 第三方库的 WARN、Runtime 的 OOM/StrictMode、Activity 生命周期异常——这些只在 logcat 里。</p>
 *
 * <p><b>没有 adb 时这里必然为空</b>：{@code READ_LOGS} 是 signature 权限，普通 APK 拿不到；
 * Termux 的 uid 是 {@code untrusted_app}，连自己进程的 logd socket 都被 SELinux 拒。
 * 所以 UI 先 {@link #probeAdb(Runnable)} 探一次，不可用就把入口标成"未启用"，
 * 而不是让人点进去看见一片空白。</p>
 *
 * <p>{@link #tail} 会起进程，<b>不能</b>在主线程循环里调；UI 只读
 * {@link #refreshAsync()} 维护的 {@link #cached()} 快照。</p>
 */
public final class SysLog {

    private static final String TERMUX_BIN = "/data/data/com.termux/files/usr/bin";
    private static final String BIN = "/system/bin/logcat";
    /** threadtime 行里 tag 字段就是桥自己扇出的那批，如 "McpBridge.TOOL"。 */
    private static final java.util.regex.Pattern BRIDGE_TAG = java.util.regex.Pattern.compile(
        "^\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+\\s+\\d+\\s+\\d+\\s+[VDIWEFA]\\s+McpBridge");

    /** adb 探测结果：null = 还没探过。 */
    private static volatile Boolean adbKnown;
    private static volatile boolean probing;

    /** UI 用的 logcat 快照，由后台线程维护。 */
    private static volatile List<String> cache = Collections.emptyList();
    private static volatile long cacheAt;
    private static volatile boolean refreshing;

    private SysLog() {
    }

    // ---------------------------------------------------------------- 探测

    /** 上次探测结果：null = 还没探过。 */
    public static Boolean adbKnown() {
        return adbKnown;
    }

    /** 清掉探测结果，下次 {@link #probeAdb} 会重新起进程。连上无线调试后不用重启应用。 */
    public static void resetProbe() {
        adbKnown = null;
        probing = false;
    }

    /**
     * 后台探一次 adb 是否可用，绝不阻塞调用线程。{@code done} 在<b>工作线程</b>上执行，
     * 要动 UI 请自行 post。已探过则 {@code done} 立即执行，不再起进程。
     */
    /** 探测期间进来的回调先排队，探完统一执行 —— 以前直接 return，第二个调用方的回调永远等不到。 */
    private static final java.util.List<Runnable> PENDING_DONE = new java.util.ArrayList<>();

    public static void probeAdb(final Runnable done) {
        if (adbKnown != null) {
            if (done != null) done.run();
            return;
        }
        synchronized (PENDING_DONE) {
            if (probing) {
                if (done != null) PENDING_DONE.add(done);
                return;
            }
            probing = true;
            if (done != null) PENDING_DONE.add(done);
        }
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    adbKnown = adbReady();
                } catch (Throwable t2) {
                    adbKnown = Boolean.FALSE;
                } finally {
                    probing = false;
                }
                java.util.List<Runnable> run;
                synchronized (PENDING_DONE) {
                    run = new java.util.ArrayList<Runnable>(PENDING_DONE);
                    PENDING_DONE.clear();
                }
                for (Runnable r : run) {
                    try {
                        r.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "syslog-probe");
        t.setDaemon(true);
        t.start();
    }

    /** adb 是否可用：轻量探测，带硬超时，绝不会挂住调用方。 */
    public static boolean adbReady() {
        Process p = null;
        java.io.InputStream in = null;
        Thread guard = null;
        try {
            p = new ProcessBuilder(TERMUX_BIN + "/sh", "-c",
                "PATH=" + TERMUX_BIN + ":$PATH; adb -s 127.0.0.1:5555 shell true 2>&1")
                .redirectErrorStream(true).start();
            final Process fp = p;
            guard = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        Thread.sleep(2500L);
                        fp.destroy();
                    } catch (Throwable ignored) {
                    }
                }
            }, "syslog-probe-guard");
            guard.setDaemon(true);
            guard.start();
            in = p.getInputStream();
            byte[] buf = new byte[256];
            int n = in.read(buf);
            p.waitFor();
            String s = n > 0 ? new String(buf, 0, n).trim() : "";
            if (s.contains("not found") || s.contains("No such file")
                || s.contains("device offline") || s.contains("device not found")) return false;
            return !s.contains("error");
        } catch (Throwable t) {
            return false;
        } finally {
            if (guard != null) guard.interrupt();
            if (in != null) try {
                in.close();
            } catch (Throwable ignored) {
            }
            if (p != null) try {
                p.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- 快照

    /** 最近一次刷新到的行（可能为空）。 */
    public static List<String> cached() {
        return cache;
    }

    /** 是否成功刷过至少一次；false 时 UI 应显示"读取中"而不是"没有日志"。 */
    public static boolean cacheReady() {
        return cacheAt > 0L;
    }

    /** 最近一次源刷新时刻；UI 用它做解析结果缓存的失效判断。 */
    public static long cacheAt() {
        return cacheAt;
    }

    /** 后台刷新快照，最短间隔 2 秒；并发调用会合并。主线程可以放心调。 */
    public static void refreshAsync() {
        if (refreshing) return;
        long now = System.currentTimeMillis();
        if (cacheAt > 0L && now - cacheAt < 2000L) return;
        refreshing = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    List<String> out = SysLog.run(null, 500, null);
                    if (out.isEmpty()) out = SysLog.runAdb(500, null);
                    cache = out == null ? Collections.<String>emptyList() : out;
                } catch (Throwable ignored) {
                } finally {
                    cacheAt = System.currentTimeMillis();
                    refreshing = false;
                }
            }
        }, "syslog-tail");
        t.setDaemon(true);
        t.start();
    }

    // ---------------------------------------------------------------- 同步读

    /** 最近 {@code lines} 行，可选关键字过滤。失败返回空列表，绝不抛。 */
    public static List<String> tail(int lines, String grep) {
        List<String> out = run(null, lines, grep);
        // app 身份在 Android 10+ 上被 SELinux 挡住 logd，完全读不到；退回 adb（无线调试在线时可用）
        if (out.isEmpty()) out = runAdb(lines, grep);
        return out;
    }

    /** 复制 / 导出用：整体文本。 */
    public static String text(int lines, String grep) {
        StringBuilder sb = new StringBuilder();
        for (String s : tail(lines, grep)) sb.append(s).append('\n');
        return sb.toString();
    }

    /** adb 通道：Termux 自带 adb，连上 127.0.0.1:5555 才能读到系统日志。 */
    private static List<String> runAdb(int lines, String grep) {
        // 原来用 --pid $(pidof com.termux)，但 pidof 在这个环境里返回空，展开后 logcat 直接报参数错误，
        // 整条 adb 兜底通道一直是空的。adb shell 身份本来就能读全量，不加过滤更稳。
        String script = "PATH=" + TERMUX_BIN + ":$PATH; "
            + "adb -s 127.0.0.1:5555 shell \"logcat -d -v threadtime -t "
            + Math.max(1, Math.min(lines, 3000)) + "\" 2>&1";
        List<String> raw = run(new String[]{TERMUX_BIN + "/sh", "-c", script}, lines, grep);
        List<String> out = new ArrayList<String>();
        for (String l : raw) {
            // 去掉 adb 的连接错误行，只留真正的时间戳行
            if (l.matches("\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+.*")) out.add(l);
        }
        return out;
    }

    private static List<String> run(String[] wrap, int lines, String grep) {
        // 判定必须看"过滤前"的行数：带搜索词时，错误行会被 grep 滤掉，
        // out.size() 变成 0，回退就永远不触发，页面表现成"没有日志"
        int[] rawCount = new int[1];
        List<String> out = runOnce(wrap, lines, grep, true, rawCount);
        // 老机型 logcat 不认 --uid：退回不带过滤（系统本身已限制只能读本 uid）
        if (wrap == null && rawCount[0] <= 1) {
            String first = out.isEmpty() ? "" : out.get(0).toLowerCase(java.util.Locale.ROOT);
            if (out.isEmpty() || first.contains("option") || first.contains("unrecognized")) {
                out = runOnce(null, lines, grep, false, new int[1]);
            }
        }
        return out;
    }

    private static List<String> runOnce(String[] wrap, int lines, String grep, boolean withUid) {
        return runOnce(wrap, lines, grep, withUid, new int[1]);
    }

    private static List<String> runOnce(String[] wrap, int lines, String grep, boolean withUid,
                                        int[] rawCount) {
        List<String> out = new ArrayList<String>();
        Process p = null;
        BufferedReader r = null;
        try {
            List<String> cmd = new ArrayList<String>();
            if (wrap != null) {
                for (String one : wrap) cmd.add(one);
            } else {
                cmd.add(BIN);
                cmd.add("-d");
                cmd.add("-v");
                cmd.add("threadtime");
                cmd.add("-t");
                cmd.add(String.valueOf(Math.max(1, Math.min(lines, 3000))));
                // 按 <b>uid</b> 而不是 pid：Android 允许应用读自己 uid 的日志，不需要 READ_LOGS。
                // 以前这里写的是 --pid 本进程，直接结果就是"系统"页永远接近空白——
                // 而同一 uid 里 bash、cloudflared、adb 的日志才是隧道出问题时最该看的东西。
                if (withUid) {
                    cmd.add("--uid");
                    cmd.add(String.valueOf(android.os.Process.myUid()));
                }
            }
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
            // 桥日志本来是往 logcat 里扇出一份做镜像的，系统页再把它读回来就是自己抄自己：
            // 一屏几百行 McpBridge.* 会把真正该看的 avc denied / 隧道报错顶没。
            // 只有当用户主动搜 "McpBridge" 时才放行。
            boolean skipBridge = grep == null || !grep.toLowerCase(java.util.Locale.ROOT).contains("mcpbridge");
            String line;
            while ((line = r.readLine()) != null) {
                rawCount[0]++;
                // logcat -d 会打 "--------- beginning of main/system/crash" 这种缓冲区分隔行，
                // 它不是日志，进列表就是一条没有时间、没有级别的垃圾条目
                if (line.startsWith("--------- beginning of")) continue;
                if (skipBridge && BRIDGE_TAG.matcher(line).find()) continue;
                if (grep != null && !grep.isEmpty()) {
                    if (!line.toLowerCase().contains(grep.toLowerCase())) continue;
                }
                out.add(line);
            }
            p.waitFor();
        } catch (Throwable ignored) {
        } finally {
            try {
                if (r != null) r.close();
            } catch (Throwable ignored) {
            }
            try {
                if (p != null) p.destroy();
            } catch (Throwable ignored) {
            }
        }
        return out;
    }
}
