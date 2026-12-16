package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.tools.session.ShellSession;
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
    private final SessionsListRenderer list;
    public SessionsScreen(BridgeSettingsActivity owner) {
        this.owner = owner;
        this.list = new SessionsListRenderer(owner, this);
    }


    // 「最近结束」数据源统一在 com.termux.app.TermuxApplication.mcpDependencies().sessions().recentEnded()：所有 kill 路径（UI / MCP 工具 / 超时）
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
            public void onTextChanged(CharSequence a, int x, int y, int z) {
                list.setQuery(a == null ? "" : a.toString());
            }
            public void afterTextChanged(Editable a) {}
        });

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
                list.renderSessions();
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = owner.dp(8);
            chips.addView(ch, cp);
        }

        LinearLayout liveHead = BridgeUi.groupHead(owner, "活跃会话", "00");
        TextView liveCount = (TextView) liveHead.getChildAt(1);
        b.addView(liveHead);
        owner.sessHost = BridgeUi.vertical(owner);
        b.addView(owner.sessHost);

        LinearLayout endedHead = BridgeUi.groupHead(owner, "最近结束", "00");
        TextView endedCount = (TextView) endedHead.getChildAt(1);
        b.addView(endedHead);
        LinearLayout endedHost = BridgeUi.vertical(owner);
        b.addView(endedHost);
        list.bind(liveCount, endedCount, endedHost);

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

        list.renderSessions();
        return s;
    }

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

    public void refreshSessionsLive() { list.refreshSessionsLive(); }

    public void rebuildSessionsPage() {
        list.resetSig(); // 页面重建后按最新数据重算签名
        owner.stage.removeView(owner.sessionsScroll);
        owner.sessionsScroll = buildSessions();
        owner.stage.addView(owner.sessionsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        owner.sessionsScroll.setVisibility(owner.tab == owner.TAB_SESSIONS ? View.VISIBLE : View.GONE);
    }

    private void newSession() {
        try {
            ShellSession s = com.termux.app.TermuxApplication.mcpDependencies().sessions().createSession();
            owner.toast("已新建会话 " + s.id);
            list.renderSessions();
        } catch (Throwable e) {
            owner.toast("新建失败: " + e.getMessage());
        }
    }

    private void cleanIdle() {
        long cutoff = System.currentTimeMillis() - 30 * 60 * 1000L;
        int n = 0;
        for (String[] r : com.termux.app.TermuxApplication.mcpDependencies().sessions().listSessions()) {
            long last = list.parseLong(r[2], 0);
            if (last > 0 && last < cutoff) {
                if (com.termux.app.TermuxApplication.mcpDependencies().sessions().killSession(r[0])) n++;
            }
        }
        owner.toast(n > 0 ? "已清理 " + n + " 个空闲会话" : "没有超过 30 分钟的空闲会话");
        list.renderSessions();
    }

    void confirmKillSession(final String id) {
        new AlertDialog.Builder(owner)
            .setTitle("结束会话")
            .setMessage("结束会话 " + id + "？")
            .setPositiveButton("结束", (d, w) -> {
                if (com.termux.app.TermuxApplication.mcpDependencies().sessions().killSession(id)) {
                    owner.toast("已结束 " + id);
                    list.renderSessions();
                }
            })
            // 取消只关闭确认框；会话详情改为长按会话行查看
            .setNegativeButton("取消", (d, w) -> d.dismiss())
            .show();
    }

    void showSessionDetail(String id) {
        ShellSession s = com.termux.app.TermuxApplication.mcpDependencies().sessions().session(id);
        String detail = "会话 ID: " + id + "\n"
            + "状态: " + (s == null ? "已结束" : (s.alive() ? "运行中" : "已退出")) + "\n"
            + "工作目录: " + TermuxEnv.pretty(TermuxEnv.HOME) + "\n"
            + "最后使用: " + (s == null ? "—" : list.agoText(s.lastUsed));
        TextView t = owner.mono(detail, 11, BridgeUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(owner.dp(16), owner.dp(16), owner.dp(16), owner.dp(16));
        ScrollView sv = new ScrollView(owner);
        sv.addView(t);
        new AlertDialog.Builder(owner).setTitle("会话详情").setView(sv)
            .setPositiveButton("关闭", null).show();
    }

}