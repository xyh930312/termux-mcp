package com.termux.app.mcp.infra.log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;

/** 日志格式化与异步 logcat 通道：绝不阻塞请求线程。 */
final class LogSink {
    private LogSink() {}

    private static final ThreadLocal<SimpleDateFormat> TIME =
        new ThreadLocal<SimpleDateFormat>() {
            @Override protected SimpleDateFormat initialValue() {
                return new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
            }
        };
    private static final ArrayBlockingQueue<Entry> OUT = new ArrayBlockingQueue<Entry>(1024);
    private static final AtomicLong DROPPED = new AtomicLong(0);
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "bridge-log-io");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        }
    });
    static {
        IO.execute(new Runnable() {
            @Override public void run() {
                while (true) {
                    try {
                        toLogcat(OUT.take());
                    } catch (InterruptedException ie) {
                        return;
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    static String timeText(long ms) { return TIME.get().format(new Date(ms)); }
    static long dropped() { return DROPPED.get(); }
    static void offer(Entry e) { if (!OUT.offer(e)) DROPPED.incrementAndGet(); }

    static String clip(String s, int max) {
        if (s == null) return null;
        String one = s.replace('\r', ' ').replace('\n', ' ');
        if (one.length() <= max) return one;
        return one.substring(0, max) + "…";
    }

    static String brief(Throwable t) {
        if (t == null) return null;
        StringBuilder sb = new StringBuilder();
        sb.append(t.getClass().getSimpleName());
        if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 4; i++) {
            StackTraceElement el = st[i];
            if (el.getClassName().startsWith("com.termux")) {
                sb.append(" @").append(el.getMethodName()).append(':').append(el.getLineNumber());
                break;
            }
        }
        return sb.toString();
    }

    static String shortId(String session) {
        if (session == null || session.isEmpty()) return "-";
        return session.substring(0, Math.min(8, session.length()));
    }

    static BridgeLog.Level levelOf(String message) {
        if (message == null) return BridgeLog.INFO;
        if (message.contains("失败") || message.contains("错误") || message.contains("异常")
            || message.contains("429") || message.contains("超时")) return BridgeLog.WARN;
        return BridgeLog.INFO;
    }

    static BridgeLog.Domain inferDomain(String message, String meta) {
        String m = message == null ? "" : message;
        String x = meta == null ? "" : meta;
        if (m.startsWith("tool ") || x.startsWith("tool ") || "TOOL".equals(x)) return BridgeLog.TOOL;
        if (m.contains("cloudflared") || "quic".equals(x)) return BridgeLog.TUNNEL;
        if (m.startsWith("[系统]") || m.contains("监听") || m.contains("隧道")) return BridgeLog.SERVER;
        if (m.contains("会话") || m.contains("session")) return BridgeLog.SHELL;
        if (m.contains("bluetooth") || m.contains("BLE") || m.contains("GATT")) return BridgeLog.BLE;
        return BridgeLog.SYS;
    }

    private static void toLogcat(Entry e) {
        try {
            int pri = e.level.equals(BridgeLog.ERROR.name()) ? android.util.Log.ERROR
                : e.level.equals(BridgeLog.WARN.name()) ? android.util.Log.WARN
                : e.level.equals(BridgeLog.DEBUG.name()) ? android.util.Log.DEBUG
                : android.util.Log.INFO;
            String tag = e.domain == null || e.domain.isEmpty() || e.domain.equals(BridgeLog.SYS.name())
                ? "McpBridge" : "McpBridge." + e.domain;
            String detail = e.detailText();
            android.util.Log.println(pri, tag, e.msg
                + (detail.isEmpty() ? "" : " · " + detail)
                + (e.costMs >= 0 ? " (" + e.costMs + "ms)" : "")
                + (e.errText.isEmpty() ? "" : " ! " + e.errText));
        } catch (Throwable ignored) {
        }
    }
}
