package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.TermuxEnv;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.server.TermuxMcpServer;
import com.termux.app.mcp.tools.session.ShellSessions;
import com.termux.app.mcp.ui.overlay.IconView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.text.TextWatcher;
import android.text.Editable;
import android.widget.*;
import android.app.AlertDialog;
import java.util.*;

/** 会话屏：shell 会话列表、统计、新建/清理/详情。从 BridgeSettingsActivity 拆分。 */
public final class SessionsScreen {
    private final BridgeSettingsActivity owner;
    public SessionsScreen(BridgeSettingsActivity owner) { this.owner = owner; }


    // 「最近结束」数据源统一在 ShellSessions.get().recentEnded()：所有 kill 路径（UI / MCP 工具 / 超时）
    // 都经 ShellSessions.killSession/killAll 汇聚记录，避免工具层关闭会话时漏记。

    public View buildSessions() {
        ScrollView s = owner.page();
        LinearLayout b = owner.body(s);
        b.addView(owner.header("会话", "TERMUX · MCP", "0 活跃", false));
        owner.sessLive = owner.lastLiveText;
        owner.sessDot = owner.lastLiveDot;

        LinearLayout stats = BridgeUi.horizontal(owner);
        stats.setPadding(0, owner.dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = BridgeUi.statCard(owner, "ACTIVE", "0", "活跃会话");
        stats.addView(c1, owner.weight(1f, 0));
        LinearLayout c2 = BridgeUi.statCard(owner, "CMDS", "0", "会话内命令");
        stats.addView(c2, owner.weight(1f, 9));
        LinearLayout c3 = BridgeUi.statCard(owner, "UPTIME", "—", "服务运行");
        stats.addView(c3, owner.weight(1f, 9));
        owner.sessStatCards = new LinearLayout[]{c1, c2, c3};

        // 搜索框
        LinearLayout search = BridgeUi.horizontal(owner);
        search.setBackground(BridgeUi.round(owner, BridgeUi.SURFACE2, 10, BridgeUi.LINE2));
        search.setPadding(owner.dp(12), owner.dp(2), owner.dp(12), owner.dp(2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = owner.dp(14);
        b.addView(search, sp);
        search.addView(BridgeUi.icon(owner, IconView.Kind.SEARCH, 15, BridgeUi.TX3));
        EditText input = new EditText(owner);
        input.setHint("搜索会话 ID / 目录…");
        input.setHintTextColor(BridgeUi.TX3);
        input.setTextColor(BridgeUi.TX);
        input.setTextSize(12.5f);
        input.setBackground(null);
        input.setPadding(owner.dp(10), owner.dp(11), 0, owner.dp(11));
        input.setSingleLine(true);
        search.addView(input, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence a, int x, int y, int z) {}
            public void onTextChanged(CharSequence a, int x, int y, int z) { renderSessions(); }
            public void afterTextChanged(Editable a) {}
        });
        sessQuery = "";

        // 筛选 chips
        HorizontalScrollView hs = new HorizontalScrollView(owner);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsp.topMargin = owner.dp(12);
        b.addView(hs, hsp);
        LinearLayout chips = BridgeUi.horizontal(owner);
        hs.addView(chips);
        for (String label : new String[]{"全部", "运行中", "空闲"}) {
            final String L = label;
            TextView ch = BridgeUi.chip(owner, label, L.equals(owner.sessFilter));
            ch.setOnClickListener(v -> {
                owner.sessFilter = L;
                for (int i = 0; i < chips.getChildCount(); i++) {
                    View cv = chips.getChildAt(i);
                    if (!(cv instanceof TextView)) continue;
                    TextView ctv = (TextView) cv;
                    boolean sel = ctv.getText().toString().equals(L);
                    ctv.setTextColor(sel ? BridgeUi.G2 : BridgeUi.TX2);
                    ctv.setBackground(BridgeUi.round(owner, sel ? BridgeUi.G_BG : BridgeUi.SURFACE2,
                        20, sel ? BridgeUi.G_LINE : BridgeUi.LINE2));
                }
                renderSessions();
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = owner.dp(8);
            chips.addView(ch, cp);
        }

        LinearLayout liveHead = BridgeUi.groupHead(owner, "活跃会话", "00");
        sessLiveCount = (TextView) liveHead.getChildAt(1);
        b.addView(liveHead);
        owner.sessHost = BridgeUi.vertical(owner);
        b.addView(owner.sessHost);

        LinearLayout endedHead = BridgeUi.groupHead(owner, "最近结束", "00");
        sessEndedCount = (TextView) endedHead.getChildAt(1);
        b.addView(endedHead);
        LinearLayout endedHost = BridgeUi.vertical(owner);
        b.addView(endedHost);
        sessEndedHost = endedHost;

        // 操作按钮
        LinearLayout actions = BridgeUi.horizontal(owner);
        actions.setPadding(0, owner.dp(18), 0, 0);
        b.addView(actions);
        LinearLayout btnNew = actionButton(IconView.Kind.REFRESH, "新建会话", BridgeUi.G2);
        btnNew.setOnClickListener(v -> newSession());
        actions.addView(btnNew, owner.weight(1f, 0));
        LinearLayout btnClean = actionButton(IconView.Kind.TRASH, "清理空闲", BridgeUi.TX2);
        btnClean.setOnClickListener(v -> cleanIdle());
        actions.addView(btnClean, owner.weight(1f, 9));

        TextView foot = owner.mono("空闲 30 分钟自动回收 · 也可手动清理", 9.5f, BridgeUi.TX4);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.topMargin = owner.dp(18);
        b.addView(foot, fp);

        renderSessions();
        return s;
    }

    private LinearLayout sessEndedHost;
    private TextView sessLiveCount;
    private TextView sessEndedCount;
    private String sessQuery = "";

    private LinearLayout actionButton(IconView.Kind kind, String label, int color) {
        LinearLayout btn = BridgeUi.horizontal(owner);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(BridgeUi.round(owner, BridgeUi.SURFACE2, 10, BridgeUi.LINE2));
        btn.setPadding(0, owner.dp(11), 0, owner.dp(11));
        btn.addView(BridgeUi.icon(owner, kind, 14, color));
        TextView t = owner.txt(label, 11.5f, color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = owner.dp(7);
        btn.addView(t, lp);
        return btn;
    }

    private void renderSessions() {
        if (owner.sessHost == null) return;
        java.util.List<String[]> rows = ShellSessions.get().listSessions();
        int alive = 0;
        for (String[] r : rows) if (Boolean.parseBoolean(r[1])) alive++;
        java.util.List<String[]> endedRows = ShellSessions.get().recentEnded();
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
            for (String[] one : ShellSessions.get().listSessions()) {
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
            row.setOnClickListener(v -> confirmKillSession(sid));
            row.setOnLongClickListener(v -> { showSessionDetail(sid); return true; });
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
    private String sessListSig = null;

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
            java.util.List<String[]> rows = ShellSessions.get().listSessions();
            java.util.List<String[]> ended = ShellSessions.get().recentEnded();
            int alive = 0;
            for (String[] r : rows) if (Boolean.parseBoolean(r[1])) alive++;
            if (sessLiveCount != null) sessLiveCount.setText(pad2(alive));
            if (sessEndedCount != null) sessEndedCount.setText(pad2(ended.size()));
            if (owner.sessLive != null) owner.sessLive.setText(alive + " 活跃");
            if (owner.sessDot != null) owner.sessDot.setAlpha(alive > 0 ? 1f : 0.35f);
            if (owner.sessStatCards != null) {
                ((TextView) owner.sessStatCards[0].getChildAt(1)).setText(String.valueOf(alive));
                int cmdSum2 = 0;
                for (String[] one : ShellSessions.get().listSessions()) {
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

    public void rebuildSessionsPage() {
        sessListSig = null; // 页面重建后按最新数据重算签名
        owner.stage.removeView(owner.sessionsScroll);
        owner.sessionsScroll = buildSessions();
        owner.stage.addView(owner.sessionsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        owner.sessionsScroll.setVisibility(owner.tab == owner.TAB_SESSIONS ? View.VISIBLE : View.GONE);
    }

    private void newSession() {
        try {
            ShellSessions.Session s = ShellSessions.get().createSession();
            owner.toast("已新建会话 " + s.id);
            renderSessions();
        } catch (Throwable e) {
            owner.toast("新建失败: " + e.getMessage());
        }
    }

    private void cleanIdle() {
        long cutoff = System.currentTimeMillis() - 30 * 60 * 1000L;
        int n = 0;
        for (String[] r : ShellSessions.get().listSessions()) {
            long last = parseLong(r[2], 0);
            if (last > 0 && last < cutoff) {
                if (ShellSessions.get().killSession(r[0])) n++;
            }
        }
        owner.toast(n > 0 ? "已清理 " + n + " 个空闲会话" : "没有超过 30 分钟的空闲会话");
        renderSessions();
    }

    private void confirmKillSession(final String id) {
        new AlertDialog.Builder(owner)
            .setTitle("结束会话")
            .setMessage("结束会话 " + id + "？")
            .setPositiveButton("结束", (d, w) -> {
                if (ShellSessions.get().killSession(id)) {
                    owner.toast("已结束 " + id);
                    renderSessions();
                }
            })
            // 取消只关闭确认框；会话详情改为长按会话行查看
            .setNegativeButton("取消", (d, w) -> d.dismiss())
            .show();
    }

    private void showSessionDetail(String id) {
        ShellSessions.Session s = ShellSessions.get().session(id);
        String detail = "会话 ID: " + id + "\n"
            + "状态: " + (s == null ? "已结束" : (s.alive() ? "运行中" : "已退出")) + "\n"
            + "工作目录: " + TermuxEnv.pretty(TermuxEnv.HOME) + "\n"
            + "最后使用: " + (s == null ? "—" : agoText(s.lastUsed));
        TextView t = owner.mono(detail, 11, BridgeUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(owner.dp(16), owner.dp(16), owner.dp(16), owner.dp(16));
        ScrollView sv = new ScrollView(owner);
        sv.addView(t);
        new AlertDialog.Builder(owner).setTitle("会话详情").setView(sv)
            .setPositiveButton("关闭", null).show();
    }

    long parseLong(String v, long def) {
        try { return Long.parseLong(v); } catch (Throwable e) { return def; }
    }

    private static String pad2(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    private String agoText(long ts) {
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
