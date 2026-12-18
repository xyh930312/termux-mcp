package com.termux.app.mcp.server;
import java.util.Locale;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.TokenStore;
import com.termux.app.mcp.infra.log.BridgeLog;
import android.content.Context;
import com.termux.shared.mcp.HttpMcpServer;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** MCP 服务端进程内的门面：token、端口、启动停止、给界面读的状态。 */
public final class TermuxMcpServer {

    private static HttpMcpServer server;
    private static String lastError = "";
    private static long startedAtMs;

    private TermuxMcpServer() {}

    public static synchronized boolean isRunning() {
        return server != null && server.isRunning();
    }

    public static synchronized String getLastError() {
        return lastError;
    }

    public static long getStartedAt() {
        return startedAtMs;
    }

    public static int getRequestCount() {
        return server == null ? 0 : server.getRequests();
    }

    public static String readToken(Context context) {
        return TokenStore.read(context);
    }

    public static synchronized void start(Context context) {
        if (isRunning()) return;
        if (!BridgePrefs.isEnabled(context)) {
            BridgeLog.i(BridgeLog.SERVER, "MCP 端点已关闭，不启动");
            return;
        }

        readToken(context); // 确保静态 token 与界面显示、服务端使用的一致
        markAlive(context);
        BridgeLog.i(BridgeLog.BOOT, "启动 pid=" + android.os.Process.myPid()
            + " · v" + versionCode(context));
        int port = BridgePrefs.getPort(context);
        boolean lan = BridgePrefs.allowLan(context);
        String bind = lan ? "0.0.0.0" : "127.0.0.1";

        List<String> roots = TermuxToolHost.defaultRoots();

        com.termux.app.mcp.tools.ToolDependencies deps =
            com.termux.app.TermuxApplication.mcpDependencies();
        TermuxToolHost host = new TermuxToolHost(
            context, 60_000L, 600_000L, BridgePrefs.allowDangerous(context), roots, deps);

        HttpMcpServer candidate = new HttpMcpServer(bind, port, TokenStore.read(context), host,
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
                + " · token 长度 " + TokenStore.read(context).length());
        } catch (Throwable e) {
            lastError = "监听失败: " + e.getMessage();
            BridgeLog.e(BridgeLog.SERVER, lastError, e);
            return;
        }

        com.termux.app.TermuxApplication.mcpDependencies().tunnel().ensureStarted(context);
    }

    public static synchronized void stop(Context context) {
        if (server != null) {
            server.stop();
            server = null;
        }
        com.termux.app.TermuxApplication.mcpDependencies().tunnel().stop();
        com.termux.app.TermuxApplication.mcpDependencies().sessions().killAll();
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
            BridgePrefs.allowDangerous(context), roots,
            com.termux.app.TermuxApplication.mcpDependencies()));
        BridgeLog.i(BridgeLog.SERVER, "工具宿主已热替换 · 高危="
            + (BridgePrefs.allowDangerous(context) ? "允许" : "拦截"));
    }

    public static synchronized void restart(Context context) {
        BridgeLog.i(BridgeLog.SERVER, "重启 MCP");
        stop(context);
        start(context);
    }

    /** 工具启用/禁用状态变化时通知所有 SSE 客户端刷新 tools/list。 */
    public static synchronized void notifyToolsChanged() {
        if (server != null) server.notifyToolsChanged();
    }

    /** 只重启 MCP 服务与工具会话，不停止隧道（本地端口探活失败时使用）。 */
    public static synchronized void restartMcpOnly(Context context) {
        BridgeLog.i(BridgeLog.SERVER, "仅重启 MCP 服务（隧道不动）");
        if (server != null) {
            server.stop();
            server = null;
        }
        com.termux.app.TermuxApplication.mcpDependencies().sessions().killAll();
        clearAlive(context);
        start(context);
    }

    /** 换 token：旧客户端立刻 401。 */
    public static synchronized String regenerateToken(Context context) {
        String fresh = TokenStore.regenerate(context);
        if (server != null) server.setToken(fresh);
        return fresh;
    }

    /** 把协议层传上来的小写 level 映射成日志等级，不再靠中文关键词猜。 */
    private static BridgeLog.Level mapLevel(String level) {
        if (level == null) return BridgeLog.INFO;
        String l = level.trim().toLowerCase(Locale.ROOT);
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
        File f = new File(c.getFilesDir(), "mcp-alive");
        try {
            if (f.exists()) {
                BridgeLog.w(BridgeLog.BOOT, "上次未正常退出（进程被系统回收或崩溃），本次重启");
            }
            FileOutputStream out = new FileOutputStream(f, false);
            out.write(String.valueOf(System.currentTimeMillis()).getBytes("UTF-8"));
            out.close();
        } catch (Throwable t) {
            BridgeLog.w(BridgeLog.BOOT, "存活标记写入失败", t);
        }
    }

    private static void clearAlive(Context c) {
        try {
            new File(c.getFilesDir(), "mcp-alive").delete();
        } catch (Throwable ignored) {
        }
    }

    /** 设置页展示用：只露前 4 位和后 4 位。 */
    public static String maskedToken(Context context) {
        return TokenStore.masked(context);
    }
}
