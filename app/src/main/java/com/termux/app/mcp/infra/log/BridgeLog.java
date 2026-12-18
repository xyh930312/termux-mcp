package com.termux.app.mcp.infra.log;
import android.content.Context;
import com.termux.app.mcp.infra.BridgePrefs;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 桥内唯一日志门面：主环、保底环、logcat、崩溃快照四路扇出。
 * 环形缓冲与异步 logcat 分别由 {@link LogRing}、{@link LogSink} 承载。
 */
public final class BridgeLog {

    public enum Level { DEBUG, INFO, WARN, ERROR }
    public enum Domain { TUNNEL, SERVER, BLE, SHELL, SESS, TOOL, WEB, UI, BOOT, EXTERNAL, SYS }

    public static final Level DEBUG = Level.DEBUG;
    public static final Level INFO = Level.INFO;
    public static final Level WARN = Level.WARN;
    public static final Level ERROR = Level.ERROR;

    public static final Domain TUNNEL = Domain.TUNNEL;
    public static final Domain SERVER = Domain.SERVER;
    public static final Domain BLE = Domain.BLE;
    public static final Domain SHELL = Domain.SHELL;
    public static final Domain SESS = Domain.SESS;
    public static final Domain TOOL = Domain.TOOL;
    public static final Domain WEB = Domain.WEB;
    public static final Domain UI = Domain.UI;
    public static final Domain BOOT = Domain.BOOT;
    public static final Domain EXTERNAL = Domain.EXTERNAL;
    public static final Domain SYS = Domain.SYS;

    private static volatile boolean verbose = false;
    private static final ThreadLocal<Call> CUR = new ThreadLocal<Call>();

    private static final class Call {
        String tool, session;
        Domain domain = TOOL;
        final StringBuilder raw = new StringBuilder();
        Map<String, String> kv = new LinkedHashMap<String, String>();
        boolean fail;
        int exit;
    }

    private BridgeLog() {}

    // ------------------------------------------------------------ 写入

    public static void add(Level level, String msg, String meta, long costMs) {
        log(LogSink.inferDomain(msg, meta), level, msg, meta, costMs, null);
    }
    public static void add(String msg) {
        log(LogSink.inferDomain(msg, null), LogSink.levelOf(msg), msg, null, -1, null);
    }
    public static void d(Domain domain, String msg) { log(domain, DEBUG, msg, null, -1, null); }
    public static void i(Domain domain, String msg) { log(domain, INFO, msg, null, -1, null); }
    public static void i(Domain domain, String msg, String meta) { log(domain, INFO, msg, meta, -1, null); }
    public static void w(Domain domain, String msg) { log(domain, WARN, msg, null, -1, null); }
    public static void w(Domain domain, String msg, Throwable t) { log(domain, WARN, msg, null, -1, LogSink.brief(t)); }
    public static void w(Domain domain, String msg, String meta, Throwable t) { log(domain, WARN, msg, meta, -1, LogSink.brief(t)); }
    public static void e(Domain domain, String msg) { log(domain, ERROR, msg, null, -1, null); }
    public static void e(Domain domain, String msg, Throwable t) { log(domain, ERROR, msg, null, -1, LogSink.brief(t)); }
    public static void e(Domain domain, String msg, String meta, Throwable t) { log(domain, ERROR, msg, meta, -1, LogSink.brief(t)); }

    public static void log(Domain domain, Level level, String msg,
                           String metaRaw, long costMs, String errText) {
        Map<String, String> kv = null;
        Call c = CUR.get();
        String tool = "", session = "";
        if (c != null) {
            tool = c.tool;
            session = LogSink.shortId(c.session);
            if (!c.kv.isEmpty()) kv = c.kv;
            if (!c.raw.toString().isEmpty()) {
                metaRaw = metaRaw == null || metaRaw.isEmpty()
                    ? c.raw.toString() : metaRaw + " · " + c.raw.toString();
            }
        }
        emit(domain, level, msg, kv, metaRaw, costMs, errText, tool, session);
    }

