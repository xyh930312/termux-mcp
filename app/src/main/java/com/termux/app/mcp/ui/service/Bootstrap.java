package com.termux.app.mcp.ui.service;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.server.TermuxMcpServer;
import com.termux.app.mcp.ui.TermuxWelcome;
import android.content.Context;

/** App 启动时把 MCP 拉起来；升级后清一次上一版留下的退避。 */
public final class Bootstrap {

    private Bootstrap() {}

    public static void onAppStart(final Context context) {
        final Context app = context.getApplicationContext();
        // 恢复用户上次的 DEBUG 开关（静默，不产生日志）
        BridgeLog.initVerbose(BridgePrefs.verboseLogs(app));
        // 任何入口（Activity / Service / Receiver）起来时都顺手保证常驻服务在跑，
        // 这样进程被系统回收后，下一次有入口就能自动恢复。
        KeepAliveService.ensure(app);
        int seen = BridgePrefs.getSeenVersion(app);
        int now = com.termux.BuildConfig.VERSION_CODE;
        if (seen != now) {
            BridgePrefs.setBackoffUntil(app, 0L);
            BridgePrefs.setTunnelFails(app, 0);
            BridgePrefs.setSeenVersion(app, now);
            BridgeLog.add("版本升级 " + seen + " -> " + now + "，清空隧道退避");
        }
        new Thread(() -> {
            try {
                TermuxWelcome.checkAndLog();
            } catch (Throwable ignored) {
            }
            TermuxMcpServer.start(app);
            try {
                // 状态卡已移除，启动时不再恢复浮层
            } catch (Throwable ignored) {
            }
        }, "mcp-bootstrap").start();
    }
}
