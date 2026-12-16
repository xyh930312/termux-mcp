package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.CrashReporter;
import com.termux.app.mcp.infra.log.StatsStore;
import com.termux.app.mcp.infra.tunnel.TunnelBeacon;
import com.termux.app.mcp.infra.tunnel.TunnelManager;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.server.TermuxMcpServer;
import com.termux.app.mcp.server.TermuxToolHost;
import com.termux.app.mcp.server.ToolStats;
import com.termux.app.mcp.ui.overlay.IconView;
import com.termux.app.mcp.ui.overlay.SparkView;
import com.termux.app.mcp.ui.overlay.ToggleView;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.RecyclerView;

import com.termux.shared.mcp.Json;
import com.termux.shared.mcp.McpToolSpec;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 服务 / 工具 / 日志 / 会话 / 统计 五屏 + 工具详情，全部按 termux-mcp-screens.html 的数值代码搭建。
 * 稿子的 px 在这里就是 dp。
 */
public final class BridgeSettingsActivity extends Activity {

    // ---- 共享格式化辅助（原定义在会话屏区块，拆出后多处复用，保留在此） ----
    long parseLong(String v, long def) {
        try { return Long.parseLong(v); } catch (Throwable e) { return def; }
    }

    static String pad2(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    String agoText(long ts) {
        long d = System.currentTimeMillis() - ts;
        if (d < 60_000L) return "刚刚";
        if (d < 3_600_000L) return (d / 60_000L) + "m 前";
        if (d < 86_400_000L) return (d / 3_600_000L) + "h 前";
        return (d / 86_400_000L) + "d 前";
    }

    String uptimeText() {
        long started = TermuxMcpServer.getStartedAt();
        if (started <= 0) return "—";
        long d = System.currentTimeMillis() - started;
        if (d < 0) d = 0;
        if (d < 3_600_000L) return (Math.max(1, d / 60_000L)) + "m";
        if (d < 86_400_000L) return (d / 3_600_000L) + "h" + ((d % 3_600_000L) / 60_000L) + "m";
        return (d / 86_400_000L) + "d";
    }

    private static final int TAB_SERVICE = 0;
    private static final int TAB_TOOLS = 1;
    static final int TAB_LOGS = 2;
    static final int TAB_SESSIONS = 3;
    private static final int TAB_USAGE = 4;

    int tab = TAB_SERVICE;
    private static final int TAB_COUNT = 5;

    private final Handler ui = new Handler(Looper.getMainLooper());
    /** 各 tab 上次刷新时刻：只在当前 tab 跑，且按各自间隔节流，避免每秒全量重建。 */
    private final long[] lastTickAt = new long[TAB_COUNT];
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            // 日志页有自己的 seq 脏检查，交给 maybeRenderLogs 判断，这里不额外节流
            if (tab == TAB_LOGS) {
                if (!paused) logScreen.maybeRenderLogs();
            } else if (now - lastTickAt[tab] >= 2000L) {
                // 其余页的刷新都带 removeAllViews，1 秒一次纯属浪费，降到 2 秒
                lastTickAt[tab] = now;
                if (tab == TAB_SERVICE) refreshService();
                else if (tab == TAB_TOOLS) refreshToolsLive();
                else if (tab == TAB_SESSIONS) sessionsScreen.refreshSessionsLive();
                else if (tab == TAB_USAGE) refreshUsageLive();
            }
            ui.postDelayed(this, 1000);
        }
    };

    private FrameLayout content;
    private LinearLayout screen;
    FrameLayout stage;
    View serviceScroll;
    View toolsScroll;
    View logsScroll;
    View sessionsScroll;
    View usageScroll;
    private View detailView;

    // 服务屏
    private final List<TextView> liveTexts = new ArrayList<>();
    private final List<View> liveDots = new ArrayList<>();
    TextView ovEndpoint;
    TextView ovMeta;
    private SparkView spark;
    private TextView tunValue;
    private TextView tunSub;
    private TextView toolsValue;
    private TextView toolsSub;
    private TextView tunPill;
    private TextView urlText;
    private final View[] railDots = new View[5];
    private final TextView[] railLabels = new TextView[5];
    private LinearLayout credList;
    private LinearLayout shareList;
    /** 分享卡的重建签名：值没变就不重绘，免得每秒闪一下 */
    private String shareSig;
    private LinearLayout callList;
    private TextView errLine;

    // 工具屏
    private LinearLayout toolList;
    List<McpToolSpec> allTools = new ArrayList<>();
    private String query = "";
    private String chip = "全部";
    TextView toolsLive;
    View lastLiveBox;
    TextView lastLiveText;
    View lastLiveDot;
    TextView logsLive;
    View logsDot;
    private TextView enabledStat;
    private TextView enabledSub;
    private TextView callsStat;
    private TextView avgStat;

    // 日志屏
    final LogScreen logScreen = new LogScreen(this);
    final SessionsScreen sessionsScreen = new SessionsScreen(this);
    RecyclerView logHost;
    LogAdapter logAdapter;
    java.util.List<CrashFiles.Item> sceneItems = new java.util.ArrayList<>();
    /** RecyclerView 行视图构建宿主：把适配器的 Item 映射回既有视图构建方法。 */
    /** 来源：桥（BridgeLog）/ 系统（logcat 本进程）。 */
    String logSource = "桥";
    LinearLayout logSourceRow;
    /** 增量渲染的脏检查：上一次渲染到哪个 seq、什么时候渲染的。 */
    long lastRenderedSeq = -1;
    long lastRenderAt = 0;
    final java.util.Set<String> expandedLogs = new java.util.HashSet<>();
    LinearLayout logChipRow;
    boolean paused;
    boolean follow = true;
    String[][] frozenRows;
    /** 系统日志解析结果缓存：logcat 源(cacheAt)没变就不重复跑正则+聚合。 */
    long sysParsedAt = -1;
    String[][] sysParsedRows;
    String levelFilter = "全部";
    /** 日志页关键字搜索：只筛消息和元信息，不改数据源。 */
    EditText logSearch;
    String searchKey = "";
    final Runnable logSearchRun = () -> {
        if (logHost != null) logScreen.renderLogRows();
    };

    // 会话屏
    LinearLayout sessHost;
    LinearLayout[] sessStatCards;
    TextView sessLive;
    View sessDot;
    String sessFilter = "全部";

    // 统计屏
    private LinearLayout usageHost;
    private LinearLayout[] usageStatCards;
    private TextView usageBasis;
    private LinearLayout usageRankCard;
    private LinearLayout usageErrCard;
    private String rankSig = "";
    /** 上一次真正画到屏幕上的那批条目：复制要拿"所见"，不是拿全量。 */
    String lastRenderedText = "";
    String lastRenderedSource = "";
    private String errSig = "";
    TextView usageLive;
    private View usageDot;
    private String usageRange = "今日";

    // ------------------------------------------------------------ 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            buildUi();
        } catch (Throwable e) {
            showCrash(e);
        }
    }

    private void buildUi() {
        getWindow().setStatusBarColor(BridgeUi.BG);
        getWindow().setNavigationBarColor(BridgeUi.BG);

        content = new FrameLayout(this);
        content.setBackgroundColor(BridgeUi.BG);

        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BridgeUi.BG);
        screen.setFitsSystemWindows(true);
        content.addView(screen, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        stage = new FrameLayout(this);
        screen.addView(stage, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        serviceScroll = buildService();
        toolsScroll = buildTools();
        logsScroll = logScreen.buildLogs();
        sessionsScroll = sessionsScreen.buildSessions();
        usageScroll = buildUsage();
        stage.addView(serviceScroll);
        stage.addView(toolsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stage.addView(logsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stage.addView(sessionsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        stage.addView(usageScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        screen.addView(buildTabBar());
        setContentView(content);
        selectTab(TAB_SERVICE);
        showLastCrash();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(ticker);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (detailView != null) {
            closeDetail();
            return;
        }
        if (tab != TAB_SERVICE) {
            selectTab(TAB_SERVICE);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------ 通用

    int dp(float v) {
        return BridgeUi.dp(this, v);
    }

    TextView txt(String s, float size, int color) {
        return BridgeUi.text(this, s, size, color);
    }

    TextView mono(String s, float size, int color) {
        return BridgeUi.monoText(this, s, size, color);
    }

    ScrollView page() {
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(BridgeUi.BG);
        s.setClipToPadding(false);
        s.setVerticalScrollBarEnabled(false);
        s.setPadding(dp(20), dp(6), dp(20), dp(24));
        return s;
    }

    LinearLayout body(ScrollView s) {
        LinearLayout b = BridgeUi.vertical(this);
        s.addView(b, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    LinearLayout header(String title, String kick, String live, boolean dynamic) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.TOP);
        h.setPadding(dp(20), dp(14), dp(20), dp(2));

        LinearLayout left = BridgeUi.vertical(this);
        TextView t = txt(title, 30, BridgeUi.TX);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        t.setLetterSpacing(-0.02f);
        left.addView(t);

        TextView k = mono(kick, 9.5f, BridgeUi.TX3);
        k.setLetterSpacing(0.2f);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kp.topMargin = dp(6);
        left.addView(k, kp);

        h.addView(left, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout liveBox = BridgeUi.horizontal(this);
        liveBox.setPadding(0, dp(10), 0, 0);
        View dot = BridgeUi.statusDot(this);
        liveBox.addView(dot);
        TextView lt = txt(live, 11, BridgeUi.G2);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(7);
        liveBox.addView(lt, lp);
        if (dynamic) {
            // 只有服务屏的 dot/text 进全局列表：它不随切 tab 重建，不会累积；
            // 其它屏的 dot 由各自刷新逻辑管理，避免 rebuildXxxPage 反复 add 导致泄漏。
            liveTexts.add(lt);
            liveDots.add(dot);
        }
        lastLiveBox = liveBox;
        lastLiveText = lt;
        lastLiveDot = dot;
        h.addView(liveBox);
        return h;
    }

    TextView sectionLabel(String s) {
        TextView t = txt(s, 11.5f, 0xFF737E74);
        t.setLetterSpacing(0.03f);
        t.setPadding(dp(2), dp(22), dp(2), dp(9));
        return t;
    }

    LinearLayout.LayoutParams weight(float w, int leftMargin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, w);
        p.leftMargin = dp(leftMargin);
        return p;
    }

    // ------------------------------------------------------------ 服务屏

    private View buildService() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("服务", "TERMUX · MCP", "运行中", true));

        LinearLayout ov = BridgeUi.horizontal(this);
        ov.setPadding(0, dp(16), 0, 0);
        ov.setGravity(Gravity.TOP);
        b.addView(ov);

        LinearLayout left = BridgeUi.card(this);
        left.setPadding(dp(15), dp(14), dp(15), dp(12));
        ov.addView(left, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.MATCH_PARENT, 1.36f));

        left.addView(mono("ENDPOINT", 9.5f, BridgeUi.TX3));
        ovEndpoint = mono("0.0.0.0:8765", 21, BridgeUi.TX);
        ovEndpoint.setSingleLine(true);
        ovEndpoint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        ovEndpoint.setLetterSpacing(-0.04f);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = dp(6);
        left.addView(ovEndpoint, ep);

        ovMeta = mono("", 10.5f, BridgeUi.TX2);
        ovMeta.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(7);
        left.addView(ovMeta, mp);

        spark = new SparkView(this);
        spark.setColor(BridgeUi.G);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sp.topMargin = dp(12);
        left.addView(spark, sp);

        LinearLayout right = BridgeUi.vertical(this);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp.leftMargin = dp(9);
        ov.addView(right, rp);

        LinearLayout tun = BridgeUi.card(this);
        tun.setPadding(dp(14), dp(12), dp(14), dp(12));
        right.addView(tun);
        tun.addView(mono("TUNNEL", 9.5f, BridgeUi.TX3));
        tunValue = mono("—", 20, BridgeUi.TX);
        tunValue.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        LinearLayout.LayoutParams tvp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvp.topMargin = dp(4);
        tun.addView(tunValue, tvp);
        TextView tsub = mono("QUIC · v4", 9.5f, BridgeUi.TX3);
        tunSub = tsub;
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsp.topMargin = dp(4);
        tun.addView(tsub, tsp);

        LinearLayout tools = BridgeUi.card(this);
        tools.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(9);
        right.addView(tools, tp);
        tools.addView(mono("TOOLS", 9.5f, BridgeUi.TX3));
        toolsValue = mono("—", 20, BridgeUi.TX);
        toolsValue.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        LinearLayout.LayoutParams tvp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvp2.topMargin = dp(4);
        tools.addView(toolsValue, tvp2);
        toolsSub = txt("尚未加载", 9.5f, BridgeUi.TX3);
        LinearLayout.LayoutParams tsp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsp2.topMargin = dp(4);
        tools.addView(toolsSub, tsp2);

        // 公网隧道
        LinearLayout card = BridgeUi.card(this);
        card.setPadding(dp(15), dp(14), dp(15), dp(12));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(12);
        b.addView(card, cp);

        LinearLayout head = BridgeUi.horizontal(this);
        head.addView(BridgeUi.icon(this, IconView.Kind.SIGNAL, 15, BridgeUi.G));
        TextView ht = txt("公网隧道", 13, BridgeUi.TITLE);
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htp.leftMargin = dp(9);
        head.addView(ht, htp);
        tunPill = BridgeUi.pill(this, "未连接", BridgeUi.TX2, BridgeUi.SURFACE2, BridgeUi.LINE);
        tunPill.setOnLongClickListener(v -> {
            boolean live = TunnelManager.isRunning() || TunnelManager.state() == TunnelManager.State.STARTING;
            if (live) {
                TunnelManager.stop();
                toast("隧道已关闭（长按地址栏可重开）");
            } else {
                toast(TunnelManager.retryNow(this));
            }
            refreshService();
            return true;
        });
        head.addView(tunPill);
        card.addView(head);

        LinearLayout urlBox = BridgeUi.horizontal(this);
        urlBox.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 9, BridgeUi.LINE2));
        urlBox.setPadding(dp(12), dp(11), dp(12), dp(11));
        LinearLayout.LayoutParams ubp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ubp.topMargin = dp(13);
        card.addView(urlBox, ubp);

        urlText = mono("等待域名…", 11.5f, 0xFFCDD6CE);
        urlText.setSingleLine(true);
        urlText.setEllipsize(TextUtils.TruncateAt.END);
        urlBox.addView(urlText, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View copyIcon = BridgeUi.icon(this, IconView.Kind.COPY, 14, BridgeUi.TX3);
        LinearLayout.LayoutParams cpp = new LinearLayout.LayoutParams(dp(14), dp(14));
        cpp.leftMargin = dp(8);
        urlBox.addView(copyIcon, cpp);
        urlBox.setOnClickListener(v -> copyUrl());
        urlBox.setOnLongClickListener(v -> {
            toast(TunnelManager.retryNow(this));
            return true;
        });

        LinearLayout rail = BridgeUi.horizontal(this);
        rail.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        railLp.topMargin = dp(16);
        card.addView(rail, railLp);

        String[] steps = {"启动", "注册", "已连接", "抖动", "退避"};
        for (int i = 0; i < steps.length; i++) {
            LinearLayout col = BridgeUi.vertical(this);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            View dot = new View(this);
            dot.setBackground(dotDrawable(false, false));
            col.addView(dot, new LinearLayout.LayoutParams(dp(11), dp(11)));
            TextView lb = txt(steps[i], 9.5f, BridgeUi.TX3);
            LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lbp.topMargin = dp(9);
            col.addView(lb, lbp);
            rail.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            railDots[i] = dot;
            railLabels[i] = lb;
        }

        errLine = txt("", 11.5f, BridgeUi.AMBER);
        errLine.setPadding(0, dp(12), 0, 0);
        errLine.setOnClickListener(v -> toast(TunnelManager.retryNow(this)));
        card.addView(errLine);

        b.addView(sectionLabel("分享给 AI"));
        LinearLayout shareCard = BridgeUi.card(this);
        b.addView(shareCard);
        shareList = BridgeUi.vertical(this);
        shareCard.addView(shareList);

        b.addView(sectionLabel("访问凭证"));
        LinearLayout credCard = BridgeUi.card(this);
        b.addView(credCard);
        credList = BridgeUi.vertical(this);
        credCard.addView(credList);

        b.addView(sectionLabel("最近调用"));
        LinearLayout callCard = BridgeUi.card(this);
        b.addView(callCard);
        callList = BridgeUi.vertical(this);
        callCard.addView(callList);

        return s;
    }

    private android.graphics.drawable.GradientDrawable dotDrawable(boolean lit, boolean now) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        if (lit) {
            d.setColor(BridgeUi.G);
            d.setStroke(dp(now ? 4 : 0), now ? 0x2B3DDC84 : 0);
        } else {
            d.setColor(0xFF2A322C);
        }
        return d;
    }

    private void paintRail(TunnelManager.State st) {
        int now;
        int done;
        switch (st) {
            case STARTING: now = 1; done = 0; break;
            case UP: now = 2; done = 2; break;
            case BACKOFF: now = 4; done = 2; break;
            default: now = 0; done = -1; break;
        }
        for (int i = 0; i < 5; i++) {
            boolean isDone = i <= done;
            boolean isNow = i == now;
            railDots[i].setBackground(dotDrawable(isDone || isNow, isNow));
            railLabels[i].setTextColor(isDone || isNow ? BridgeUi.G2 : BridgeUi.TX3);
        }
    }

    private void refreshService() {
        boolean running = TermuxMcpServer.isRunning();
        for (TextView t : liveTexts) {
            t.setText(running ? "运行中" : "未运行");
            t.setTextColor(running ? BridgeUi.G2 : BridgeUi.TX3);
        }
        for (View d : liveDots) d.setAlpha(running ? 1f : 0.35f);

        int port = BridgePrefs.getPort(this);
        boolean lan = BridgePrefs.allowLan(this);
        ovEndpoint.setText((lan ? "0.0.0.0" : "127.0.0.1") + ":" + port);

        long started = TermuxMcpServer.getStartedAt();
        ovMeta.setText("pid " + android.os.Process.myPid() + " · "
            + (started <= 0 ? "未启动" : "已运行 " + uptime(System.currentTimeMillis() - started)));

        spark.push(TermuxMcpServer.getRequestCount());

        TunnelManager.State st = TunnelManager.state();
        tunPill.setText(TunnelManager.stateLabel());
        boolean up = st == TunnelManager.State.UP;
        tunPill.setTextColor(up ? BridgeUi.G2 : BridgeUi.TX2);
        tunPill.setBackground(BridgeUi.round(this, up ? BridgeUi.G_BG : BridgeUi.SURFACE2, 6,
            up ? BridgeUi.G_LINE : BridgeUi.LINE));
        // 这里以前写死 "1.0s"，看着像握手延迟，其实永远是那个字符串
        long upMs = TunnelManager.upSince();
        tunValue.setText(up && upMs > 0
            ? uptime(System.currentTimeMillis() - upMs) : (up ? "刚连接" : "—"));
        if (tunSub != null) {
            if (st == TunnelManager.State.BACKOFF) {
                long left = Math.max(1, (BridgePrefs.getBackoffUntil(this) - System.currentTimeMillis()) / 60000);
                tunSub.setText("QUIC · v4 · 退避 " + left + " 分");
            } else if (st == TunnelManager.State.STARTING) {
                tunSub.setText("QUIC · v4 · 注册中");
            } else {
                tunSub.setText("QUIC · v4");
            }
        }

        int count = ToolStats.get().lastCount;
        toolsValue.setText(count > 0 ? String.valueOf(count) : "—");
        toolsSub.setText(count > 0 ? "全部就绪" : "尚未加载");

        String url = BridgePrefs.getTunnelUrl(this);
        if (st == TunnelManager.State.BACKOFF) {
            urlText.setText("上次域名已失效，长按重启");
            urlText.setTextColor(BridgeUi.TX3);
        } else {
            urlText.setText(url.isEmpty() ? "等待域名…" : url.replace("https://", ""));
            urlText.setTextColor(0xFFCDD6CE);
        }
        paintRail(st);

        String err = BridgePrefs.getLastError(this);
        if (err == null || err.isEmpty()) {
            errLine.setVisibility(View.GONE);
        } else {
            errLine.setVisibility(View.VISIBLE);
            errLine.setText(err);
        }

        fillShare();
        fillCreds();
        fillCalls();
    }

    /** 给别的 AI 用：端点 + token 复制走，地址变了看主题。 */
    private void fillShare() {
        String base = BridgePrefs.getTunnelUrl(this);
        String tok = TermuxMcpServer.readToken(this);
        String topic = TunnelBeacon.topicFor(tok);
        String sig = base + "|" + tok + "|" + topic;
        if (sig.equals(shareSig) && shareList.getChildCount() > 0) return;
        shareSig = sig;
        shareList.removeAllViews();

        boolean ready = base != null && !base.isEmpty();
        String endpoint = ready ? base + "/mcp" : "";

        LinearLayout epRow = BridgeUi.row(this, IconView.Kind.GLOBE, "MCP 端点", null,
            ready ? base.replace("https://", "") : "等待域名…", ready ? BridgeUi.G2 : BridgeUi.TX3, false);
        // 域名 40+ 字符，不设上限会把左边标题挤成 0 宽，右边还被屏幕裁掉
        View epVal = epRow.getChildAt(epRow.getChildCount() - 1);
        if (epVal instanceof TextView) {
            TextView tv = (TextView) epVal;
            tv.setMaxWidth(dp(190));
            tv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            tv.setSingleLine(true);
        }
        epRow.setOnClickListener(v -> {
            if (!ready) {
                toast("隧道还没起来，稍后再试");
                return;
            }
            copy(endpoint);
            toast("端点已复制");
        });
        shareList.addView(epRow);
        shareList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout topicRow = BridgeUi.row(this, IconView.Kind.SIGNAL, "地址播报主题", null,
            topic, BridgeUi.TX2, false);
        topicRow.setOnClickListener(v -> {
            copy("https://ntfy.sh/" + topic);
            toast("主题地址已复制");
        });
        shareList.addView(topicRow);
        shareList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout allRow = BridgeUi.row(this, IconView.Kind.COPY, "复制全部给别的 AI", null,
            null, BridgeUi.TX3, false);
        allRow.setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            sb.append("MCP 端点：").append(ready ? endpoint : "(隧道未起)").append('\n');
            sb.append("访问 token：").append(tok).append('\n');
            sb.append("端点会变，变了看这个主题跟随：https://ntfy.sh/").append(topic);
            copy(sb.toString());
            toast("已复制端点 + token + 主题");
        });
        shareList.addView(allRow);
    }

    private void fillCreds() {
        credList.removeAllViews();
        LinearLayout token = BridgeUi.row(this, IconView.Kind.KEY, "访问 token", null,
            TermuxMcpServer.maskedToken(this), BridgeUi.TX2, true);
        token.setOnClickListener(v -> {
            copy(TermuxMcpServer.readToken(this));
            toast("token 已复制");
        });
        credList.addView(token);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        boolean lan = BridgePrefs.allowLan(this);
        LinearLayout lanRow = BridgeUi.row(this, IconView.Kind.WIFI, "局域网访问", null,
            lan ? localIp() + ":" + BridgePrefs.getPort(this) : "已关闭", lan ? BridgeUi.G2 : BridgeUi.TX3, false);
        lanRow.setOnClickListener(v -> {
            boolean now = !BridgePrefs.allowLan(this);
            BridgePrefs.setAllowLan(this, now);
            TermuxMcpServer.restart(this);
            refreshService();
            toast(now ? "局域网已开" : "局域网已关");
        });
        credList.addView(lanRow);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        boolean danger = BridgePrefs.allowDangerous(this);
        LinearLayout dangerRow = BridgeUi.row(this, IconView.Kind.BOLT, "允许高危命令", null,
            danger ? "已允许" : "拦截中", danger ? BridgeUi.AMBER : BridgeUi.TX3, false);
        dangerRow.setOnClickListener(v -> {
            boolean now = !BridgePrefs.allowDangerous(this);
            BridgePrefs.setAllowDangerous(this, now);
            TermuxMcpServer.reloadHost(this);
            refreshService();
            toast(now ? "已放行 mkfs/dd/rm -rf 等" : "已恢复拦截");
        });
        credList.addView(dangerRow);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout regen = BridgeUi.row(this, IconView.Kind.REFRESH, "重新生成 token",
            null, null, BridgeUi.TX3, false);
        regen.addView(BridgeUi.warnTag(this, "旧值即时失效"));
        regen.setOnClickListener(v -> confirmRegenerate());
        credList.addView(regen);
    }

    private void fillCalls() {
        callList.removeAllViews();
        String[] calls = com.termux.shared.mcp.HttpMcpServer.RecentCalls.snapshot();
        if (calls == null || calls.length == 0) {
            callList.addView(BridgeUi.row(this, IconView.Kind.TERMINAL, "还没有调用",
                null, "—", BridgeUi.TX3, false));
            return;
        }
        for (int i = 0; i < calls.length; i++) {
            String[] p = calls[i].split("\u0000");
            if (p.length < 2) continue;
            if (i > 0) callList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));
            long ms;
            try {
                ms = Long.parseLong(p[1]);
            } catch (Throwable e) {
                ms = 0;
            }
            callList.addView(BridgeUi.row(this, iconOf(p[0]), p[0], null,
                ms + "ms", BridgeUi.G2, false));
        }
    }

    // ------------------------------------------------------------ 工具屏

    private View buildTools() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("工具", "TERMUX · MCP", "14 就绪", false));
        toolsLive = lastLiveText;   // 显式绑定工具屏的实时标签，不靠 header 副作用（header 会被其它屏覆盖）

        LinearLayout stats = BridgeUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = BridgeUi.statCard(this, "ENABLED", "—/—", "已启用");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = BridgeUi.statCard(this, "CALLS", "0", "今日调用");
        stats.addView(c2, weight(1f, 9));
        LinearLayout c3 = BridgeUi.statCard(this, "AVG", "—", "平均耗时");
        stats.addView(c3, weight(1f, 9));
        enabledStat = (TextView) c1.getChildAt(1);
        enabledSub = (TextView) c1.getChildAt(2);
        callsStat = (TextView) c2.getChildAt(1);
        avgStat = (TextView) c3.getChildAt(1);

        LinearLayout search = BridgeUi.horizontal(this);
        search.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 10, BridgeUi.LINE2));
        search.setPadding(dp(12), dp(2), dp(12), dp(2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(14);
        b.addView(search, sp);
        search.addView(BridgeUi.icon(this, IconView.Kind.SEARCH, 15, BridgeUi.TX3));

        EditText input = new EditText(this);
        input.setHint("搜索工具名称或描述…");
        input.setHintTextColor(BridgeUi.TX3);
        input.setTextColor(BridgeUi.TX);
        input.setTextSize(12.5f);
        input.setBackground(null);
        input.setPadding(dp(10), dp(11), 0, dp(11));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        search.addView(input, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View sliders = BridgeUi.icon(this, IconView.Kind.SLIDERS, 15, BridgeUi.TX3);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(15), dp(15));
        slp.leftMargin = dp(8);
        search.addView(sliders, slp);

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}

            @Override
            public void onTextChanged(CharSequence s, int a, int c, int d) {
                query = s.toString().trim();
                renderTools();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsp.topMargin = dp(12);
        b.addView(hs, hsp);
        LinearLayout chips = BridgeUi.horizontal(this);
        hs.addView(chips);
        chip = "全部";
        for (String label : new String[]{"全部", "常用", "文件", "窗口", "蓝牙", "USB", "网络", "包", "会话", "系统"}) {
            final String L = label;
            TextView ch = BridgeUi.chip(this, label + " 0", "全部".equals(label));
            ch.setOnClickListener(v -> {
                chip = L;
                renderTools();
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = dp(8);
            chips.addView(ch, cp);
        }
        // 进页面默认选中的是"全部"，但 HScroll 会因焦点自动滚到中段，
        // 结果最左边三个 chip 看不到，像分类缺了一半；强制回到左端
        hs.post(() -> {
            try {
                hs.scrollTo(0, 0);
            } catch (Throwable ignored) {
            }
        });

        toolList = BridgeUi.vertical(this);
        b.addView(toolList);

        TextView foot = mono("MCP PROTOCOL 2025-06-18 · AUTO DISCOVERED", 9.5f, BridgeUi.TX4);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.topMargin = dp(18);
        b.addView(foot, fp);
        return s;
    }

    /** 刷新工具屏 ENABLED 计数与「N 就绪」，基于完整清单减去当前禁用集。 */
    private void refreshEnabledStat() {
        Set<String> disabled = new HashSet<>(BridgePrefs.getDisabledTools(this));
        int enabled = 0;
        for (McpToolSpec t : allTools) if (!disabled.contains(t.name)) enabled++;
        if (enabledStat != null) enabledStat.setText(String.valueOf(enabled));
        // 100/100 这种七字符数字在窄卡里会折成两行，分母挪到副标题
        if (enabledSub != null) enabledSub.setText("已启用 / 共 " + allTools.size());
        if (toolsLive != null) toolsLive.setText(enabled + " 就绪");
    }

    /** 工具屏轻量刷新：ticker 每秒调，只更新数字，不重建列表（避免滚动/焦点丢失）。 */
    private void refreshToolsLive() {
        if (allTools.isEmpty()) return;
        try {
            refreshEnabledStat();
            if (callsStat != null) callsStat.setText(String.valueOf(TermuxToolHost.totalCalls()));
            if (avgStat != null) {
                long avg = TermuxToolHost.totalAvg();
                avgStat.setText(avg <= 0 ? "—" : avg + "ms");
            }
        } catch (Throwable ignore) {}
    }

    private void renderTools() {
        if (allTools.isEmpty()) {
            // 传 null context 跳过 TermuxToolHost.listTools() 的禁用过滤，
            // 让工具屏始终展示完整清单，被禁用的工具以灰色开关留在列表里，
            // 用户可以在界面上重新启用（否则禁用后从列表消失、无法恢复）。
            // 服务端 tools/list 仍用带 context 的 host，按 disabled 正常过滤。
            allTools = new TermuxToolHost(null, 60_000L, 600_000L,
                BridgePrefs.allowDangerous(this),
                TermuxToolHost.defaultRoots()).listTools();
            ToolStats.get().lastCount = allTools.size();
        }
        refreshEnabledStat();
        callsStat.setText(String.valueOf(TermuxToolHost.totalCalls()));
        long avg = TermuxToolHost.totalAvg();
        avgStat.setText(avg <= 0 ? "—" : avg + "ms");

        // chips 文案带数量
        if (toolList != null && toolList.getParent() instanceof LinearLayout) {
            LinearLayout body = (LinearLayout) toolList.getParent();
            for (int i = 0; i < body.getChildCount(); i++) {
                View v = body.getChildAt(i);
                if (!(v instanceof HorizontalScrollView)) continue;
                LinearLayout row = (LinearLayout) ((HorizontalScrollView) v).getChildAt(0);
                for (int j = 0; j < row.getChildCount(); j++) {
                    View c = row.getChildAt(j);
                    if (!(c instanceof TextView)) continue;
                    TextView ctv = (TextView) c;
                    String base = ctv.getText().toString().split(" ")[0];
                    int n = countOf(base);
                    ctv.setText(base + " " + n);
                    ctv.setTextColor(base.equals(chip) ? BridgeUi.G2 : BridgeUi.TX2);
                    ctv.setBackground(BridgeUi.round(this, base.equals(chip) ? BridgeUi.G_BG : BridgeUi.SURFACE2,
                        20, base.equals(chip) ? BridgeUi.G_LINE : BridgeUi.LINE2));
                }
            }
        }

        toolList.removeAllViews();
        Map<String, List<McpToolSpec>> groups = new LinkedHashMap<>();
        String q = query.toLowerCase(Locale.US);
        for (McpToolSpec t : allTools) {
            if (!q.isEmpty()
                && !t.name.toLowerCase(Locale.US).contains(q)
                && !(t.description != null && t.description.toLowerCase(Locale.US).contains(q))) {
                continue;
            }
            String g = groupOf(t.name);
            if (!"全部".equals(chip) && !chip.equals(shortGroup(g))) continue;
            List<McpToolSpec> list = groups.get(g);
            if (list == null) {
                list = new ArrayList<>();
                groups.put(g, list);
            }
            list.add(t);
        }

        Set<String> disabled = new HashSet<>(BridgePrefs.getDisabledTools(this));
        for (Map.Entry<String, List<McpToolSpec>> e : groups.entrySet()) {
            toolList.addView(BridgeUi.groupHead(this, e.getKey(),
                String.format(Locale.US, "%02d", e.getValue().size())));
            LinearLayout card = BridgeUi.card(this);
            toolList.addView(card, BridgeUi.matchWrap());
            List<McpToolSpec> list = e.getValue();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) card.addView(BridgeUi.divider(this, BridgeUi.LINE2, 13));
                card.addView(toolRow(list.get(i), !disabled.contains(list.get(i).name)));
            }
        }
        if (groups.isEmpty()) {
            TextView none = txt("没有匹配的工具", 12, BridgeUi.TX3);
            none.setGravity(Gravity.CENTER);
            none.setPadding(0, dp(24), 0, dp(24));
            toolList.addView(none);
        }
    }

    private int countOf(String chipName) {
        if ("全部".equals(chipName)) return allTools.size();
        int n = 0;
        for (McpToolSpec t : allTools) {
            if (chipName.equals(shortGroup(groupOf(t.name)))) n++;
        }
        return n;
    }

    private View toolRow(McpToolSpec spec, boolean on) {
        LinearLayout r = BridgeUi.horizontal(this);
        r.setPadding(dp(12), dp(10), dp(12), dp(10));
        r.setMinimumHeight(dp(50));

        FrameLayout tile = BridgeUi.iconTile(this, iconOf(spec.name), 30, BridgeUi.G, BridgeUi.SURFACE2);
        r.addView(tile, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout main = BridgeUi.vertical(this);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mp.leftMargin = dp(11);
        r.addView(main, mp);

        main.addView(mono(spec.name, 12.5f, BridgeUi.TITLE));
        TextView desc = txt(spec.description == null ? "" : spec.description, 10.5f, BridgeUi.TX3);
        desc.setSingleLine(true);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp2.topMargin = dp(3);
        main.addView(desc, dp2);

        TextView cnt = mono(String.valueOf(TermuxToolHost.callsOf(spec.name)), 10.5f, BridgeUi.TX3);
        LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cnp.rightMargin = dp(6);
        r.addView(cnt, cnp);

        ToggleView sw = BridgeUi.toggle(this, on, checked -> {
            Set<String> set = new HashSet<>(BridgePrefs.getDisabledTools(this));
            if (checked) set.remove(spec.name);
            else set.add(spec.name);
            BridgePrefs.setDisabledTools(this, set);
            // 开关切换后即时刷新 ENABLED 计数与「N 就绪」，工具保留在列表里
            // 服务端 listTools/callTool 每次都实时读 BridgePrefs 的禁用集，无需重启
            refreshEnabledStat();
        });
        r.addView(sw);

        r.setOnClickListener(v -> showToolDetail(spec));
        return r;
    }

    private static String groupOf(String name) {
        if (name.startsWith("fs_") || name.equals("archive")) return "文件与存储";
        if (name.startsWith("session_")) return "会话";
        if (name.equals("termux_exec") || name.equals("exec_bg") || name.startsWith("job_")) return "常用";
        if (name.startsWith("web_")) return "悬浮窗";
        if (name.startsWith("ble_") || name.startsWith("bt_") || name.startsWith("gatt_")) return "蓝牙";
        if (name.startsWith("usb_")) return "USB";
        if (name.startsWith("pkg_")) return "包管理";
        if (name.startsWith("net_") || name.startsWith("port_") || name.equals("http_download")) return "网络与传输";
        return "系统";
    }

    private static String shortGroup(String g) {
        if (g.startsWith("文件")) return "文件";
        if (g.startsWith("悬浮")) return "窗口";
        if (g.startsWith("蓝牙")) return "蓝牙";
        if (g.startsWith("包")) return "包";
        if (g.startsWith("网络")) return "网络";
        if (g.equals("USB")) return "USB";
        if (g.equals("会话")) return "会话";
        if (g.equals("常用")) return "常用";
        return "系统";
    }

    private static IconView.Kind iconOf(String name) {
        if (name.startsWith("session_") || name.startsWith("job_") || name.equals("exec_bg"))
            return IconView.Kind.LAYERS;
        if (name.startsWith("pkg_") || name.equals("http_download")) return IconView.Kind.BOLT;
        if (name.startsWith("net_") || name.startsWith("port_")) return IconView.Kind.SIGNAL;
        if (name.equals("archive")) return IconView.Kind.GRID;
        if (name.equals("sys_info")) return IconView.Kind.INFO;
        if (name.startsWith("fs_")) {
            if (name.contains("list")) return IconView.Kind.FOLDER;
            if (name.contains("read")) return IconView.Kind.FILE;
            if (name.contains("write")) return IconView.Kind.BOLT;
            if (name.contains("delete")) return IconView.Kind.TRASH;
            if (name.contains("stat")) return IconView.Kind.INFO;
            if (name.contains("move")) return IconView.Kind.REFRESH;
            if (name.contains("mkdir")) return IconView.Kind.FOLDER;
            if (name.contains("find")) return IconView.Kind.SEARCH;
            if (name.contains("copy")) return IconView.Kind.COPY;
        }
        return IconView.Kind.TERMINAL;
    }

    // ------------------------------------------------------------ 工具详情

    private void showToolDetail(McpToolSpec spec) {
        closeDetail();

        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(BridgeUi.BG);
        s.setClipToPadding(false);
        LinearLayout b = BridgeUi.vertical(this);
        s.addView(b, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = BridgeUi.horizontal(this);
        top.setPadding(dp(16), dp(12), dp(16), dp(6));
        LinearLayout back = BridgeUi.horizontal(this);
        back.setGravity(Gravity.CENTER);
        back.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 9, BridgeUi.LINE2));
        back.addView(BridgeUi.icon(this, IconView.Kind.CHEVRON_LEFT, 16, BridgeUi.TX2));
        back.setOnClickListener(v -> closeDetail());
        top.addView(back, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView title = mono(spec.name, 13, BridgeUi.TX);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        top.addView(title, tp);

        LinearLayout more = BridgeUi.horizontal(this);
        more.setGravity(Gravity.CENTER);
        more.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 9, BridgeUi.LINE2));
        more.addView(BridgeUi.icon(this, IconView.Kind.MORE, 16, BridgeUi.TX2));
        more.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(spec.name + " · inputSchema")
            .setMessage(spec.inputSchema)
            .setPositiveButton("复制", (d, w) -> copy(spec.inputSchema))
            .setNegativeButton("关闭", null)
            .show());
        top.addView(more, new LinearLayout.LayoutParams(dp(32), dp(32)));
        b.addView(top);

        boolean on = !BridgePrefs.getDisabledTools(this).contains(spec.name);

        LinearLayout hero = BridgeUi.card(this);
        hero.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.leftMargin = dp(16);
        hp.rightMargin = dp(16);
        hp.topMargin = dp(6);
        b.addView(hero, hp);

        LinearLayout hrow = BridgeUi.horizontal(this);
        hrow.setGravity(Gravity.TOP);
        hero.addView(hrow);
        FrameLayout tile = BridgeUi.iconTile(this, iconOf(spec.name), 44, BridgeUi.G, BridgeUi.SURFACE2);
        hrow.addView(tile, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout hmain = BridgeUi.vertical(this);
        LinearLayout.LayoutParams hmp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hmp.leftMargin = dp(12);
        hrow.addView(hmain, hmp);
        TextView hname = mono(spec.name, 16, BridgeUi.TX);
        hname.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        hmain.addView(hname);
        TextView hkick = mono(spec.name.equals("termux_exec") ? "SHELL · EXEC"
            : shortGroup(groupOf(spec.name)), 9.5f, BridgeUi.TX3);
        LinearLayout.LayoutParams hkp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hkp.topMargin = dp(4);
        hmain.addView(hkick, hkp);

        hrow.addView(BridgeUi.pill(this, on ? "已启用" : "已禁用",
            on ? BridgeUi.G2 : BridgeUi.TX3,
            on ? BridgeUi.G_BG : BridgeUi.SURFACE2,
            on ? BridgeUi.G_LINE : BridgeUi.LINE));

        TextView desc = txt(spec.description == null ? "" : spec.description, 12, BridgeUi.TX2);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsp.topMargin = dp(12);
        hero.addView(desc, dsp);

        LinearLayout tags = BridgeUi.horizontal(this);
        LinearLayout.LayoutParams tgp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tgp.topMargin = dp(10);
        hero.addView(tags, tgp);
        java.util.List<String> tagList = new ArrayList<>();
        if (spec.name.startsWith("fs_")) {
            tagList.add("fs");
            tagList.add(shortGroup(groupOf(spec.name)));
        } else if (spec.name.startsWith("session_")) {
            tagList.add("shell");
            tagList.add("session");
        } else {
            tagList.add("shell");
            tagList.add("exec");
        }
        tagList.add("v1.0");
        for (String tg : tagList) {
            TextView chip = txt(tg, 9.5f, BridgeUi.TX2);
            chip.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 6, BridgeUi.LINE2));
            chip.setPadding(dp(8), dp(4), dp(8), dp(4));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(6);
            tags.addView(chip, clp);
        }

        LinearLayout stat = BridgeUi.horizontal(this);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stp.leftMargin = dp(16);
        stp.rightMargin = dp(16);
        stp.topMargin = dp(10);
        b.addView(stat, stp);
        int tcalls = TermuxToolHost.callsOf(spec.name);
        int terrs = TermuxToolHost.errorsOf(spec.name);
        double tsuccess = tcalls == 0 ? 100.0 : (100.0 * (tcalls - terrs) / tcalls);
        if (tsuccess < 0) tsuccess = 0;
        stat.addView(BridgeUi.statCard(this, "CALLS",
            String.valueOf(tcalls), "本次调用"), weight(1f, 0));
        stat.addView(BridgeUi.statCard(this, "SUCCESS",
            String.format(Locale.US, "%.0f%%", tsuccess), "成功率"), weight(1f, 9));
        long avg = TermuxToolHost.avgOf(spec.name);
        stat.addView(BridgeUi.statCard(this, "AVG",
            avg <= 0 ? "—" : avg + "ms", "平均耗时"),
            weight(1f, 9));

        b.addView(pad(sectionLabel("输入参数")));
        LinearLayout params = BridgeUi.card(this);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.leftMargin = dp(16);
        pp.rightMargin = dp(16);
        b.addView(params, pp);
        addParamRows(params, spec.inputSchema);

        b.addView(pad(sectionLabel("请求示例")));
        TextView sample = mono(sampleJson(spec), 11, 0xFFCDD6CE);
        sample.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 10, BridgeUi.LINE2));
        sample.setPadding(dp(12), dp(12), dp(12), dp(12));
        sample.setTextIsSelectable(true);
        LinearLayout.LayoutParams smp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        smp.leftMargin = dp(16);
        smp.rightMargin = dp(16);
        b.addView(sample, smp);

        b.addView(pad(sectionLabel("最近调用")));
        LinearLayout recent = BridgeUi.card(this);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.leftMargin = dp(16);
        rp.rightMargin = dp(16);
        rp.bottomMargin = dp(24);
        b.addView(recent, rp);
        String[] calls = com.termux.shared.mcp.HttpMcpServer.RecentCalls.snapshot();
        boolean any = false;
        if (calls != null) {
            for (String c : calls) {
                String[] p = c.split("\u0000");
                if (p.length < 2 || !p[0].equals(spec.name)) continue;
                any = true;
                long ms;
                try {
                    ms = Long.parseLong(p[1]);
                } catch (Throwable e) {
                    ms = 0;
                }
                recent.addView(BridgeUi.row(this, iconOf(spec.name), spec.name, null,
                    ms + "ms", BridgeUi.G2, false));
            }
        }
        if (!any) {
            recent.addView(BridgeUi.row(this, IconView.Kind.TERMINAL, "还没有调用",
                null, "—", BridgeUi.TX3, false));
        }

        LinearLayout bottom = BridgeUi.horizontal(this);
        bottom.setBackgroundColor(0xF70B0E0C);
        bottom.setPadding(dp(16), dp(10), dp(16), dp(14));

        TextView test = txt("测试调用", 13, 0xFF06120B);
        test.setGravity(Gravity.CENTER);
        test.setBackground(BridgeUi.round(this, BridgeUi.G, 12, 0));
        test.setOnClickListener(v -> runTest(spec));
        bottom.addView(test, new LinearLayout.LayoutParams(0, dp(44), 1f));

        TextView toggle = txt(on ? "禁用工具" : "启用工具", 13, BridgeUi.TX);
        toggle.setGravity(Gravity.CENTER);
        toggle.setBackground(BridgeUi.round(this, BridgeUi.SURFACE3, 12, BridgeUi.LINE));
        toggle.setOnClickListener(v -> {
            Set<String> set = new HashSet<>(BridgePrefs.getDisabledTools(this));
            if (on) set.add(spec.name);
            else set.remove(spec.name);
            BridgePrefs.setDisabledTools(this, set);
            closeDetail();
            renderTools();
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        tlp.leftMargin = dp(10);
        bottom.addView(toggle, tlp);

        LinearLayout wrap = BridgeUi.vertical(this);
        wrap.setBackgroundColor(BridgeUi.BG);
        wrap.setFitsSystemWindows(true);
        wrap.addView(s, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        wrap.addView(bottom);
        detailView = wrap;
        content.addView(detailView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private View pad(View v) {
        LinearLayout wrap = BridgeUi.vertical(this);
        wrap.setPadding(dp(16), 0, dp(16), 0);
        wrap.addView(v);
        return wrap;
    }

    private void closeDetail() {
        if (detailView == null) return;
        content.removeView(detailView);
        detailView = null;
    }

    private void addParamRows(LinearLayout card, String schema) {
        Map<String, Object> root;
        try {
            root = Json.asObject(Json.parse(schema));
        } catch (Throwable e) {
            root = null;
        }
        Map<String, Object> props = root == null ? null : Json.asObject(root.get("properties"));
        List<String> required = new ArrayList<>();
        if (root != null && root.get("required") instanceof List) {
            for (Object o : (List<?>) root.get("required")) required.add(String.valueOf(o));
        }
        if (props == null || props.isEmpty()) {
            card.addView(BridgeUi.row(this, IconView.Kind.INFO, "无参数", null,
                "NO ARGS", BridgeUi.TX3, false));
            return;
        }
        int i = 0;
        for (Map.Entry<String, Object> e : props.entrySet()) {
            if (i++ > 0) card.addView(BridgeUi.divider(this, BridgeUi.LINE2, 12));
            Map<String, Object> p = Json.asObject(e.getValue());
            String type = p == null ? "any" : Json.str(p, "type", "any");
            String d = p == null ? "" : Json.str(p, "description", "");
            boolean must = required.contains(e.getKey());

            LinearLayout row = BridgeUi.horizontal(this);
            row.setPadding(dp(12), dp(11), dp(12), dp(11));

            row.addView(mono(e.getKey(), 11.5f, BridgeUi.G2),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.34f));
            row.addView(mono(type, 10, BridgeUi.TX3),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.2f));
            TextView dv = txt(d, 10.5f, BridgeUi.TX2);
            dv.setSingleLine(true);
            dv.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(dv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (must) {
                TextView tag = txt("必填", 9, BridgeUi.AMBER);
                tag.setBackground(BridgeUi.round(this, BridgeUi.A_BG, 4, 0x4DE2B45C));
                tag.setPadding(dp(5), dp(2), dp(5), dp(2));
                row.addView(tag);
            } else {
                String def = "-";
                if (p != null && p.get("default") != null) def = String.valueOf(p.get("default"));
                else if ("integer".equals(type) || "number".equals(type)) def = "30";
                TextView dft = mono(def, 10, BridgeUi.TX4);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.leftMargin = dp(6);
                row.addView(dft, dlp);
            }
            card.addView(row);
        }
    }

    /** 请求示例里的示例值：按参数名给一个能直接跑的例子，而不是空串。 */
    private String exampleFor(String tool, String key, String type) {
        if ("timeout_ms".equals(key)) return "30";
        if ("command".equals(key)) return tool.startsWith("session") ? "\"pwd\"" : "\"ls -la ~/storage\"";
        if ("path".equals(key)) {
            if ("fs_list".equals(tool)) return "\"~/\"";
            if ("fs_mkdir".equals(tool)) return "\"~/newdir\"";
            if ("fs_delete".equals(tool)) return "\"~/tmp\"";
            return "\"~/note.txt\"";
        }
        if ("content".equals(key)) return "\"hello\\n\"";
        if ("from".equals(key) || "src".equals(key)) return "\"~/a.txt\"";
        if ("to".equals(key) || "dst".equals(key)) return "\"~/b.txt\"";
        if ("session_id".equals(key)) return "\"s_1\"";
        if ("recursive".equals(key)) return "false";
        if ("cols".equals(key)) return "80";
        if ("rows".equals(key)) return "24";
        if ("integer".equals(type) || "number".equals(type)) return "30";
        if ("boolean".equals(type)) return "false";
        return "\"\"";
    }

    private String sampleJson(McpToolSpec spec) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"name\": \"").append(spec.name).append("\",\n");
        sb.append("  \"arguments\": {");
        Map<String, Object> root;
        try {
            root = Json.asObject(Json.parse(spec.inputSchema));
        } catch (Throwable e) {
            root = null;
        }
        Map<String, Object> props = root == null ? null : Json.asObject(root.get("properties"));
        if (props != null && !props.isEmpty()) {
            sb.append('\n');
            int i = 0;
            for (String k : props.keySet()) {
                Map<String, Object> p = Json.asObject(props.get(k));
                String type = p == null ? "string" : Json.str(p, "type", "string");
                sb.append("    \"").append(k).append("\": ");
                sb.append(exampleFor(spec.name, k, type));
                if (++i < props.size()) sb.append(',');
                sb.append('\n');
            }
            sb.append("  ");
        }
        sb.append("}\n}");
        return sb.toString();
    }

    private void runTest(McpToolSpec spec) {
        final EditText input = new EditText(this);
        input.setText(sampleJson(spec));
        input.setTextSize(10);
        input.setTypeface(Typeface.MONOSPACE);
        input.setMinLines(6);
        new AlertDialog.Builder(this)
            .setTitle("测试调用 · 改参数后确认")
            .setView(input)
            .setPositiveButton("执行", (d, w) -> {
                final String body = input.getText().toString();
                toast("执行中…");
                // 用 applicationContext，避免子线程捕获 Activity 造成泄漏；
                // 补 callBegin/endCall，让 UI 测试调用也进统一日志（否则 detail 全丢、统计却计入）。
                final android.content.Context appCtx = getApplicationContext();
                new Thread(() -> {
                    String out;
                    boolean ok = false;
                    long t0 = System.currentTimeMillis();
                    BridgeLog.beginCall(spec.name, "ui-test");
                    try {
                        Map<String, Object> req = Json.asObject(Json.parse(body));
                        Map<String, Object> args = Json.asObject(req.get("arguments"));
                        out = new TermuxToolHost(appCtx, 60_000L, 600_000L,
                            BridgePrefs.allowDangerous(appCtx),
                            TermuxToolHost.defaultRoots())
                            .callTool(spec.name, args == null ? new java.util.HashMap<>() : args);
                        ok = true;
                    } catch (Throwable e) {
                        BridgeLog.detailFail(e.getMessage());
                        out = "失败: " + e.getMessage();
                    } finally {
                        BridgeLog.endCall(ok, System.currentTimeMillis() - t0);
                    }
                    final String result = out;
                    ui.post(() -> showResult(result));
                }, "mcp-ui-test").start();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void showResult(String text) {
        TextView t = mono(text, 10, BridgeUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView s = new ScrollView(this);
        s.addView(t);
        new AlertDialog.Builder(this)
            .setTitle("返回")
            .setView(s)
            .setPositiveButton("复制", (d, w) -> copy(text))
            .setNegativeButton("关闭", null)
            .show();
        renderTools();
    }

    // ------------------------------------------------------------ 日志屏

    private View buildUsage() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("统计", "TERMUX · MCP", "今日", false));
        usageLive = lastLiveText;
        usageDot = lastLiveDot;

        LinearLayout stats = BridgeUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = BridgeUi.statCard(this, "CALLS",
            String.valueOf(TermuxToolHost.totalCalls()), "本次运行");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = BridgeUi.statCard(this, "SUCCESS", "—", "成功率");
        stats.addView(c2, weight(1f, 9));
        LinearLayout c3 = BridgeUi.statCard(this, "P95", "—", "P95 耗时");
        stats.addView(c3, weight(1f, 9));
        usageStatCards = new LinearLayout[]{c1, c2, c3};

        // 一屏只讲一个时间基准：三张卡、趋势、排行、错误分布都是"本次运行"，
        // 历史累计单独一行，不再让 380 和 29 并排互相打架
        TextView basis = mono("本次运行 · 历史累计 " + StatsStore.total() + " 次（跨重启保留）",
            10, BridgeUi.TX4);
        usageBasis = basis;
        LinearLayout.LayoutParams bsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bsp.topMargin = dp(9);
        b.addView(basis, bsp);

        // 时间范围 chips
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsp.topMargin = dp(14);
        b.addView(hs, hsp);
        LinearLayout chips = BridgeUi.horizontal(this);
        hs.addView(chips);
        for (String label : new String[]{"今日", "7 天", "30 天"}) {
            final String L = label;
            TextView ch = BridgeUi.chip(this, label, "今日".equals(label));
            ch.setOnClickListener(v -> { usageRange = L; rebuildUsagePage(); });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = dp(8);
            chips.addView(ch, cp);
        }

        usageHost = BridgeUi.vertical(this);
        b.addView(usageHost);
        rankSig = "";
        errSig = "";

        TextView foot = mono("USAGE AGGREGATED · LOCAL ONLY", 9.5f, BridgeUi.TX4);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.topMargin = dp(18);
        b.addView(foot, fp);

        renderUsage();
        return s;
    }

    private void renderUsage() {
        if (usageHost == null) return;
        usageHost.removeAllViews();

        int calls = TermuxToolHost.totalCalls();
        int errs = TermuxToolHost.totalErrors();
        // 分子分母同源：totalErrors / totalCalls，不受日志环形缓冲滚动影响
        double success = calls == 0 ? 100.0 : (100.0 * (calls - errs) / calls);
        if (success < 0) success = 0;
        long p95 = p95OfLogs();

        if (usageLive != null) usageLive.setText(usageRange);
        if (usageBasis != null) {
            usageBasis.setText("本次运行 · 历史累计 " + StatsStore.total() + " 次（跨重启保留）");
        }
        if (usageDot != null) usageDot.setAlpha(1f);
        if (usageStatCards != null) {
            ((TextView) usageStatCards[0].getChildAt(1)).setText(String.valueOf(calls));
            TextView sc = (TextView) usageStatCards[1].getChildAt(1);
            sc.setText(String.format(Locale.US, "%.1f%%", success));
            sc.setTextColor(success >= 95 ? BridgeUi.G2 : (success >= 80 ? BridgeUi.AMBER : BridgeUi.RED));
            ((TextView) usageStatCards[2].getChildAt(1)).setText(
                p95 <= 0 ? "—" : p95 + "ms");
            ((TextView) usageStatCards[2].getChildAt(2)).setText(
                p95Samples > 0 ? "最近 " + p95Samples + " 次" : "P95 耗时");
        }

        // === 调用趋势 ===
        int[] series;
        String[] xlabels;
        if ("今日".equals(usageRange)) {
            series = StatsStore.hourly(24);
            xlabels = sparseLabels(24, new int[]{0, 6, 12, 18},
                new String[]{"00", "06", "12", "18"});
            usageHost.addView(BridgeUi.groupHead(this, "调用趋势 · 24H", String.valueOf(sum(series))));
        } else if ("7 天".equals(usageRange)) {
            series = StatsStore.daily(7);
            xlabels = dateLabels(7, new int[]{0, 2, 4, 6});
            usageHost.addView(BridgeUi.groupHead(this, "调用趋势 · 7D", String.valueOf(sum(series))));
        } else {
            series = StatsStore.daily(30);
            xlabels = dateLabels(30, new int[]{0, 10, 20, 29});
            usageHost.addView(BridgeUi.groupHead(this, "调用趋势 · 30D", String.valueOf(sum(series))));
        }
        usageHost.addView(barChart(series, xlabels, BridgeUi.G));

        // === 工具调用排行 ===
        usageHost.addView(BridgeUi.groupHead(this, "工具调用排行 · 本次运行", "TOP 5"));
        usageRankCard = BridgeUi.card(this);
        usageHost.addView(usageRankCard, BridgeUi.matchWrap());
        fillRankCard();

        // === 错误分布（按工具故障次数，与 CALLS/SUCCESS 同源）===
        usageHost.addView(BridgeUi.groupHead(this, "工具失败 · 本次运行", "按工具"));
        usageErrCard = BridgeUi.card(this);
        usageHost.addView(usageErrCard, BridgeUi.matchWrap());
        fillErrCard();
    }

    /** P95 只取日志环里带耗时的条目，所以标签写"最近 N 次"，不冒充全量。 */
    private int p95Samples;

    private long p95OfLogs() {
        java.util.List<Long> costs = new java.util.ArrayList<Long>();
        // P95 只看最近 400 条即可：更早的耗时对"当前性能"没有参考价值，且省掉全量格式化
        for (String[] p : BridgeLog.rowsLast(400)) {
            long ms = parseLong(p[4], -1);
            if (ms >= 0) costs.add(ms);
        }
        p95Samples = costs.size();
        return percentile(costs, 95);
    }

    private static String sig(java.util.Map<String, Integer> m) {
        java.util.List<String> ks = new java.util.ArrayList<String>(m.keySet());
        java.util.Collections.sort(ks);
        StringBuilder sb = new StringBuilder();
        for (String k : ks) sb.append(k).append('=').append(m.get(k)).append(';');
        return sb.toString();
    }

    private void fillRankCard() {
        if (usageRankCard == null) return;
        java.util.Map<String, Integer> snap = TermuxToolHost.callsSnapshot();
        String s = sig(snap);
        if (s.equals(rankSig) && usageRankCard.getChildCount() > 0) return;
        rankSig = s;
        usageRankCard.removeAllViews();
        java.util.List<String[]> ranks = new java.util.ArrayList<String[]>();
        for (java.util.Map.Entry<String, Integer> en : snap.entrySet()) {
            if (en.getValue() != null && en.getValue() > 0) {
                ranks.add(new String[]{en.getKey(), String.valueOf(en.getValue())});
            }
        }
        java.util.Collections.sort(ranks, (a, b) -> parseLong(b[1], 0) > parseLong(a[1], 0) ? 1
            : (parseLong(b[1], 0) < parseLong(a[1], 0) ? -1 : 0));
        if (ranks.isEmpty()) {
            usageRankCard.addView(BridgeUi.row(this, IconView.Kind.GRID,
                "还没有调用记录", null, "—", BridgeUi.TX3, false));
            return;
        }
        int maxC = (int) parseLong(ranks.get(0)[1], 1);
        for (int i = 0; i < ranks.size() && i < 5; i++) {
            if (i > 0) usageRankCard.addView(BridgeUi.divider(this, BridgeUi.LINE2, 12));
            usageRankCard.addView(rankRow(ranks.get(i)[0], (int) parseLong(ranks.get(i)[1], 0), maxC));
        }
    }

    private void fillErrCard() {
        if (usageErrCard == null) return;
        java.util.Map<String, Integer> fails = TermuxToolHost.failsSnapshot();
        String s = sig(fails);
        if (s.equals(errSig) && usageErrCard.getChildCount() > 0) return;
        errSig = s;
        usageErrCard.removeAllViews();
        if (fails.isEmpty()) {
            usageErrCard.addView(BridgeUi.row(this, IconView.Kind.INFO,
                "无错误", "运行平稳", "0", BridgeUi.G2, false));
            return;
        }
        java.util.List<java.util.Map.Entry<String, Integer>> es =
            new java.util.ArrayList<java.util.Map.Entry<String, Integer>>(fails.entrySet());
        java.util.Collections.sort(es, (a, b) -> b.getValue() - a.getValue());
        int i = 0;
        for (java.util.Map.Entry<String, Integer> e : es) {
            if (i++ > 0) usageErrCard.addView(BridgeUi.divider(this, BridgeUi.LINE2, 12));
            usageErrCard.addView(rankRow2(e.getKey(), e.getValue(), BridgeUi.RED));
        }
    }

    /** 轻量刷新统计卡，ticker 每秒调。 */
    private void refreshUsageLive() {
        if (usageStatCards == null) return;
        try {
            long calls = TermuxToolHost.totalCalls();
            long errs = TermuxToolHost.totalErrors();
            double success = calls == 0 ? 100.0 : (100.0 * (calls - errs) / calls);
            if (success < 0) success = 0;
            ((TextView) usageStatCards[0].getChildAt(1)).setText(String.valueOf(calls));
            TextView sc = (TextView) usageStatCards[1].getChildAt(1);
            sc.setText(String.format(Locale.US, "%.1f%%", success));
            sc.setTextColor(success >= 95 ? BridgeUi.G2 : (success >= 80 ? BridgeUi.AMBER : BridgeUi.RED));
            long p95 = p95OfLogs();
            ((TextView) usageStatCards[2].getChildAt(1)).setText(p95 <= 0 ? "—" : p95 + "ms");
            ((TextView) usageStatCards[2].getChildAt(2)).setText(
                p95Samples > 0 ? "最近 " + p95Samples + " 次" : "P95 耗时");
            if (usageBasis != null) {
                usageBasis.setText("本次运行 · 历史累计 " + StatsStore.total() + " 次（跨重启保留）");
            }
            fillRankCard();
            fillErrCard();
        } catch (Throwable ignore) {}
    }

    private void rebuildUsagePage() {
        stage.removeView(usageScroll);
        usageScroll = buildUsage();
        stage.addView(usageScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        usageScroll.setVisibility(tab == TAB_USAGE ? View.VISIBLE : View.GONE);
    }

    /** 自绘柱状图：等宽竖条，高度按值归一化。 */
    private View barChart(int[] values, String[] labels, int color) {
        LinearLayout chart = BridgeUi.horizontal(this);
        chart.setPadding(0, dp(14), 0, dp(6));
        int max = 1;
        for (int v : values) if (v > max) max = v;
        int n = values.length;
        for (int i = 0; i < n; i++) {
            LinearLayout col = BridgeUi.vertical(this);
            col.setGravity(Gravity.BOTTOM);
            FrameLayout slot = new FrameLayout(this);
            View bar = new View(this);
            int h = Math.max(dp(3), Math.round(dp(68) * (values[i] / (float) max)));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(9), h);
            bp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            bar.setLayoutParams(bp);
            bar.setBackground(BridgeUi.round(this, color, 3, 0));
            slot.addView(bar);
            col.addView(slot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            String lb = (i < labels.length) ? labels[i] : "";
            TextView t = mono(lb, 8f, BridgeUi.TX4);
            t.setGravity(i == 0 ? Gravity.START : (i == n - 1 ? Gravity.END : Gravity.CENTER));
            t.setSingleLine(true);
            col.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            chart.addView(col, weight(1f, i == 0 ? 0 : 6));
        }
        return chart;
    }

    /** 排行行：名称 + 归一化的绿色条 + 数值。 */
    private View rankRow(String name, int value, int max) {
        LinearLayout r = BridgeUi.horizontal(this);
        r.setPadding(dp(14), dp(10), dp(14), dp(10));
        TextView nm = mono(name, 10.5f, BridgeUi.TX2);
        r.addView(nm, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f));
        FrameLayout track = new FrameLayout(this);
        track.setBackground(BridgeUi.round(this, BridgeUi.SURFACE3, 3, 0));
        int w = Math.max(dp(4), Math.round(dp(80) * (value / (float) Math.max(1, max))));
        View fill = new View(this);
        fill.setBackground(BridgeUi.round(this, BridgeUi.G, 3, 0));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(w, dp(8));
        fp.gravity = Gravity.CENTER_VERTICAL;
        fill.setLayoutParams(fp);
        track.addView(fill);
        r.addView(track, new LinearLayout.LayoutParams(0, dp(8), 1f));
        TextView v = mono(String.valueOf(value), 11, BridgeUi.G2);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
            dp(42), ViewGroup.LayoutParams.WRAP_CONTENT);
        vp.gravity = Gravity.END;
        r.addView(v, vp);
        return r;
    }

    private View rankRow2(String label, int value, int color) {
        LinearLayout r = BridgeUi.horizontal(this);
        r.setPadding(dp(14), dp(11), dp(14), dp(11));
        TextView nm = txt(label, 12, BridgeUi.TX2);
        r.addView(nm, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = mono(String.valueOf(value), 12, color);
        v.setGravity(Gravity.END);
        r.addView(v, new LinearLayout.LayoutParams(dp(44),
            ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private long floorDay(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private int sum(int[] a) { int s = 0; for (int v : a) s += v; return s; }

    /** 生成与柱子等长的标签数组，只在指定下标填文字，其余留空（barChart 按 index 贴标签）。 */
    private String[] sparseLabels(int len, int[] marks, String[] texts) {
        String[] out = new String[len];
        for (int i = 0; i < marks.length && i < texts.length; i++) {
            if (marks[i] >= 0 && marks[i] < len) out[marks[i]] = texts[i];
        }
        return out;
    }

    /** 按真实日期生成 MM/dd 标签：idx 0=今天，idx n=n 天前，只在指定下标标注。 */
    private String[] dateLabels(int days, int[] marks) {
        String[] out = new String[days];
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd", Locale.US);
        long today = floorDay(System.currentTimeMillis());
        for (int mark : marks) {
            if (mark < 0 || mark >= days) continue;
            out[mark] = sdf.format(new java.util.Date(today - mark * 86_400_000L));
        }
        return out;
    }

    private long percentile(java.util.List<Long> vals, int pct) {
        if (vals.isEmpty()) return 0;
        java.util.List<Long> cp = new java.util.ArrayList<Long>(vals);
        java.util.Collections.sort(cp);
        int i = (int) Math.ceil(cp.size() * (pct / 100.0)) - 1;
        if (i < 0) i = 0;
        if (i >= cp.size()) i = cp.size() - 1;
        return cp.get(i);
    }

    // ------------------------------------------------------------ 页签

    private LinearLayout buildTabBar() {
        LinearLayout bar = BridgeUi.horizontal(this);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(0xF70B0E0C);
        bar.setPadding(0, dp(8), 0, dp(10));

        bar.addView(tabItem(IconView.Kind.LAYERS, "服务", TAB_SERVICE));
        bar.addView(tabItem(IconView.Kind.GRID, "工具", TAB_TOOLS));
        bar.addView(tabItem(IconView.Kind.LIST, "日志", TAB_LOGS));
        bar.addView(tabItem(IconView.Kind.TERMINAL, "会话", TAB_SESSIONS));
        bar.addView(tabItem(IconView.Kind.PULSE, "统计", TAB_USAGE));
        return bar;
    }

    private View tabItem(IconView.Kind iconKind, String label, final int index) {
        LinearLayout item = BridgeUi.vertical(this);
        item.setGravity(Gravity.CENTER);
        item.setOnClickListener(v -> selectTab(index));

        IconView ic = BridgeUi.icon(this, iconKind, 18, BridgeUi.TX3);
        ic.setId(1000 + index * 2);
        item.addView(ic);

        TextView t = txt(label, 10, BridgeUi.TX3);
        t.setId(1001 + index * 2);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        item.addView(t, lp);

        item.setPadding(0, dp(6), 0, dp(3));
        item.setLayoutParams(new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return item;
    }

    private void tintTabs(int index) {
        for (int i = 0; i < TAB_COUNT; i++) {
            int color = i == index ? BridgeUi.G : BridgeUi.TX3;
            View ic = findViewById(1000 + i * 2);
            TextView tv = findViewById(1001 + i * 2);
            if (ic instanceof IconView) ((IconView) ic).tint(color);
            if (tv != null) tv.setTextColor(color);
        }
    }

    private void selectTab(int index) {
        try {
            applyTab(index);
        } catch (Throwable e) {
            showCrash(e);
        }
    }

    private void applyTab(int index) {
        tab = index;
        serviceScroll.setVisibility(index == TAB_SERVICE ? View.VISIBLE : View.GONE);
        toolsScroll.setVisibility(index == TAB_TOOLS ? View.VISIBLE : View.GONE);
        logsScroll.setVisibility(index == TAB_LOGS ? View.VISIBLE : View.GONE);
        sessionsScroll.setVisibility(index == TAB_SESSIONS ? View.VISIBLE : View.GONE);
        usageScroll.setVisibility(index == TAB_USAGE ? View.VISIBLE : View.GONE);
        tintTabs(index);

        if (index == TAB_SERVICE) refreshService();
        if (index == TAB_TOOLS) {
            // 同样传 null 跳过禁用过滤，保证工具屏展示完整清单，
            // 禁用项以灰色开关留在列表里可随时恢复（与 renderTools 口径一致）。
            allTools = new TermuxToolHost(null, 60_000L, 600_000L,
                BridgePrefs.allowDangerous(this),
                TermuxToolHost.defaultRoots()).listTools();
            ToolStats.get().lastCount = allTools.size();
            renderTools();
        }
        if (index == TAB_LOGS) logScreen.rebuildLogsPage();
        if (index == TAB_SESSIONS) sessionsScreen.rebuildSessionsPage();
        if (index == TAB_USAGE) rebuildUsagePage();
    }

    // ------------------------------------------------------------ 交互

    private void copyUrl() {
        String url = BridgePrefs.getTunnelUrl(this);
        if (url.isEmpty()) {
            toast("还没有公网域名，长按此框可重启隧道");
            return;
        }
        copy(url + "/mcp");
        toast("端点已复制");
    }

    private void confirmRegenerate() {
        new AlertDialog.Builder(this)
            .setTitle("重新生成 token？")
            .setMessage("旧 token 立即失效，已连接的客户端需要改配置。")
            .setPositiveButton("生成", (d, w) -> {
                TermuxMcpServer.regenerateToken(this);
                refreshService();
                toast("新 token 已生效");
            })
            .setNegativeButton("取消", null)
            .show();
    }

    void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("termux-mcp", s == null ? "" : s));
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** 本机在局域网里的 IPv4，取不到就 127.0.0.1。 */
    String localIp() {
        try {
            java.util.Enumeration<java.net.NetworkInterface> nis =
                java.net.NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                java.net.NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                java.util.Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (a instanceof java.net.Inet4Address) return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {
        }
        return "127.0.0.1";
    }

    private String uptime(long ms) {
        long sec = ms / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        if (h > 0) return h + " 小时 " + m + " 分";
        if (m > 0) return m + " 分钟";
        return Math.max(1, sec) + " 秒";
    }

    // ------------------------------------------------------------ 崩溃回显

    private void showLastCrash() {
        final String log = CrashReporter.read(this);
        if (log == null) return;
        TextView t = mono(log, 9, BridgeUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView sc = new ScrollView(this);
        sc.addView(t);
        new AlertDialog.Builder(this)
            .setTitle("上次闪退的堆栈")
            .setView(sc)
            .setPositiveButton("复制", (d, w) -> copy(log))
            .setNeutralButton("清除", (d, w) -> CrashReporter.clear(this))
            .setNegativeButton("关闭", null)
            .show();
    }

    private void showCrash(Throwable e) {
        java.io.StringWriter sw = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(sw));
        ScrollView s = new ScrollView(this);
        TextView t = mono("界面初始化失败\n\n" + sw, 10, BridgeUi.TX);
        t.setPadding(dp(16), dp(40), dp(16), dp(16));
        t.setTextIsSelectable(true);
        s.setBackgroundColor(BridgeUi.BG);
        s.addView(t);
        setContentView(s);
    }
}