    private static void emit(Domain domain, Level level, String msg, Map<String, String> kv,
                             String metaRaw, long costMs, String errText,
                             String tool, String session) {
        if (level == DEBUG && !verbose) return;
        long now = System.currentTimeMillis();
        Entry e = LogRing.append(now, System.nanoTime() / 1_000_000L, LogSink.timeText(now),
            domain.name(), level.name(), LogSink.clip(msg, 4000), kv,
            LogSink.clip(metaRaw, 2000), costMs, LogSink.clip(errText, 4000), tool, session);
        LogSink.offer(e);
    }

    // ------------------------------------------------------------ 调用上下文

    public static void beginCall(String tool, String session) {
        Call c = new Call();
        c.tool = tool == null ? "?" : tool;
        c.session = session;
        CUR.set(c);
    }

    public static void detail(String text) {
        if (text == null || text.isEmpty()) return;
        Call c = CUR.get();
        if (c == null) { i(SYS, text); return; }
        if (c.raw.length() >= 240) {
            if (!c.raw.toString().endsWith("…")) c.raw.append('…');
            return;
        }
        if (c.raw.length() > 0) c.raw.append(" · ");
        c.raw.append(text);
    }

    public static void detail(String key, String value) {
        if (key == null || value == null) return;
        Call c = CUR.get();
        if (c == null) { i(SYS, key + "=" + value); return; }
        c.kv = new LinkedHashMap<String, String>(c.kv);
        c.kv.put(key, value);
    }

    public static void detailFail(String reason) {
        Call c = CUR.get();
        if (c == null) { w(SYS, reason == null ? "失败" : reason); return; }
        c.fail = true;
        if (reason != null && !reason.isEmpty()) {
            c.kv = new LinkedHashMap<String, String>(c.kv);
            c.kv.put("fail", reason);
        }
    }

    public static void exit(int code) {
        if (code == 0) return;
        Call c = CUR.get();
        if (c == null) return;
        c.exit = code;
        c.kv = new LinkedHashMap<String, String>(c.kv);
        c.kv.put("exit", String.valueOf(code));
    }

    public static void endCall(boolean ok, long durationMs) {
        Call c = CUR.get();
        CUR.remove();
        if (c == null) return;
        boolean fail = !ok || c.fail;
        String sess = LogSink.shortId(c.session);
        String title = "tool " + c.tool + " [" + sess + "] " + (fail ? "FAIL" : "ok");
        Map<String, String> kv = c.kv.isEmpty() ? null : c.kv;
        emit(TOOL, fail ? WARN : INFO, title, kv, c.raw.toString(), durationMs, null, c.tool, sess);
        StatsStore.bump(!fail);
    }

    // ------------------------------------------------------------ 读取

    public static Entry[] snapshot() { return LogRing.snapshot(); }
    public static String[][] rows() { return LogRing.rowsLast(Integer.MAX_VALUE); }
    public static String[][] rowsLast(int n) { return LogRing.rowsLast(n); }
    public static Entry[] snapshotSince(long sinceSeq) { return LogRing.snapshotSince(sinceSeq); }
    public static Entry[] reserved() { return LogRing.reserved(); }
    public static int count() { return LogRing.count(); }
    public static long dropped() { return LogSink.dropped(); }
    public static long lastSeq() { return LogRing.lastSeq(); }
    public static boolean verbose() { return verbose; }
    public static void initVerbose(boolean on) { verbose = on; }
    public static void setVerbose(Context c, boolean on) {
        verbose = on;
        if (c != null) BridgePrefs.setVerboseLogs(c, on);
        i(SYS, "DEBUG 日志 " + (on ? "已开启" : "已关闭") + "（关闭时 DEBUG 不入缓冲）");
    }
    public static void clear() { LogRing.clear(); }
    public static String join() { return LogRing.join(false, null); }
    public static String join(boolean onlyProblem, String domain) { return LogRing.join(onlyProblem, domain); }
    public static Level levelOf(String message) { return LogSink.levelOf(message); }
    public static Domain inferDomain(String message, String meta) { return LogSink.inferDomain(message, meta); }
}
