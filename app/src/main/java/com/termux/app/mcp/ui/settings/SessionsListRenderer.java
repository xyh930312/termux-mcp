package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.tools.session.ShellSession;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.server.TermuxMcpServer;
import com.termux.app.mcp.tools.session.ShellSessions;
import com.termux.app.mcp.ui.overlay.IconView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;

/** 会话列表渲染：统计、筛选、行与已结束列表；由 SessionsScreen 控制器持有。 */
final class SessionsListRenderer {
    private final BridgeSettingsActivity owner;
    private final SessionsScreen screen;
    private LinearLayout sessEndedHost;
    private TextView sessLiveCount;
    private TextView sessEndedCount;
    private String sessQuery = "";
    private String sessListSig = null;

    SessionsListRenderer(BridgeSettingsActivity owner, SessionsScreen screen) {
        this.owner = owner;
        this.screen = screen;
    }

    void bind(TextView live, TextView ended, LinearLayout endedHost) {
        this.sessLiveCount = live;
        this.sessEndedCount = ended;
        this.sessEndedHost = endedHost;
    }

    void setQuery(String q) {
        sessQuery = q == null ? "" : q;
        renderSessions();
    }

    void resetSig() { sessListSig = null; }

    void renderSessions() {
        if (owner.sessHost == null) return;
        java.util.List<String[]> rows = com.termux.app.TermuxApplication.mcpDependencies().sessions().listSessions();
        int alive = 0;
        for (String[] r : rows) if (Boolean.parseBoolean(r[1])) alive++;
        java.util.List<String[]> endedRows = com.termux.app.TermuxApplication.mcpDependencies().sessions().recentEnded();
        if (sessLiveCount != null) sessLiveCount.setText(pad2(alive));
        if (sessEndedCount != null) sessEndedCount.setText(pad2(endedRows.size()));

        if (owner.sessLive != null) {
            owner.sessLive.setText(alive + " 活跃");
            owner.sessLive.setTextColor(alive > 0 ? BridgeUi.G2 : BridgeUi.TX3);
        }
        if (owner.sessDot != null) owner.sessDot.setAlpha(alive > 0 ? 1f : 0.35f);
        if (owner.sessStatCards != null) {
            ((TextView) owner.sessStatCards[0].getChildAt(1)).setText(String.valueOf(alive));
            int cmdSum = 0;
            for (String[] one : com.termux.app.TermuxApplication.mcpDependencies().sessions().listSessions()) {
                if (one.length > 3) {
                    try {
                        cmdSum += Integer.parseInt(one[3]);
                    } catch (Throwable ignored) {
                    }
                }
            }
            ((TextView) owner.sessStatCards[1].getChildAt(1)).setText(String.valueOf(cmdSum));
            ((TextView) owner.sessStatCards[2].getChildAt(1)).setText(uptimeText());
        }

        owner.sessHost.removeAllViews();
        int shown = 0;
        for (String[] r : rows) {
            String id = r[0];
            boolean isAlive = Boolean.parseBoolean(r[1]);
            long last = parseLong(r[2], System.currentTimeMillis());
            if ("运行中".equals(owner.sessFilter) && !isAlive) continue;
            if ("空闲".equals(owner.sessFilter) && isAlive) continue;
            if (!sessQuery.isEmpty() && !id.toLowerCase().contains(sessQuery.toLowerCase())) continue;
            if (shown++ > 0) owner.sessHost.addView(BridgeUi.divider(owner, BridgeUi.LINE2, 14));

            String cwd = TermuxEnv.pretty(TermuxEnv.HOME);
            String ago = agoText(last);
            LinearLayout row = BridgeUi.row(owner, IconView.Kind.TERMINAL,
                id + " · " + (isAlive ? "bash" : "已退出"),
                cwd + " · " + ago,
                isAlive ? "运行中" : "空闲",
                isAlive ? BridgeUi.G2 : BridgeUi.TX3, false);
            final String sid = id;
            row.setOnClickListener(v -> screen.confirmKillSession(sid));
            row.setOnLongClickListener(v -> { screen.showSessionDetail(sid); return true; });
            owner.sessHost.addView(row);
        }
        if (shown == 0) {
            owner.sessHost.addView(BridgeUi.row(owner, IconView.Kind.TERMINAL,
                "没有匹配的会话", null, "—", BridgeUi.TX3, false));
        }

        // 最近结束
        if (sessEndedHost != null) {
            sessEndedHost.removeAllViews();
            if (endedRows.isEmpty()) {
                sessEndedHost.addView(BridgeUi.row(owner, IconView.Kind.LIST,
                    "暂无已结束会话", null, "—", BridgeUi.TX3, false));
            } else {
                int i = 0;
                for (String[] e : endedRows) {
                    if (i >= 12) break; // 只画最近 12 条，避免 UI 卡顿
                    if (i++ > 0) sessEndedHost.addView(BridgeUi.divider(owner, BridgeUi.LINE2, 14));
                    String ago = agoText(parseLong(e[1], System.currentTimeMillis()));
                    sessEndedHost.addView(BridgeUi.row(owner, IconView.Kind.TERMINAL,
                        e[0] + " · bash", TermuxEnv.pretty(TermuxEnv.HOME),
                        ago, BridgeUi.TX3, false));
                }
            }
        }
    }

