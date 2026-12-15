package com.termux.app.mcp;

import android.content.Context;

import com.termux.shared.mcp.HttpMcpServer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.SecureRandom;
import java.util.List;

/** MCP 服务端进程内的门面：token、端口、启动停止、给界面读的状态。 */
public final class TermuxMcpServer {

    private static final String DIR = TermuxEnv.HOME + "/.termux-mcp";
    private static final String TOKEN_FILE = DIR + "/token";

    private static HttpMcpServer server;
    private static String token = "";
    private static String lastError = "";
    private static long startedAtMs;

    private TermuxMcpServer() {}

    public static synchronized boolean isRunning() {
        return server != null && server.isRunning();
    }

    public static long getStartedAt() {
        return startedAtMs;
    }

    public static int getRequestCount() {
        return server == null ? 0 : server.getRequests();
    }

    public static synchronized String readToken(Context context) {
        if (!token.isEmpty()) return token;
        token = loadOrCreateToken();
        return token;
    }

    public static synchronized void start(Context context) {
        if (isRunning()) return;
        if (!McpPrefs.isEnabled(context)) {
            BridgeLog.i(BridgeLog.SERVER, "MCP 端点已关闭，不启动");
            return;
        }

        readToken(context); // 确保静态 token 与界面显示、服务端使用的一致
        markAlive(context);
        BridgeLog.i(BridgeLog.BOOT, "启动 pid=" + android.os.Process.myPid()
            + " · v" + versionCode(context));
        int port = McpPrefs.getPort(context);
        boolean lan = McpPrefs.allowLan(context);
        String bind = lan ? "0.0.0.0" : "127.0.0.1";

        List<String> roots = TermuxToolHost.defaultRoots();

        TermuxToolHost host = new TermuxToolHost(
            context, 60_000L, 600_000L, McpPrefs.allowDangerous(context), roots);

        HttpMcpServer candidate = new HttpMcpServer(bind, port, token, host,
            new HttpMcpServer.Log() {
                @Override public void log(String level, String message) {
                    // 以前这里走 BridgeLog.add("[系统] " + message)，把上游的 level 丢掉、
                    // 再靠中文关键词猜等级，导致 "conn failed" 这种错误被标成 INFO。
                    BridgeLog.log(BridgeLog.SERVER, mapLevel(level), message, null, -1, null);
                }
                @Override public void callBegin(String tool, String session) {
                    BridgeLog.beginCall(tool, session);
                }
                @Override public void callEnd(boolean ok, long costMs) {
                    BridgeLog.endCall(ok, costMs);
                }
            });

        try {
            candidate.start();
            server = candidate;
            startedAtMs = System.currentTimeMillis();
            lastError = "";
            BridgeLog.i(BridgeLog.SERVER, "监听成功 " + bind + ":" + port
                + " · token 长度 " + token.length());
        } catch (Throwable e) {
            lastError = "监听失败: " + e.getMessage();
            BridgeLog.e(BridgeLog.SERVER, lastError, e);
            return;
        }

        McpTunnel.ensureStarted(context);
    }

    public static synchronized void stop(Context context) {
        if (server != null) {
            server.stop();
            server = null;
        }
        McpTunnel.stop();
        McpShell.killAll();
        BridgeLog.i(BridgeLog.SERVER, "MCP 已停止");
        clearAlive(context);
    }

    /** 只换工具宿主（高危开关等），不重启 socket、不动隧道。 */
    public static synchronized void reloadHost(Context context) {
        if (server == null) {
            start(context);
            return;
        }
        List<String> roots = TermuxToolHost.defaultRoots();
        server.setHost(new TermuxToolHost(context, 60_000L, 600_000L,
            McpPrefs.allowDangerous(context), roots));
        BridgeLog.i(BridgeLog.SERVER, "工具宿主已热替换 · 高危="
            + (McpPrefs.allowDangerous(context) ? "允许" : "拦截"));
    }

    public static synchronized void restart(Context context) {
        BridgeLog.i(BridgeLog.SERVER, "重启 MCP");
        stop(context);
        start(context);
    }

    /** 换 token：旧客户端立刻 401。 */
    public static synchronized String regenerateToken(Context context) {
        String fresh = randomToken();
        try {
            File dir = new File(DIR);
            if (!dir.exists()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(TOKEN_FILE)) {
                out.write(fresh.getBytes("UTF-8"));
            }
        } catch (Exception e) {
            BridgeLog.e(BridgeLog.SERVER, "写 token 失败", e);
        }
        token = fresh;
        if (server != null) server.setToken(fresh);
        BridgeLog.i(BridgeLog.SERVER, "已生成新 token");
        return fresh;
    }

    private static String loadOrCreateToken() {
        try {
            File f = new File(TOKEN_FILE);
            if (f.exists()) {
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int n = in.read(buf);
                    String s = new String(buf, 0, Math.max(n, 0), "UTF-8").trim();
                    if (s.length() >= 32) return s;
                }
            }
        } catch (Throwable ignored) {
        }
        String fresh = randomToken();
        try {
            File dir = new File(DIR);
            if (!dir.exists()) dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(TOKEN_FILE)) {
                out.write(fresh.getBytes("UTF-8"));
            }
        } catch (Throwable e) {
            BridgeLog.e(BridgeLog.SERVER, "token 落盘失败", e);
        }
        return fresh;
    }

    /** 把协议层传上来的小写 level 映射成日志等级，不再靠中文关键词猜。 */
    private static BridgeLog.Level mapLevel(String level) {
        if (level == null) return BridgeLog.INFO;
        String l = level.trim().toLowerCase(java.util.Locale.ROOT);
        if (l.startsWith("err") || l.startsWith("fatal")) return BridgeLog.ERROR;
        if (l.startsWith("warn")) return BridgeLog.WARN;
        if (l.startsWith("deb") || l.startsWith("trace")) return BridgeLog.DEBUG;
        return BridgeLog.INFO;
    }

    private static String versionCode(Context c) {
        try {
            return String.valueOf(c.getPackageManager()
                .getPackageInfo(c.getPackageName(), 0).versionCode);
        } catch (Throwable e) {
            return "?";
        }
    }

    /**
     * 存活标记：进程起来写一个文件，正常 stop 时删掉。
     * 下次启动如果文件还在，说明上次是被系统杀掉或崩了——以前完全没有依据判断这一点。
     */
    private static void markAlive(Context c) {
        java.io.File f = new java.io.File(c.getFilesDir(), "mcp-alive");
        try {
            if (f.exists()) {
                BridgeLog.w(BridgeLog.BOOT, "上次未正常退出（进程被系统回收或崩溃），本次重启");
            }
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
            out.write(String.valueOf(System.currentTimeMillis()).getBytes("UTF-8"));
            out.close();
        } catch (Throwable t) {
            BridgeLog.w(BridgeLog.BOOT, "存活标记写入失败", t);
        }
    }

    private static void clearAlive(Context c) {
        try {
            new java.io.File(c.getFilesDir(), "mcp-alive").delete();
        } catch (Throwable ignored) {
        }
    }

    private static String randomToken() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : raw) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** 设置页展示用：只露前 4 位和后 4 位。 */
    public static String maskedToken(Context context) {
        String t = readToken(context);
        if (t.length() <= 8) return t;
        return t.substring(0, 4) + "…" + t.substring(t.length() - 4);
    }
}