    /** 上次会话列表状态签名；仅在变化时重建，兼顾实时与不闪烁。 */
    

    /** 计算会话状态签名：会话 id / alive / ended 数量任一变化都会触发重建。 */
    private String sessionSig(java.util.List<String[]> rows, java.util.List<String[]> ended) {
        StringBuilder sb = new StringBuilder();
        for (String[] r : rows) sb.append(r[0]).append(':').append(r[1]).append(';');
        sb.append('|').append(ended.size());
        return sb.toString();
    }

    /** ticker 每秒调：数字常更，列表按签名变化重建——新建/结束/超时都能实时反映。 */
    public void refreshSessionsLive() {
        if (owner.sessStatCards == null || owner.sessLive == null) return;
        try {
            java.util.List<String[]> rows = com.termux.app.TermuxApplication.mcpDependencies().sessions().listSessions();
            java.util.List<String[]> ended = com.termux.app.TermuxApplication.mcpDependencies().sessions().recentEnded();
            int alive = 0;
            for (String[] r : rows) if (Boolean.parseBoolean(r[1])) alive++;
            if (sessLiveCount != null) sessLiveCount.setText(pad2(alive));
            if (sessEndedCount != null) sessEndedCount.setText(pad2(ended.size()));
            if (owner.sessLive != null) owner.sessLive.setText(alive + " 活跃");
            if (owner.sessDot != null) owner.sessDot.setAlpha(alive > 0 ? 1f : 0.35f);
            if (owner.sessStatCards != null) {
                ((TextView) owner.sessStatCards[0].getChildAt(1)).setText(String.valueOf(alive));
                int cmdSum2 = 0;
                for (String[] one : com.termux.app.TermuxApplication.mcpDependencies().sessions().listSessions()) {
                    if (one.length > 3) {
                        try {
                            cmdSum2 += Integer.parseInt(one[3]);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                ((TextView) owner.sessStatCards[1].getChildAt(1)).setText(String.valueOf(cmdSum2));
                ((TextView) owner.sessStatCards[2].getChildAt(1)).setText(uptimeText());
            }
            String sig = sessionSig(rows, ended);
            if (sessListSig == null || !sig.equals(sessListSig)) {
                sessListSig = sig;
                renderSessions(); // 列表结构变化才重建，避免每秒闪烁
            }
        } catch (Throwable ignore) {}
    }


    long parseLong(String v, long def) {
        try { return Long.parseLong(v); } catch (Throwable e) { return def; }
    }

    private static String pad2(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    String agoText(long ts) {
        long d = System.currentTimeMillis() - ts;
        if (d < 60_000L) return "刚刚";
        if (d < 3_600_000L) return (d / 60_000L) + "m 前";
        if (d < 86_400_000L) return (d / 3_600_000L) + "h 前";
        return (d / 86_400_000L) + "d 前";
    }

    private String uptimeText() {
        // 用服务真实启动时间，不用 Activity 页面打开时间（页面关掉重开不会归零）
        long started = TermuxMcpServer.getStartedAt();
        if (started <= 0) return "—";
        long d = System.currentTimeMillis() - started;
        if (d < 0) d = 0;
        if (d < 3_600_000L) return (Math.max(1, d / 60_000L)) + "m";
        if (d < 86_400_000L) return (d / 3_600_000L) + "h" + ((d % 3_600_000L) / 60_000L) + "m";
        return (d / 86_400_000L) + "d";
    }
}
