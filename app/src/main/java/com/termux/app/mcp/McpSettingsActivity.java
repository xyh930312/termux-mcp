package com.termux.app.mcp;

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
public final class McpSettingsActivity extends Activity {

    private static final int TAB_SERVICE = 0;
    private static final int TAB_TOOLS = 1;
    private static final int TAB_LOGS = 2;
    private static final int TAB_SESSIONS = 3;
    private static final int TAB_USAGE = 4;

    private int tab = TAB_SERVICE;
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
                if (!paused) maybeRenderLogs();
            } else if (now - lastTickAt[tab] >= 2000L) {
                // 其余页的刷新都带 removeAllViews，1 秒一次纯属浪费，降到 2 秒
                lastTickAt[tab] = now;
                if (tab == TAB_SERVICE) refreshService();
                else if (tab == TAB_TOOLS) refreshToolsLive();
                else if (tab == TAB_SESSIONS) refreshSessionsLive();
                else if (tab == TAB_USAGE) refreshUsageLive();
            }
            ui.postDelayed(this, 1000);
        }
    };

    private FrameLayout content;
    private LinearLayout screen;
    private FrameLayout stage;
    private View serviceScroll;
    private View toolsScroll;
    private View logsScroll;
    private View sessionsScroll;
    private View usageScroll;
    private View detailView;

    // 服务屏
    private final List<TextView> liveTexts = new ArrayList<>();
    private final List<View> liveDots = new ArrayList<>();
    private TextView ovEndpoint;
    private TextView ovMeta;
    private McpSparkView spark;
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
    private List<McpToolSpec> allTools = new ArrayList<>();
    private String query = "";
    private String chip = "全部";
    private TextView toolsLive;
    private View lastLiveBox;
    private TextView lastLiveText;
    private View lastLiveDot;
    private TextView logsLive;
    private View logsDot;
    private TextView enabledStat;
    private TextView enabledSub;
    private TextView callsStat;
    private TextView avgStat;

    // 日志屏
    private RecyclerView logHost;
    private LogAdapter logAdapter;
    private java.util.List<CrashFiles.Item> sceneItems = new java.util.ArrayList<>();
    /** RecyclerView 行视图构建宿主：把适配器的 Item 映射回既有视图构建方法。 */
    private final LogAdapter.Host logViewHost = (item, position) -> {
        switch (item.type) {
            case LogAdapter.GROUP: { // 一个分钟分组：头 + 卡片 + 行 + 分隔线
                LinearLayout wrap = McpUi.vertical(this);
                wrap.addView(dayHeader(item.rows.get(0)[0], position));
                LinearLayout card = McpUi.card(this);
                wrap.addView(card, McpUi.matchWrap());
                for (int i = 0; i < item.rows.size(); i++) {
                    if (i > 0) card.addView(McpUi.divider(this, McpUi.LINE2, 12));
                    card.addView(logRow(item.rows.get(i)));
                }
                return wrap;
            }
            case LogAdapter.SCENE: { // 崩溃现场卡：rows[0][0] 是 sceneItems 下标
                int idx = (int) parseLong(item.rows.get(0)[0], -1);
                if (idx < 0 || idx >= sceneItems.size()) return null;
                LinearLayout card = McpUi.card(this);
                card.addView(sceneRow(sceneItems.get(idx)));
                return card;
            }
            case LogAdapter.TAIL: { // 尾部提示
                LinearLayout tail = McpUi.card(this);
                tail.setPadding(dp(14), dp(12), dp(14), dp(12));
                TextView t = txt(item.rows.get(0)[0], 10.5f, McpUi.TX4);
                t.setLineSpacing(dp(3), 1f);
                tail.addView(t);
                return tail;
            }
            case LogAdapter.EMPTY: { // 空态
                LinearLayout empty = McpUi.card(this);
                empty.addView(McpUi.row(this, McpIconView.Kind.LIST,
                    item.rows.get(0)[0], item.rows.get(0)[1], "—", McpUi.TX3, false));
                return empty;
            }
            default:
                return null;
        }
    };
    /** 来源：桥（BridgeLog）/ 系统（logcat 本进程）。 */
    private String logSource = "桥";
    private LinearLayout logSourceRow;
    /** 增量渲染的脏检查：上一次渲染到哪个 seq、什么时候渲染的。 */
    private long lastRenderedSeq = -1;
    private long lastRenderAt = 0;
    private final java.util.Set<String> expandedLogs = new java.util.HashSet<>();
    private LinearLayout logChipRow;
    private boolean paused;
    private boolean follow = true;
    private String[][] frozenRows;
    /** 系统日志解析结果缓存：logcat 源(cacheAt)没变就不重复跑正则+聚合。 */
    private long sysParsedAt = -1;
    private String[][] sysParsedRows;
    private String levelFilter = "全部";
    /** 日志页关键字搜索：只筛消息和元信息，不改数据源。 */
    private EditText logSearch;
    private String searchKey = "";
    private final Runnable logSearchRun = () -> {
        if (logHost != null) renderLogRows();
    };

    // 会话屏
    private LinearLayout sessHost;
    private LinearLayout[] sessStatCards;
    private TextView sessLive;
    private View sessDot;
    private String sessFilter = "全部";

    // 统计屏
    private LinearLayout usageHost;
    private LinearLayout[] usageStatCards;
    private TextView usageBasis;
    private LinearLayout usageRankCard;
    private LinearLayout usageErrCard;
    private String rankSig = "";
    /** 上一次真正画到屏幕上的那批条目：复制要拿"所见"，不是拿全量。 */
    private String lastRenderedText = "";
    private String lastRenderedSource = "";
    private String errSig = "";
    private TextView usageLive;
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
        getWindow().setStatusBarColor(McpUi.BG);
        getWindow().setNavigationBarColor(McpUi.BG);

        content = new FrameLayout(this);
        content.setBackgroundColor(McpUi.BG);

        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(McpUi.BG);
        screen.setFitsSystemWindows(true);
        content.addView(screen, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        stage = new FrameLayout(this);
        screen.addView(stage, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        serviceScroll = buildService();
        toolsScroll = buildTools();
        logsScroll = buildLogs();
        sessionsScroll = buildSessions();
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

    private int dp(float v) {
        return McpUi.dp(this, v);
    }

    private TextView txt(String s, float size, int color) {
        return McpUi.text(this, s, size, color);
    }

    private TextView mono(String s, float size, int color) {
        return McpUi.monoText(this, s, size, color);
    }

    private ScrollView page() {
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(McpUi.BG);
        s.setClipToPadding(false);
        s.setVerticalScrollBarEnabled(false);
        s.setPadding(dp(20), dp(6), dp(20), dp(24));
        return s;
    }

    private LinearLayout body(ScrollView s) {
        LinearLayout b = McpUi.vertical(this);
        s.addView(b, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private LinearLayout header(String title, String kick, String live, boolean dynamic) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.TOP);
        h.setPadding(dp(20), dp(14), dp(20), dp(2));

        LinearLayout left = McpUi.vertical(this);
        TextView t = txt(title, 30, McpUi.TX);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        t.setLetterSpacing(-0.02f);
        left.addView(t);

        TextView k = mono(kick, 9.5f, McpUi.TX3);
        k.setLetterSpacing(0.2f);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kp.topMargin = dp(6);
        left.addView(k, kp);

        h.addView(left, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout liveBox = McpUi.horizontal(this);
        liveBox.setPadding(0, dp(10), 0, 0);
        View dot = McpUi.statusDot(this);
        liveBox.addView(dot);
        TextView lt = txt(live, 11, McpUi.G2);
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

    private TextView sectionLabel(String s) {
        TextView t = txt(s, 11.5f, 0xFF737E74);
        t.setLetterSpacing(0.03f);
        t.setPadding(dp(2), dp(22), dp(2), dp(9));
        return t;
    }

    private LinearLayout.LayoutParams weight(float w, int leftMargin) {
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

        LinearLayout ov = McpUi.horizontal(this);
        ov.setPadding(0, dp(16), 0, 0);
        ov.setGravity(Gravity.TOP);
        b.addView(ov);

        LinearLayout left = McpUi.card(this);
        left.setPadding(dp(15), dp(14), dp(15), dp(12));
        ov.addView(left, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.MATCH_PARENT, 1.36f));

        left.addView(mono("ENDPOINT", 9.5f, McpUi.TX3));
        ovEndpoint = mono("0.0.0.0:8765", 21, McpUi.TX);
        ovEndpoint.setSingleLine(true);
        ovEndpoint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        ovEndpoint.setLetterSpacing(-0.04f);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = dp(6);
        left.addView(ovEndpoint, ep);

        ovMeta = mono("", 10.5f, McpUi.TX2);
        ovMeta.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(7);
        left.addView(ovMeta, mp);

        spark = new McpSparkView(this);
        spark.setColor(McpUi.G);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sp.topMargin = dp(12);
        left.addView(spark, sp);

        LinearLayout right = McpUi.vertical(this);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp.leftMargin = dp(9);
        ov.addView(right, rp);

        LinearLayout tun = McpUi.card(this);
        tun.setPadding(dp(14), dp(12), dp(14), dp(12));
        right.addView(tun);
        tun.addView(mono("TUNNEL", 9.5f, McpUi.TX3));
        tunValue = mono("—", 20, McpUi.TX);
        tunValue.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        LinearLayout.LayoutParams tvp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvp.topMargin = dp(4);
        tun.addView(tunValue, tvp);
        TextView tsub = mono("QUIC · v4", 9.5f, McpUi.TX3);
        tunSub = tsub;
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsp.topMargin = dp(4);
        tun.addView(tsub, tsp);

        LinearLayout tools = McpUi.card(this);
        tools.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(9);
        right.addView(tools, tp);
        tools.addView(mono("TOOLS", 9.5f, McpUi.TX3));
        toolsValue = mono("—", 20, McpUi.TX);
        toolsValue.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        LinearLayout.LayoutParams tvp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvp2.topMargin = dp(4);
        tools.addView(toolsValue, tvp2);
        toolsSub = txt("尚未加载", 9.5f, McpUi.TX3);
        LinearLayout.LayoutParams tsp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsp2.topMargin = dp(4);
        tools.addView(toolsSub, tsp2);

        // 公网隧道
        LinearLayout card = McpUi.card(this);
        card.setPadding(dp(15), dp(14), dp(15), dp(12));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(12);
        b.addView(card, cp);

        LinearLayout head = McpUi.horizontal(this);
        head.addView(McpUi.icon(this, McpIconView.Kind.SIGNAL, 15, McpUi.G));
        TextView ht = txt("公网隧道", 13, McpUi.TITLE);
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htp.leftMargin = dp(9);
        head.addView(ht, htp);
        tunPill = McpUi.pill(this, "未连接", McpUi.TX2, McpUi.SURFACE2, McpUi.LINE);
        tunPill.setOnLongClickListener(v -> {
            boolean live = McpTunnel.isRunning() || McpTunnel.state() == McpTunnel.State.STARTING;
            if (live) {
                McpTunnel.stop();
                toast("隧道已关闭（长按地址栏可重开）");
            } else {
                toast(McpTunnel.retryNow(this));
            }
            refreshService();
            return true;
        });
        head.addView(tunPill);
        card.addView(head);

        LinearLayout urlBox = McpUi.horizontal(this);
        urlBox.setBackground(McpUi.round(this, McpUi.SURFACE2, 9, McpUi.LINE2));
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
        View copyIcon = McpUi.icon(this, McpIconView.Kind.COPY, 14, McpUi.TX3);
        LinearLayout.LayoutParams cpp = new LinearLayout.LayoutParams(dp(14), dp(14));
        cpp.leftMargin = dp(8);
        urlBox.addView(copyIcon, cpp);
        urlBox.setOnClickListener(v -> copyUrl());
        urlBox.setOnLongClickListener(v -> {
            toast(McpTunnel.retryNow(this));
            return true;
        });

        LinearLayout rail = McpUi.horizontal(this);
        rail.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        railLp.topMargin = dp(16);
        card.addView(rail, railLp);

        String[] steps = {"启动", "注册", "已连接", "抖动", "退避"};
        for (int i = 0; i < steps.length; i++) {
            LinearLayout col = McpUi.vertical(this);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            View dot = new View(this);
            dot.setBackground(dotDrawable(false, false));
            col.addView(dot, new LinearLayout.LayoutParams(dp(11), dp(11)));
            TextView lb = txt(steps[i], 9.5f, McpUi.TX3);
            LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lbp.topMargin = dp(9);
            col.addView(lb, lbp);
            rail.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            railDots[i] = dot;
            railLabels[i] = lb;
        }

        errLine = txt("", 11.5f, McpUi.AMBER);
        errLine.setPadding(0, dp(12), 0, 0);
        errLine.setOnClickListener(v -> toast(McpTunnel.retryNow(this)));
        card.addView(errLine);

        b.addView(sectionLabel("分享给 AI"));
        LinearLayout shareCard = McpUi.card(this);
        b.addView(shareCard);
        shareList = McpUi.vertical(this);
        shareCard.addView(shareList);

        b.addView(sectionLabel("访问凭证"));
        LinearLayout credCard = McpUi.card(this);
        b.addView(credCard);
        credList = McpUi.vertical(this);
        credCard.addView(credList);

        b.addView(sectionLabel("最近调用"));
        LinearLayout callCard = McpUi.card(this);
        b.addView(callCard);
        callList = McpUi.vertical(this);
        callCard.addView(callList);

        return s;
    }

    private android.graphics.drawable.GradientDrawable dotDrawable(boolean lit, boolean now) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        if (lit) {
            d.setColor(McpUi.G);
            d.setStroke(dp(now ? 4 : 0), now ? 0x2B3DDC84 : 0);
        } else {
            d.setColor(0xFF2A322C);
        }
        return d;
    }

    private void paintRail(McpTunnel.State st) {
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
            railLabels[i].setTextColor(isDone || isNow ? McpUi.G2 : McpUi.TX3);
        }
    }

    private void refreshService() {
        boolean running = TermuxMcpServer.isRunning();
        for (TextView t : liveTexts) {
            t.setText(running ? "运行中" : "未运行");
            t.setTextColor(running ? McpUi.G2 : McpUi.TX3);
        }
        for (View d : liveDots) d.setAlpha(running ? 1f : 0.35f);

        int port = McpPrefs.getPort(this);
        boolean lan = McpPrefs.allowLan(this);
        ovEndpoint.setText((lan ? "0.0.0.0" : "127.0.0.1") + ":" + port);

        long started = TermuxMcpServer.getStartedAt();
        ovMeta.setText("pid " + android.os.Process.myPid() + " · "
            + (started <= 0 ? "未启动" : "已运行 " + uptime(System.currentTimeMillis() - started)));

        spark.push(TermuxMcpServer.getRequestCount());

        McpTunnel.State st = McpTunnel.state();
        tunPill.setText(McpTunnel.stateLabel());
        boolean up = st == McpTunnel.State.UP;
        tunPill.setTextColor(up ? McpUi.G2 : McpUi.TX2);
        tunPill.setBackground(McpUi.round(this, up ? McpUi.G_BG : McpUi.SURFACE2, 6,
            up ? McpUi.G_LINE : McpUi.LINE));
        // 这里以前写死 "1.0s"，看着像握手延迟，其实永远是那个字符串
        long upMs = McpTunnel.upSince();
        tunValue.setText(up && upMs > 0
            ? uptime(System.currentTimeMillis() - upMs) : (up ? "刚连接" : "—"));
        if (tunSub != null) {
            if (st == McpTunnel.State.BACKOFF) {
                long left = Math.max(1, (McpPrefs.getBackoffUntil(this) - System.currentTimeMillis()) / 60000);
                tunSub.setText("QUIC · v4 · 退避 " + left + " 分");
            } else if (st == McpTunnel.State.STARTING) {
                tunSub.setText("QUIC · v4 · 注册中");
            } else {
                tunSub.setText("QUIC · v4");
            }
        }

        int count = TermuxToolHost.LAST_COUNT;
        toolsValue.setText(count > 0 ? String.valueOf(count) : "—");
        toolsSub.setText(count > 0 ? "全部就绪" : "尚未加载");

        String url = McpPrefs.getTunnelUrl(this);
        if (st == McpTunnel.State.BACKOFF) {
            urlText.setText("上次域名已失效，长按重启");
            urlText.setTextColor(McpUi.TX3);
        } else {
            urlText.setText(url.isEmpty() ? "等待域名…" : url.replace("https://", ""));
            urlText.setTextColor(0xFFCDD6CE);
        }
        paintRail(st);

        String err = McpPrefs.getLastError(this);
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
        String base = McpPrefs.getTunnelUrl(this);
        String tok = TermuxMcpServer.readToken(this);
        String topic = TunnelBeacon.topicFor(tok);
        String sig = base + "|" + tok + "|" + topic;
        if (sig.equals(shareSig) && shareList.getChildCount() > 0) return;
        shareSig = sig;
        shareList.removeAllViews();

        boolean ready = base != null && !base.isEmpty();
        String endpoint = ready ? base + "/mcp" : "";

        LinearLayout epRow = McpUi.row(this, McpIconView.Kind.GLOBE, "MCP 端点", null,
            ready ? base.replace("https://", "") : "等待域名…", ready ? McpUi.G2 : McpUi.TX3, false);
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
        shareList.addView(McpUi.divider(this, McpUi.LINE2, 14));

        LinearLayout topicRow = McpUi.row(this, McpIconView.Kind.SIGNAL, "地址播报主题", null,
            topic, McpUi.TX2, false);
        topicRow.setOnClickListener(v -> {
            copy("https://ntfy.sh/" + topic);
            toast("主题地址已复制");
        });
        shareList.addView(topicRow);
        shareList.addView(McpUi.divider(this, McpUi.LINE2, 14));

        LinearLayout allRow = McpUi.row(this, McpIconView.Kind.COPY, "复制全部给别的 AI", null,
            null, McpUi.TX3, false);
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
        LinearLayout token = McpUi.row(this, McpIconView.Kind.KEY, "访问 token", null,
            TermuxMcpServer.maskedToken(this), McpUi.TX2, true);
        token.setOnClickListener(v -> {
            copy(TermuxMcpServer.readToken(this));
            toast("token 已复制");
        });
        credList.addView(token);
        credList.addView(McpUi.divider(this, McpUi.LINE2, 14));

        boolean lan = McpPrefs.allowLan(this);
        LinearLayout lanRow = McpUi.row(this, McpIconView.Kind.WIFI, "局域网访问", null,
            lan ? localIp() + ":" + McpPrefs.getPort(this) : "已关闭", lan ? McpUi.G2 : McpUi.TX3, false);
        lanRow.setOnClickListener(v -> {
            boolean now = !McpPrefs.allowLan(this);
            McpPrefs.setAllowLan(this, now);
            TermuxMcpServer.restart(this);
            refreshService();
            toast(now ? "局域网已开" : "局域网已关");
        });
        credList.addView(lanRow);
        credList.addView(McpUi.divider(this, McpUi.LINE2, 14));

        boolean danger = McpPrefs.allowDangerous(this);
        LinearLayout dangerRow = McpUi.row(this, McpIconView.Kind.BOLT, "允许高危命令", null,
            danger ? "已允许" : "拦截中", danger ? McpUi.AMBER : McpUi.TX3, false);
        dangerRow.setOnClickListener(v -> {
            boolean now = !McpPrefs.allowDangerous(this);
            McpPrefs.setAllowDangerous(this, now);
            TermuxMcpServer.reloadHost(this);
            refreshService();
            toast(now ? "已放行 mkfs/dd/rm -rf 等" : "已恢复拦截");
        });
        credList.addView(dangerRow);
        credList.addView(McpUi.divider(this, McpUi.LINE2, 14));

        LinearLayout regen = McpUi.row(this, McpIconView.Kind.REFRESH, "重新生成 token",
            null, null, McpUi.TX3, false);
        regen.addView(McpUi.warnTag(this, "旧值即时失效"));
        regen.setOnClickListener(v -> confirmRegenerate());
        credList.addView(regen);
    }

    private void fillCalls() {
        callList.removeAllViews();
        String[] calls = com.termux.shared.mcp.HttpMcpServer.RecentCalls.snapshot();
        if (calls == null || calls.length == 0) {
            callList.addView(McpUi.row(this, McpIconView.Kind.TERMINAL, "还没有调用",
                null, "—", McpUi.TX3, false));
            return;
        }
        for (int i = 0; i < calls.length; i++) {
            String[] p = calls[i].split("\u0000");
            if (p.length < 2) continue;
            if (i > 0) callList.addView(McpUi.divider(this, McpUi.LINE2, 14));
            long ms;
            try {
                ms = Long.parseLong(p[1]);
            } catch (Throwable e) {
                ms = 0;
            }
            callList.addView(McpUi.row(this, iconOf(p[0]), p[0], null,
                ms + "ms", McpUi.G2, false));
        }
    }

    // ------------------------------------------------------------ 工具屏

    private View buildTools() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("工具", "TERMUX · MCP", "14 就绪", false));
        toolsLive = lastLiveText;   // 显式绑定工具屏的实时标签，不靠 header 副作用（header 会被其它屏覆盖）

        LinearLayout stats = McpUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = McpUi.statCard(this, "ENABLED", "—/—", "已启用");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = McpUi.statCard(this, "CALLS", "0", "今日调用");
        stats.addView(c2, weight(1f, 9));
        LinearLayout c3 = McpUi.statCard(this, "AVG", "—", "平均耗时");
        stats.addView(c3, weight(1f, 9));
        enabledStat = (TextView) c1.getChildAt(1);
        enabledSub = (TextView) c1.getChildAt(2);
        callsStat = (TextView) c2.getChildAt(1);
        avgStat = (TextView) c3.getChildAt(1);

        LinearLayout search = McpUi.horizontal(this);
        search.setBackground(McpUi.round(this, McpUi.SURFACE2, 10, McpUi.LINE2));
        search.setPadding(dp(12), dp(2), dp(12), dp(2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(14);
        b.addView(search, sp);
        search.addView(McpUi.icon(this, McpIconView.Kind.SEARCH, 15, McpUi.TX3));

        EditText input = new EditText(this);
        input.setHint("搜索工具名称或描述…");
        input.setHintTextColor(McpUi.TX3);
        input.setTextColor(McpUi.TX);
        input.setTextSize(12.5f);
        input.setBackground(null);
        input.setPadding(dp(10), dp(11), 0, dp(11));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        search.addView(input, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View sliders = McpUi.icon(this, McpIconView.Kind.SLIDERS, 15, McpUi.TX3);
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
        LinearLayout chips = McpUi.horizontal(this);
        hs.addView(chips);
        chip = "全部";
        for (String label : new String[]{"全部", "常用", "文件", "窗口", "蓝牙", "USB", "网络", "包", "会话", "系统"}) {
            final String L = label;
            TextView ch = McpUi.chip(this, label + " 0", "全部".equals(label));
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

        toolList = McpUi.vertical(this);
        b.addView(toolList);

        TextView foot = mono("MCP PROTOCOL 2025-06-18 · AUTO DISCOVERED", 9.5f, McpUi.TX4);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.topMargin = dp(18);
        b.addView(foot, fp);
        return s;
    }

    /** 刷新工具屏 ENABLED 计数与「N 就绪」，基于完整清单减去当前禁用集。 */
    private void refreshEnabledStat() {
        Set<String> disabled = new HashSet<>(McpPrefs.getDisabledTools(this));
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
                McpPrefs.allowDangerous(this),
                TermuxToolHost.defaultRoots()).listTools();
            TermuxToolHost.LAST_COUNT = allTools.size();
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
                    ctv.setTextColor(base.equals(chip) ? McpUi.G2 : McpUi.TX2);
                    ctv.setBackground(McpUi.round(this, base.equals(chip) ? McpUi.G_BG : McpUi.SURFACE2,
                        20, base.equals(chip) ? McpUi.G_LINE : McpUi.LINE2));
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

        Set<String> disabled = new HashSet<>(McpPrefs.getDisabledTools(this));
        for (Map.Entry<String, List<McpToolSpec>> e : groups.entrySet()) {
            toolList.addView(McpUi.groupHead(this, e.getKey(),
                String.format(Locale.US, "%02d", e.getValue().size())));
            LinearLayout card = McpUi.card(this);
            toolList.addView(card, McpUi.matchWrap());
            List<McpToolSpec> list = e.getValue();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) card.addView(McpUi.divider(this, McpUi.LINE2, 13));
                card.addView(toolRow(list.get(i), !disabled.contains(list.get(i).name)));
            }
        }
        if (groups.isEmpty()) {
            TextView none = txt("没有匹配的工具", 12, McpUi.TX3);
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
        LinearLayout r = McpUi.horizontal(this);
        r.setPadding(dp(12), dp(10), dp(12), dp(10));
        r.setMinimumHeight(dp(50));

        FrameLayout tile = McpUi.iconTile(this, iconOf(spec.name), 30, McpUi.G, McpUi.SURFACE2);
        r.addView(tile, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout main = McpUi.vertical(this);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mp.leftMargin = dp(11);
        r.addView(main, mp);

        main.addView(mono(spec.name, 12.5f, McpUi.TITLE));
        TextView desc = txt(spec.description == null ? "" : spec.description, 10.5f, McpUi.TX3);
        desc.setSingleLine(true);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp2.topMargin = dp(3);
        main.addView(desc, dp2);

        TextView cnt = mono(String.valueOf(TermuxToolHost.callsOf(spec.name)), 10.5f, McpUi.TX3);
        LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cnp.rightMargin = dp(6);
        r.addView(cnt, cnp);

        McpToggle sw = McpUi.toggle(this, on, checked -> {
            Set<String> set = new HashSet<>(McpPrefs.getDisabledTools(this));
            if (checked) set.remove(spec.name);
            else set.add(spec.name);
            McpPrefs.setDisabledTools(this, set);
            // 开关切换后即时刷新 ENABLED 计数与「N 就绪」，工具保留在列表里
            // 服务端 listTools/callTool 每次都实时读 McpPrefs 的禁用集，无需重启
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

    private static McpIconView.Kind iconOf(String name) {
        if (name.startsWith("session_") || name.startsWith("job_") || name.equals("exec_bg"))
            return McpIconView.Kind.LAYERS;
        if (name.startsWith("pkg_") || name.equals("http_download")) return McpIconView.Kind.BOLT;
        if (name.startsWith("net_") || name.startsWith("port_")) return McpIconView.Kind.SIGNAL;
        if (name.equals("archive")) return McpIconView.Kind.GRID;
        if (name.equals("sys_info")) return McpIconView.Kind.INFO;
        if (name.startsWith("fs_")) {
            if (name.contains("list")) return McpIconView.Kind.FOLDER;
            if (name.contains("read")) return McpIconView.Kind.FILE;
            if (name.contains("write")) return McpIconView.Kind.BOLT;
            if (name.contains("delete")) return McpIconView.Kind.TRASH;
            if (name.contains("stat")) return McpIconView.Kind.INFO;
            if (name.contains("move")) return McpIconView.Kind.REFRESH;
            if (name.contains("mkdir")) return McpIconView.Kind.FOLDER;
            if (name.contains("find")) return McpIconView.Kind.SEARCH;
            if (name.contains("copy")) return McpIconView.Kind.COPY;
        }
        return McpIconView.Kind.TERMINAL;
    }

    // ------------------------------------------------------------ 工具详情

    private void showToolDetail(McpToolSpec spec) {
        closeDetail();

        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(McpUi.BG);
        s.setClipToPadding(false);
        LinearLayout b = McpUi.vertical(this);
        s.addView(b, new ScrollView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout top = McpUi.horizontal(this);
        top.setPadding(dp(16), dp(12), dp(16), dp(6));
        LinearLayout back = McpUi.horizontal(this);
        back.setGravity(Gravity.CENTER);
        back.setBackground(McpUi.round(this, McpUi.SURFACE2, 9, McpUi.LINE2));
        back.addView(McpUi.icon(this, McpIconView.Kind.CHEVRON_LEFT, 16, McpUi.TX2));
        back.setOnClickListener(v -> closeDetail());
        top.addView(back, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView title = mono(spec.name, 13, McpUi.TX);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = dp(12);
        top.addView(title, tp);

        LinearLayout more = McpUi.horizontal(this);
        more.setGravity(Gravity.CENTER);
        more.setBackground(McpUi.round(this, McpUi.SURFACE2, 9, McpUi.LINE2));
        more.addView(McpUi.icon(this, McpIconView.Kind.MORE, 16, McpUi.TX2));
        more.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(spec.name + " · inputSchema")
            .setMessage(spec.inputSchema)
            .setPositiveButton("复制", (d, w) -> copy(spec.inputSchema))
            .setNegativeButton("关闭", null)
            .show());
        top.addView(more, new LinearLayout.LayoutParams(dp(32), dp(32)));
        b.addView(top);

        boolean on = !McpPrefs.getDisabledTools(this).contains(spec.name);

        LinearLayout hero = McpUi.card(this);
        hero.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.leftMargin = dp(16);
        hp.rightMargin = dp(16);
        hp.topMargin = dp(6);
        b.addView(hero, hp);

        LinearLayout hrow = McpUi.horizontal(this);
        hrow.setGravity(Gravity.TOP);
        hero.addView(hrow);
        FrameLayout tile = McpUi.iconTile(this, iconOf(spec.name), 44, McpUi.G, McpUi.SURFACE2);
        hrow.addView(tile, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout hmain = McpUi.vertical(this);
        LinearLayout.LayoutParams hmp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hmp.leftMargin = dp(12);
        hrow.addView(hmain, hmp);
        TextView hname = mono(spec.name, 16, McpUi.TX);
        hname.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        hmain.addView(hname);
        TextView hkick = mono(spec.name.equals("termux_exec") ? "SHELL · EXEC"
            : shortGroup(groupOf(spec.name)), 9.5f, McpUi.TX3);
        LinearLayout.LayoutParams hkp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hkp.topMargin = dp(4);
        hmain.addView(hkick, hkp);

        hrow.addView(McpUi.pill(this, on ? "已启用" : "已禁用",
            on ? McpUi.G2 : McpUi.TX3,
            on ? McpUi.G_BG : McpUi.SURFACE2,
            on ? McpUi.G_LINE : McpUi.LINE));

        TextView desc = txt(spec.description == null ? "" : spec.description, 12, McpUi.TX2);
        desc.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams dsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsp.topMargin = dp(12);
        hero.addView(desc, dsp);

        LinearLayout tags = McpUi.horizontal(this);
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
            TextView chip = txt(tg, 9.5f, McpUi.TX2);
            chip.setBackground(McpUi.round(this, McpUi.SURFACE2, 6, McpUi.LINE2));
            chip.setPadding(dp(8), dp(4), dp(8), dp(4));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(6);
            tags.addView(chip, clp);
        }

        LinearLayout stat = McpUi.horizontal(this);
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
        stat.addView(McpUi.statCard(this, "CALLS",
            String.valueOf(tcalls), "本次调用"), weight(1f, 0));
        stat.addView(McpUi.statCard(this, "SUCCESS",
            String.format(Locale.US, "%.0f%%", tsuccess), "成功率"), weight(1f, 9));
        long avg = TermuxToolHost.avgOf(spec.name);
        stat.addView(McpUi.statCard(this, "AVG",
            avg <= 0 ? "—" : avg + "ms", "平均耗时"),
            weight(1f, 9));

        b.addView(pad(sectionLabel("输入参数")));
        LinearLayout params = McpUi.card(this);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pp.leftMargin = dp(16);
        pp.rightMargin = dp(16);
        b.addView(params, pp);
        addParamRows(params, spec.inputSchema);

        b.addView(pad(sectionLabel("请求示例")));
        TextView sample = mono(sampleJson(spec), 11, 0xFFCDD6CE);
        sample.setBackground(McpUi.round(this, McpUi.SURFACE2, 10, McpUi.LINE2));
        sample.setPadding(dp(12), dp(12), dp(12), dp(12));
        sample.setTextIsSelectable(true);
        LinearLayout.LayoutParams smp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        smp.leftMargin = dp(16);
        smp.rightMargin = dp(16);
        b.addView(sample, smp);

        b.addView(pad(sectionLabel("最近调用")));
        LinearLayout recent = McpUi.card(this);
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
                recent.addView(McpUi.row(this, iconOf(spec.name), spec.name, null,
                    ms + "ms", McpUi.G2, false));
            }
        }
        if (!any) {
            recent.addView(McpUi.row(this, McpIconView.Kind.TERMINAL, "还没有调用",
                null, "—", McpUi.TX3, false));
        }

        LinearLayout bottom = McpUi.horizontal(this);
        bottom.setBackgroundColor(0xF70B0E0C);
        bottom.setPadding(dp(16), dp(10), dp(16), dp(14));

        TextView test = txt("测试调用", 13, 0xFF06120B);
        test.setGravity(Gravity.CENTER);
        test.setBackground(McpUi.round(this, McpUi.G, 12, 0));
        test.setOnClickListener(v -> runTest(spec));
        bottom.addView(test, new LinearLayout.LayoutParams(0, dp(44), 1f));

        TextView toggle = txt(on ? "禁用工具" : "启用工具", 13, McpUi.TX);
        toggle.setGravity(Gravity.CENTER);
        toggle.setBackground(McpUi.round(this, McpUi.SURFACE3, 12, McpUi.LINE));
        toggle.setOnClickListener(v -> {
            Set<String> set = new HashSet<>(McpPrefs.getDisabledTools(this));
            if (on) set.add(spec.name);
            else set.remove(spec.name);
            McpPrefs.setDisabledTools(this, set);
            closeDetail();
            renderTools();
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        tlp.leftMargin = dp(10);
        bottom.addView(toggle, tlp);

        LinearLayout wrap = McpUi.vertical(this);
        wrap.setBackgroundColor(McpUi.BG);
        wrap.setFitsSystemWindows(true);
        wrap.addView(s, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        wrap.addView(bottom);
        detailView = wrap;
        content.addView(detailView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private View pad(View v) {
        LinearLayout wrap = McpUi.vertical(this);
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
            card.addView(McpUi.row(this, McpIconView.Kind.INFO, "无参数", null,
                "NO ARGS", McpUi.TX3, false));
            return;
        }
        int i = 0;
        for (Map.Entry<String, Object> e : props.entrySet()) {
            if (i++ > 0) card.addView(McpUi.divider(this, McpUi.LINE2, 12));
            Map<String, Object> p = Json.asObject(e.getValue());
            String type = p == null ? "any" : Json.str(p, "type", "any");
            String d = p == null ? "" : Json.str(p, "description", "");
            boolean must = required.contains(e.getKey());

            LinearLayout row = McpUi.horizontal(this);
            row.setPadding(dp(12), dp(11), dp(12), dp(11));

            row.addView(mono(e.getKey(), 11.5f, McpUi.G2),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.34f));
            row.addView(mono(type, 10, McpUi.TX3),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.2f));
            TextView dv = txt(d, 10.5f, McpUi.TX2);
            dv.setSingleLine(true);
            dv.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(dv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (must) {
                TextView tag = txt("必填", 9, McpUi.AMBER);
                tag.setBackground(McpUi.round(this, McpUi.A_BG, 4, 0x4DE2B45C));
                tag.setPadding(dp(5), dp(2), dp(5), dp(2));
                row.addView(tag);
            } else {
                String def = "-";
                if (p != null && p.get("default") != null) def = String.valueOf(p.get("default"));
                else if ("integer".equals(type) || "number".equals(type)) def = "30";
                TextView dft = mono(def, 10, McpUi.TX4);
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
                            McpPrefs.allowDangerous(appCtx),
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
        TextView t = mono(text, 10, McpUi.TX);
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

    private View buildLogs() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("日志", "TERMUX · MCP", "实时", false));
        logsLive = lastLiveText;
        logsDot = lastLiveDot;

        LinearLayout stats = McpUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = McpUi.statCard(this, "ENTRIES", "0", "缓冲条目");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = McpUi.statCard(this, "RATE", "0/min", "接收速率");
        stats.addView(c2, weight(1f, 9));
        LinearLayout c3 = McpUi.statCard(this, "FAILS", "0", "本次失败");
        stats.addView(c3, weight(1f, 9));
        logStatCards = new LinearLayout[]{c1, c2, c3};

        // 操作条五个按钮等分整行，不再横向滚动（滚动会把最后一个按钮切掉半个）
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(14);
        LinearLayout tools = McpUi.horizontal(this);
        b.addView(tools, tp);

        String[][] btns = {{"暂停", "PAUSE"}, {"跟随", "PULSE"}, {"复制", "COPY"},
            {"导出", "COPY"}, {"清空", "TRASH"}};
        for (String[] item : btns) {
            final String id = item[0];
            final String label = "暂停".equals(id) ? (paused ? "继续" : "暂停") : id;
            LinearLayout btn = McpUi.horizontal(this);
            btn.setGravity(Gravity.CENTER);
            btn.setBackground(McpUi.round(this, McpUi.SURFACE2, 10, McpUi.LINE2));
            btn.setPadding(dp(6), dp(9), dp(6), dp(9));
            McpIconView.Kind kind = "暂停".equals(id)
                ? (paused ? McpIconView.Kind.PLAY : McpIconView.Kind.PAUSE)
                : ("清空".equals(id) ? McpIconView.Kind.TRASH : McpIconView.Kind.valueOf(item[1]));
            btn.addView(McpUi.icon(this, kind, 13,
                "跟随".equals(id) && follow ? McpUi.G2 : McpUi.TX2));
            TextView t = txt(label, 11.5f,
                "跟随".equals(id) && follow ? McpUi.G2 : McpUi.TX2);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(6);
            btn.addView(t, lp);
            btn.setOnClickListener(v -> {
                if ("暂停".equals(id)) {
                    paused = !paused;
                    if (paused) frozenRows = BridgeLog.rows();
                    rebuildLogsPage();
                } else if ("跟随".equals(id)) {
                    follow = !follow;
                    t.setTextColor(follow ? McpUi.G2 : McpUi.TX2);
                    toast(follow ? "跟随已开" : "跟随已关");
                    renderLogRows();
                } else if ("复制".equals(id)) {
                    String text = currentLogText();
                    copy(text);
                    toast("已复制 " + lineCount(text) + " 行（按当前筛选）");
                } else if ("导出".equals(id)) {
                    exportLogs();
                } else if ("现场".equals(logSource)) {
                    final int n = CrashFiles.count(this);
                    if (n == 0) {
                        toast("没有现场文件");
                        return;
                    }
                    new AlertDialog.Builder(this)
                        .setTitle("删除 " + n + " 份现场文件？")
                        .setMessage("崩溃和卡死记录删掉就找不回来了，建议先导出。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d, w) -> {
                            CrashFiles.deleteAll(this);
                            toast("已清空现场");
                            rebuildLogsPage();
                        })
                        .show();
                } else {
                    BridgeLog.clear();
                    // 统计页那三张卡、排行、错误分布都读内存，不清掉会显得"清空没生效"
                    TermuxToolHost.clearStats();
                    toast("已清空日志与本次运行统计");
                    rebuildLogsPage();
                }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            bp.rightMargin = dp(6);
            tools.addView(btn, bp);
        }

        // 来源切换：桥自己的日志 / 系统 logcat（本进程）
        HorizontalScrollView srcScroll = new HorizontalScrollView(this);
        srcScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp2.topMargin = dp(12);
        b.addView(srcScroll, sp2);
        logSourceRow = McpUi.horizontal(this);
        srcScroll.addView(logSourceRow);
        renderSourceChips();

        // 关键字搜索：上千行时按级别筛不够用，真正想干的是搜 "tunnel"、"401"
        EditText se = new EditText(this);
        se.setSingleLine(true);
        se.setTextSize(12);
        se.setTextColor(McpUi.TX);
        se.setHint("搜索关键字…");
        se.setHintTextColor(McpUi.TX4);
        se.setBackground(null);
        se.setPadding(dp(12), dp(9), dp(6), dp(9));
        se.setInputType(InputType.TYPE_CLASS_TEXT);
        se.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        se.setText(searchKey);

        LinearLayout searchWrap = McpUi.horizontal(this);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setBackground(McpUi.round(this, McpUi.SURFACE2, 10, McpUi.LINE2));
        searchWrap.addView(se, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 有内容才出现的清除键：不然换关键字得点进输入框手动删
        final TextView clear = mono("×", 17, McpUi.TX3);
        clear.setPadding(dp(8), dp(4), dp(10), dp(4));
        clear.setVisibility(searchKey.isEmpty() ? View.GONE : View.VISIBLE);
        clear.setOnClickListener(v -> {
            se.setText("");
            searchKey = "";
            clear.setVisibility(View.GONE);
            renderLogRows();
        });
        searchWrap.addView(clear);

        LinearLayout.LayoutParams sep = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sep.topMargin = dp(10);
        searchWrap.setVisibility("现场".equals(logSource) ? View.GONE : View.VISIBLE);
        b.addView(searchWrap, sep);
        logSearch = se;
        se.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) {
                String v = s.toString().trim().toLowerCase(Locale.ROOT);
                clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                if (v.equals(searchKey)) return;
                searchKey = v;
                if (se != null) {
                    se.removeCallbacks(logSearchRun);
                    se.postDelayed(logSearchRun, 220);
                }
            }
        });

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsp.topMargin = dp(8);
        b.addView(hs, hsp);
        logChipRow = McpUi.horizontal(this);
        hs.addView(logChipRow);

        // 日志列表改用 RecyclerView：行容器由 LogAdapter 复用，外层仍是 ScrollView，
        // 用全展开 LayoutManager 让自身高度=内容高度，滚动交给外层，避免嵌套滚动冲突。
        logHost = new RecyclerView(this);
        logHost.setLayoutManager(new LogAdapter.ExpandLayoutManager(this));
        logHost.setNestedScrollingEnabled(false);
        logHost.setItemViewCacheSize(16);
        logAdapter = new LogAdapter(logViewHost);
        logHost.setAdapter(logAdapter);
        b.addView(logHost, McpUi.matchWrap());
        // 探测 adb、刷新 logcat 快照都扔后台：这两个进程以前是主线程同步起的，
        // adb 没连上时会卡住整页渲染
        SysLog.probeAdb(() -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) renderSourceChips();
        }));
        SysLog.refreshAsync();
        renderLogRows();
        return s;
    }

    private LinearLayout[] logStatCards;

    private void renderSourceChips() {
        if (logSourceRow == null) return;
        logSourceRow.removeAllViews();
        int sceneCount = CrashFiles.count(this);
        boolean adbOff = Boolean.FALSE.equals(SysLog.adbKnown());
        for (final String base : new String[]{"桥", "系统", "现场"}) {
            String label = base;
            if ("现场".equals(base) && sceneCount > 0) label = "现场 " + sceneCount;
            if ("系统".equals(base) && adbOff) label = "系统 · 未启用";
            TextView ch = McpUi.chip(this, label, base.equals(logSource));
            if ("系统".equals(base) && adbOff) ch.setTextColor(McpUi.TX4);
            ch.setOnClickListener(v -> {
                if ("系统".equals(base) && adbOff) {
                    toast("无线调试未连接：Termux 里 adb connect 127.0.0.1:5555");
                    return;
                }
                if (base.equals(logSource)) return;
                logSource = base;
                // 换数据源就把旧关键字丢掉：从"桥"搜 tool 切到"系统"却满屏只有 tool，
                // 看着像系统只打了这些日志
                searchKey = "";
                lastRenderedSeq = -1;
                rebuildLogsPage();
            });
            // 连上无线调试后不用重启应用：长按"系统"重新探一次
            if ("系统".equals(base)) {
                ch.setOnLongClickListener(v -> {
                    SysLog.resetProbe();
                    SysLog.probeAdb(() -> runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        renderSourceChips();
                        toast(Boolean.TRUE.equals(SysLog.adbKnown())
                            ? "无线调试已连接" : "仍未连接，检查 adb connect");
                    }));
                    toast("重新探测无线调试…");
                    return true;
                });
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            logSourceRow.addView(ch, lp);
        }
        TextView dbg = McpUi.chip(this, BridgeLog.verbose() ? "DEBUG 开" : "DEBUG 关",
            BridgeLog.verbose());
        dbg.setOnClickListener(v -> {
            BridgeLog.setVerbose(this, !BridgeLog.verbose());
            renderSourceChips();
            lastRenderedSeq = -1;
            renderLogRows();
        });
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp2.leftMargin = dp(4);
        logSourceRow.addView(dbg, dp2);
    }

    /**
     * ticker 每秒调一次，但只在真有新条目时才重建——以前这里是每秒无条件
     * removeAllViews + 重建 300 行（约 3000 个 View），主线程根本跑不完。
     */
    private void maybeRenderLogs() {
        long now = System.currentTimeMillis();
        // 现场是文件列表，变化不频繁；按时间间隔刷就够，不用比对 seq
        if ("现场".equals(logSource)) {
            if (now - lastRenderAt < 1500L) return;
            renderLogRows();
            return;
        }
        // 系统来源不是从 BridgeLog 来的，seq 永远不变：读后台快照，按时间间隔刷
        if ("系统".equals(logSource)) {
            SysLog.refreshAsync();
            if (now - lastRenderAt < 1200L) return;
            renderLogRows();
            return;
        }
        long seq = BridgeLog.lastSeq();
        if (seq == lastRenderedSeq) return;
        if (now - lastRenderAt < 400L) return;
        renderLogRows();
    }

    private String currentLogText() {
        // 复制 = 复制你看到的：以前系统来源直接吐 600 行原始 logcat，
        // 里面 95% 是同一句重复，粘到聊天里既长又看不出重点。要全量请用「导出」。
        if (lastRenderedText != null && !lastRenderedText.isEmpty()
            && logSource.equals(lastRenderedSource) && !"现场".equals(logSource)) {
            return lastRenderedText;
        }
        if ("系统".equals(logSource)) return SysLog.text(600, null);
        if ("现场".equals(logSource)) {
            StringBuilder sb = new StringBuilder();
            for (CrashFiles.Item it : CrashFiles.list(this)) {
                sb.append("===== ").append(it.name).append("  ").append(it.when())
                    .append("  ").append(it.sizeText()).append(" =====\n");
                sb.append(CrashFiles.read(it)).append("\n\n");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        if (paused && frozenRows != null) {
            // 暂停后"复制"必须是冻结的那一份：以前这里直接读实时快照，
            // 用户停在第 300 行去复制，拿到的却是后面新刷进来的内容
            for (String[] p : frozenRows) {
                if (!"全部".equals(levelFilter) && !levelFilter.equals(p[1])) continue;
                String line = p[0] + "  " + p[1] + "  " + p[2]
                    + (p[3].isEmpty() ? "" : "  " + p[3]);
                if (!searchKey.isEmpty()
                    && !line.toLowerCase(Locale.ROOT).contains(searchKey)) continue;
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
        for (Entry e : BridgeLog.snapshot()) {
            if (!"全部".equals(levelFilter) && !levelFilter.equals(e.level)) continue;
            String line = e.line();
            if (!searchKey.isEmpty()
                && !line.toLowerCase(Locale.ROOT).contains(searchKey)) continue;
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private int lineCount(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    /** 导出到应用外部目录（/sdcard/Android/data/com.termux/files/），不需要任何权限。 */
    private void exportLogs() {
        final String src = logSource;
        // 现场内容必须先在 UI 线程取（它读的是渲染缓存），其余全部丢后台：
        // 系统来源要起一次 logcat 读 2000 行，同步做会把界面冻 0.3~2 秒
        final String sceneText = "现场".equals(src) ? currentLogText() : null;
        java.io.File d0 = getExternalFilesDir(null);
        final java.io.File dir = d0 == null ? getFilesDir() : d0;
        toast("正在导出…");
        new Thread(() -> {
            try {
                if (!dir.exists()) dir.mkdirs();
                String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                    java.util.Locale.US).format(new java.util.Date());
                String tag = "现场".equals(src) ? "scene"
                    : ("系统".equals(src) ? "system" : "bridge");
                java.io.File f = new java.io.File(dir, tag + "-" + stamp + ".log");
                StringBuilder body = new StringBuilder();
                if ("现场".equals(src)) {
                    body.append(sceneText == null ? "" : sceneText);
                } else if ("系统".equals(src)) {
                    String sys = SysLog.text(2000, null);
                    // 导出是全量（不套用级别/搜索筛选），这一点必须写在文件里，不然拿到 1900 行会以为筛选没生效
                    int sysLines = sys == null ? 0 : sys.split("\n").length;
                    body.append("# 系统日志 · 全量导出（不套用当前筛选）· ").append(sysLines).append(" 行\n");
                    body.append(sys == null || sys.trim().isEmpty()
                        ? "# 系统日志\n（不可用：应用无权读 logd，需 adb connect 127.0.0.1:5555）\n"
                        : sys);
                } else {
                    body.append("# 桥日志\n");
                    for (Entry e : BridgeLog.snapshot()) body.append(e.line()).append('\n');
                    java.util.List<CrashFiles.Item> scene = CrashFiles.list(McpSettingsActivity.this);
                    if (!scene.isEmpty()) {
                        body.append("\n# 现场文件（清单，正文切到「现场」导出）\n");
                        for (CrashFiles.Item it : scene) {
                            body.append(it.name).append("  ").append(it.when())
                                .append("  ").append(it.sizeText()).append('\n');
                        }
                    }
                }
                java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
                out.write(body.toString().getBytes("UTF-8"));
                out.close();
                pruneExports(dir);
                final String path = f.getAbsolutePath();
                runOnUiThread(() -> toast("已导出 " + path));
            } catch (Throwable e) {
                runOnUiThread(() -> toast("导出失败: " + e));
            }
        }, "log-export").start();
    }

    /** 导出文件只增不减会一直吃空间：只留最近 10 份。 */
    private void pruneExports(java.io.File dir) {
        try {
            java.io.File[] all = dir.listFiles((d, n) ->
                (n.startsWith("bridge-") || n.startsWith("system-") || n.startsWith("scene-"))
                    && n.endsWith(".log"));
            if (all == null || all.length <= 10) return;
            java.util.Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (int i = 10; i < all.length; i++) all[i].delete();
        } catch (Throwable ignored) {
        }
    }

    private void rebuildLogsPage() {
        while (stage.getChildCount() > 0
            && stage.getChildAt(0) != serviceScroll
            && stage.getChildAt(0) != toolsScroll
            && stage.getChildAt(0) != sessionsScroll
            && stage.getChildAt(0) != usageScroll) {
            stage.removeViewAt(0);
        }
        stage.removeView(logsScroll);
        logsScroll = buildLogs();
        stage.addView(logsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        logsScroll.setVisibility(tab == TAB_LOGS ? View.VISIBLE : View.GONE);
    }

    private void updateLogLive() {
        if (logsLive == null) return;
        // "现场"是磁盘上的文件快照，不是实时流，别写"实时"骗人
        if ("现场".equals(logSource)) {
            logsLive.setText("快照");
            logsLive.setTextColor(McpUi.TX3);
            if (logsDot != null) logsDot.setAlpha(0.4f);
            return;
        }
        long dropped = BridgeLog.dropped();
        if (dropped > 0) {
            // logcat 异步队列溢出会丢日志：必须让用户看见，否则排障时以为没发生
            logsLive.setText("丢 " + dropped);
            logsLive.setTextColor(McpUi.RED);
        } else {
            logsLive.setText(paused ? "已暂停" : "实时");
            logsLive.setTextColor(paused ? McpUi.AMBER : McpUi.G2);
        }
        if (logsDot != null) logsDot.setAlpha(paused ? 0.35f : 1f);
    }

    /** logcat threadtime：12-11 08:40:05.169 10683 10726 I com.termux: message */
    private static final java.util.regex.Pattern SYS_LINE = java.util.regex.Pattern.compile(
        "^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+)\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEFA])\\s+(.*)$");

    private static String sysLevel(String c) {
        if ("E".equals(c) || "F".equals(c) || "A".equals(c)) return BridgeLog.ERROR.name();
        if ("W".equals(c)) return BridgeLog.WARN.name();
        if ("D".equals(c) || "V".equals(c)) return BridgeLog.DEBUG.name();
        return BridgeLog.INFO.name();
    }

    /** 当前来源对应的原始条目：桥走环形缓冲，系统走 logcat 本进程。 */
    private String[][] currentRaw() {
        if ("系统".equals(logSource)) {
            // 源没变就复用解析结果：正则 + 聚合原来每次渲染都全量重算
            long at = SysLog.cacheAt();
            if (sysParsedRows != null && at == sysParsedAt) return sysParsedRows;
            java.util.List<String> lines = SysLog.cached();
            String[][] out = new String[lines.size()][];
            for (int i = 0; i < out.length; i++) {
                String l = lines.get(i);
                String lv = BridgeLog.INFO.name();
                if (l.indexOf(" E ") > 0) lv = BridgeLog.ERROR.name();
                else if (l.indexOf(" W ") > 0) lv = BridgeLog.WARN.name();
                else if (l.indexOf(" D ") > 0) lv = BridgeLog.DEBUG.name();
                String t = l.length() >= 18 ? l.substring(0, 18).trim() : l;
                String msg = l;
                String meta = "";
                java.util.regex.Matcher m = SYS_LINE.matcher(l);
                if (m.matches()) {
                    // 头部已经显示时间了，正文里再带一遍 "12-11 08:40:05.169 10683 10726 I" 就是自己抄自己
                    t = m.group(1).length() > 6 ? m.group(1).substring(6) : m.group(1);
                    lv = sysLevel(m.group(4));
                    msg = m.group(5);
                    meta = "pid " + m.group(2) + " · tid " + m.group(3);
                }
                out[i] = new String[]{t, lv, msg, meta, "-1", "0"};
            }
            sysParsedRows = out;
            sysParsedAt = at;
            return out;
        }
        // 只取最近 400 条：UI 最多显示 200 行，全量 2000 条格式化是浪费。
        // 暂停时仍用冻结的全量快照，保证复制/导出拿到用户停下那一刻看到的内容。
        return paused && frozenRows != null ? frozenRows : BridgeLog.rowsLast(400);
    }

    private void renderLogRows() {
        if (logHost == null) return;
        if ("现场".equals(logSource)) {
            renderSceneRows();
            return;
        }
        updateLogLive();
        // 全量重建会丢滚动位置：跟随开→回顶部看最新；跟随关→保持原位置看历史
        final int savedY = (logsScroll instanceof ScrollView)
            ? ((ScrollView) logsScroll).getScrollY() : 0;

        String[][] raw = currentRaw();
        long now = System.currentTimeMillis();

        // 搜索先过一遍：计数和列表必须基于同一份过滤结果，
        // 否则出现"全部 429"但列表只有几十条的错位
        // 顺序很重要：先折叠，再搜索。反过来搜同一句话时会把刚合掉的重复行又放回来。
        java.util.List<String[]> all = new java.util.ArrayList<String[]>(raw.length);
        for (String[] r : raw) all.add(r);
        final int rawCount = all.size();
        if ("系统".equals(logSource) && all.size() > 1) all = collapseSys(all);
        // 缓冲总数（折叠后、筛选前）——它不该跟着搜索框变，否则搜不到时 ENTRIES 显示 0 像丢日志
        final int buffered = all.size();

        java.util.List<String[]> rows = new java.util.ArrayList<String[]>(all.size());
        int info = 0;
        int debug = 0;
        int warn = 0;
        int error = 0;
        int rate = 0;
        for (String[] p : all) {
            if (!searchKey.isEmpty()) {
                String hay = (p[2] + " " + p[3] + " " + p[1]).toLowerCase(Locale.ROOT);
                if (!hay.contains(searchKey)) continue;
            }
            rows.add(p);
            if (p[1].equals(BridgeLog.DEBUG.name())) debug++;
            else if (p[1].equals(BridgeLog.WARN.name())) warn++;
            else if (p[1].equals(BridgeLog.ERROR.name())) error++;
            else info++;
            long ts = parseLong(p[5], 0);
            if (ts > 0 && now - ts >= 0 && now - ts < 60_000L) rate++;
        }

        if (logStatCards != null) {
            // 主数字显示真实缓冲总数（桥的全部条目），不再受"只渲染最近 400 条"影响
            int totalBuffered = "系统".equals(logSource) ? rawCount : BridgeLog.count();
            ((TextView) logStatCards[0].getChildAt(1)).setText(String.valueOf(totalBuffered));
            ((TextView) logStatCards[0].getChildAt(2)).setText(
                !searchKey.isEmpty() ? "匹配 " + rows.size() + " 条"
                    : (totalBuffered > buffered ? "显示最近 " + buffered + " 条" : "缓冲条目"));
            ((TextView) logStatCards[1].getChildAt(1)).setText(
                "系统".equals(logSource) ? "—" : rate + "/min");
            TextView f = (TextView) logStatCards[2].getChildAt(1);
            int fails = TermuxToolHost.totalErrors();
            f.setText(String.valueOf(fails));
            f.setTextColor(fails > 0 ? McpUi.RED : McpUi.TX);
        }

        if (logChipRow != null) {
            logChipRow.removeAllViews();
            String[][] chips = {{"全部", String.valueOf(rows.size())},
                {"INFO", String.valueOf(info)}, {"DEBUG", String.valueOf(debug)},
                {"WARN", String.valueOf(warn)}, {"ERROR", String.valueOf(error)}};
            for (final String[] c : chips) {
                String shown = "ERROR".equals(c[0]) ? "ERR" : c[0];
                TextView ch = McpUi.chip(this, shown + " " + c[1], c[0].equals(levelFilter));
                ch.setOnClickListener(v -> {
                    levelFilter = c[0];
                    lastRenderedSeq = -1;
                    // 只重画列表和 chip，不重建整页：以前这里 rebuildLogsPage 会把
                    // 搜索框一起重建，刚输入的关键字瞬间失焦
                    renderLogRows();
                });
                // 等分而不是 wrap_content：五个 chip 加起来比屏宽时最后一个会被切掉半截，
                // 而它偏偏是 ERR——最该看见的那个
                ch.setGravity(Gravity.CENTER);
                ch.setTextSize(9.5f);
                ch.setPadding(dp(6), dp(5), dp(6), dp(5));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.rightMargin = dp(3);
                logChipRow.addView(ch, lp);
            }
            if (logChipRow.getParent() instanceof HorizontalScrollView) {
                ((HorizontalScrollView) logChipRow.getParent()).scrollTo(0, 0);
            }
        }

        final int LIMIT = 200;
        java.util.List<String[]> list = new java.util.ArrayList<>();
        int matched = 0;
        for (int i = rows.size() - 1; i >= 0; i--) {
            String[] p = rows.get(i);
            if (!"全部".equals(levelFilter) && !levelFilter.equals(p[1])) continue;
            matched++;
            if (list.size() < LIMIT) list.add(p);
        }
        java.util.List<LogAdapter.Item> items = new java.util.ArrayList<LogAdapter.Item>();
        StringBuilder cap = new StringBuilder();
        if (list.isEmpty()) {
            boolean searching = !searchKey.isEmpty();
            boolean sysBusy = "系统".equals(logSource) && !SysLog.cacheReady();
            String title = searching ? "没有匹配的日志"
                : (sysBusy ? "正在读取系统日志…"
                    : ("系统".equals(logSource) ? "没有系统日志" : "还没有日志"));
            String sub = null;
            if (searching) {
                sub = "关键字「" + searchKey + "」在 " + rows.size() + " 条记录里没命中";
            } else if ("系统".equals(logSource) && !sysBusy) {
                sub = "logcat 里暂时没有本 uid 的输出";
            } else if (sysBusy) {
                sub = "读 logcat 需要一点时间，稍后自动出来";
            }
            items.add(LogAdapter.Item.empty(title, sub));
        } else {
            // 按分钟分组：每组作为一个整体 item，视觉与原 LinearLayout 版一致
            java.util.List<String[]> group = null;
            String minute = null;
            for (String[] p : list) {
                String m = p[0].length() >= 5 ? p[0].substring(0, 5) : p[0];
                if (!m.equals(minute)) {
                    if (group != null) items.add(LogAdapter.Item.group(group));
                    minute = m;
                    group = new java.util.ArrayList<String[]>();
                    group.add(p);
                } else {
                    group.add(p);
                }
                cap.append(p[0]).append("  ").append(p[1]).append("  ").append(p[2]);
                if (p[5] != null && p[5].startsWith("x") && p[5].length() > 2) {
                    cap.append("  ×").append(p[5].substring(1));
                }
                if (!p[3].isEmpty()) cap.append("  ").append(p[3]);
                cap.append('\n');
            }
            if (group != null) items.add(LogAdapter.Item.group(group));
            lastRenderedText = cap.toString();
            lastRenderedSource = logSource;
            // 只画 200 行是性能取舍，但必须说出来，否则"共 429 条"和滚到底就断会让人以为丢日志
            if (matched > list.size() || rawCount > rows.size()) {
                items.add(LogAdapter.Item.tail("以上是最近 " + list.size() + " 条，共 " + matched
                    + " 条 · 要看更早的用「导出」或加关键字缩小范围"
                    + (rawCount > rows.size() ? " · 原始 " + rawCount + " 条已合并重复" : "")));
            }
        }
        // 签名包含来源/过滤/时间/统计，避免同样内容反复 notify
        String sig = logSource + "|" + levelFilter + "|" + searchKey + "|" + list.size()
            + "|" + matched + "|" + cap.toString().hashCode();
        logAdapter.setItems(items, sig);
        lastRenderedSeq = BridgeLog.lastSeq();
        lastRenderAt = System.currentTimeMillis();

        final ScrollView sv = logsScroll instanceof ScrollView ? (ScrollView) logsScroll : null;
        if (sv != null) sv.post(() -> sv.scrollTo(0, follow ? 0 : savedY));
    }

    /**
     * 系统日志里同一句话会连着刷几十上百遍（SurfaceFlinger 的 LayerState 最典型），
     * 497 条里往往只有 5 件事。这里只折叠"连续且同消息"的段，数字和十六进制先归一化，
     * 免得 0000000… 长度不同就被当成新消息。次数写进 p[5] 前缀 x，渲染时变成徽标。
     */
    private java.util.List<String[]> collapseSys(java.util.List<String[]> rows) {
        // 一开始只合并"连续相同"，结果你截图里那三条 LayerState 中间夹了别的行就漏掉了。
        // 改成全局聚合：同一句话不管隔多远都算一条，时间推进到最近一次，次数记在 x 前缀里。
        java.util.Map<String, String[]> agg = new java.util.LinkedHashMap<String, String[]>();
        java.util.Map<String, Integer> cnt = new java.util.HashMap<String, Integer>();
        for (String[] p : rows) {
            String key = p[1] + "|" + p[2]
                .replaceAll("\\d+\\.\\d+", "#")      // 0.5 和 0 要归一类，否则 maskColor3/4 会被拆成两族
                .replaceAll("[0-9A-Fa-f]{4,}", "#")
                .replaceAll("\\d+", "#");
            String[] cur = agg.get(key);
            Integer c = cnt.get(key);
            if (cur == null) {
                String[] cp = p.clone();
                cp[5] = "x1";
                agg.put(key, cp);
                cnt.put(key, 1);
            } else {
                int n = (c == null ? 1 : c) + 1;
                cur[5] = "x" + n;
                cur[0] = p[0];
                cnt.put(key, n);
            }
        }
        java.util.List<String[]> out = new java.util.ArrayList<String[]>(agg.values());
        // 正序输出：下面 list 是倒着取的，这里必须保持旧→新
        java.util.Collections.sort(out, (a, b) -> a[0].compareTo(b[0]));
        return out;
    }

    /**
     * 「现场」来源：{@code crash-*.txt} / {@code anr-*.txt} 的列表。
     *
     * <p>这是没有无线调试时唯一能拿到"怎么死的"的通道——闪退堆栈和主线程卡死栈
     * 只写在应用私有目录，adb 也读不到。</p>
     */
    private void renderSceneRows() {
        updateLogLive();
        final int savedY = (logsScroll instanceof ScrollView)
            ? ((ScrollView) logsScroll).getScrollY() : 0;

        sceneItems = CrashFiles.list(this);
        if (logStatCards != null) {
            ((TextView) logStatCards[0].getChildAt(1)).setText(String.valueOf(sceneItems.size()));
            ((TextView) logStatCards[1].getChildAt(1)).setText("—");
            TextView f = (TextView) logStatCards[2].getChildAt(1);
            int fails = TermuxToolHost.totalErrors();
            f.setText(String.valueOf(fails));
            f.setTextColor(fails > 0 ? McpUi.RED : McpUi.TX);
        }
        if (logChipRow != null) logChipRow.removeAllViews();

        java.util.List<LogAdapter.Item> items = new java.util.ArrayList<LogAdapter.Item>();
        if (sceneItems.isEmpty()) {
            items.add(LogAdapter.Item.empty("没有崩溃记录",
                "到现在没有闪退，也没有主线程卡死。是确实没发生，不是没抓到。"));
        } else {
            for (int i = 0; i < sceneItems.size(); i++) {
                items.add(LogAdapter.Item.scene(String.valueOf(i)));
            }
            // 自动裁剪以前只在代码里，用户看见旧记录消失会以为丢了数据
            items.add(LogAdapter.Item.tail("长按可单独删除 · 崩溃保留最近 5 份、ANR 保留最近 3 份，更早的自动清掉"));
        }
        StringBuilder sceneSig = new StringBuilder("现场|");
        for (CrashFiles.Item it : sceneItems) {
            sceneSig.append(it.name).append(':').append(it.mtime).append(';');
        }
        logAdapter.setItems(items, sceneSig.toString());

        lastRenderAt = System.currentTimeMillis();
        final ScrollView sv = logsScroll instanceof ScrollView ? (ScrollView) logsScroll : null;
        if (sv != null) sv.post(() -> sv.scrollTo(0, savedY));
    }

    private View sceneRow(final CrashFiles.Item it) {
        LinearLayout row = McpUi.vertical(this);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));

        LinearLayout top = McpUi.horizontal(this);
        top.addView(mono(it.kind(), 10, it.anr ? McpUi.AMBER : McpUi.RED));
        TextView when = mono(it.when(), 10, McpUi.TX3);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wp.leftMargin = dp(8);
        top.addView(when, wp);
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(mono(it.sizeText(), 9.5f, McpUi.TX4));
        row.addView(top);

        TextView msg = txt(CrashFiles.summary(it), 12, McpUi.TX);
        msg.setMaxLines(2);
        msg.setEllipsize(TextUtils.TruncateAt.END);
        msg.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(7);
        row.addView(msg, mp);

        TextView more = txt("查看现场 ⌄", 10, McpUi.G2);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(6);
        row.addView(more, mlp);

        row.setOnClickListener(v -> showSceneDetail(it));
        row.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                .setTitle("删除 " + it.name + "？")
                .setMessage("删掉就找不回来了，建议先点开复制全文。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    it.file.delete();
                    toast("已删除 " + it.name);
                    // 来源 chip 上的数字也要跟着变，否则删完还挂着"现场 2"
                    renderSourceChips();
                    renderLogRows();
                })
                .show();
            return true;
        });
        return row;
    }

    /** 现场全文：等宽、可选中、可一键复制。 */
    private void showSceneDetail(final CrashFiles.Item it) {
        final String body = CrashFiles.read(it);
        TextView t = new TextView(this);
        t.setText(body);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(10);
        t.setTextColor(McpUi.TX);
        t.setTextIsSelectable(true);
        t.setLineSpacing(dp(4), 1f);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        ScrollView s = new ScrollView(this);
        s.addView(t, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        s.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(420)));
        new AlertDialog.Builder(this)
            .setTitle(it.name + " · " + it.sizeText())
            .setView(s)
            .setPositiveButton("复制", (d, w) -> {
                copy(body);
                toast("现场已复制");
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    /** 设计稿的分钟分隔条：mono 10 #464F48 + 右侧 1px 线。 */
    private View dayHeader(String text, int position) {
        LinearLayout day = McpUi.horizontal(this);
        LinearLayout.LayoutParams dp0 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp0.topMargin = dp(position == 0 ? 14 : 18);
        dp0.bottomMargin = dp(8);
        day.setLayoutParams(dp0);
        day.setPadding(dp(2), 0, dp(2), 0);
        day.addView(mono(text, 10, McpUi.TX4));
        View line = new View(this);
        line.setBackgroundColor(McpUi.LINE2);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, Math.max(1, dp(0.7f)), 1f);
        llp.leftMargin = dp(10);
        day.addView(line, llp);
        return day;
    }

    private View logRow(String[] p) {
        LinearLayout row = McpUi.vertical(this);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));

        LinearLayout top = McpUi.horizontal(this);
        top.addView(mono(p[0], 10, McpUi.TX3));
        TextView badge = McpUi.levelBadge(this, p[1]);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.leftMargin = dp(8);
        top.addView(badge, bp);
        if (p[5] != null && p[5].startsWith("x") && p[5].length() > 2) {
            // 折叠掉的重复次数：不写出来就等于悄悄吞日志，写出来一眼就知道"是刷屏不是新问题"
            TextView cnt = mono("×" + p[5].substring(1), 9.5f, McpUi.TX3);
            LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cnp.leftMargin = dp(6);
            top.addView(cnt, cnp);
        }
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        long dur = -1;
        try {
            dur = Long.parseLong(p[4]);
        } catch (Throwable ignored) {
        }
        if (dur >= 0) {
            // 统一 ms：列表、详情、BridgeLog 内部以前是三套精度（7.6s / 7.60s / 7600ms）
            top.addView(mono(dur + "ms", 9.5f, McpUi.TX4));
        }
        row.addView(top);

        TextView msg = txt(p[2], 12, McpUi.TX);
        msg.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(7);
        row.addView(msg, mp);

        if (!p[3].isEmpty()) {
            // 用时间戳+正文作唯一 key，重建后恢复展开状态
            final String key = p[0] + "|" + p[2];
            final boolean wasOpen = expandedLogs.contains(key);
            final TextView meta = mono(p[3], 10, McpUi.TX3);
            meta.setMaxLines(wasOpen ? Integer.MAX_VALUE : 2);
            meta.setEllipsize(wasOpen ? null : TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mpp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mpp.topMargin = dp(4);
            row.addView(meta, mpp);

            final TextView more = txt(wasOpen ? "收起 ⌃" : "展开详情 ⌄", 10, McpUi.G2);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = dp(6);
            row.addView(more, mlp);

            // 详情块延迟构建：收起时不建 Span、不做 split(" · ")。
            // 以前每行每秒都白建一次（300 行 × 1Hz），绝大多数结果永远看不到。
            final LinearLayout holder = new LinearLayout(this);
            holder.setOrientation(LinearLayout.VERTICAL);
            row.addView(holder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (wasOpen) holder.addView(makeDetail(p));

            more.setOnClickListener(v -> {
                boolean open = holder.getChildCount() == 0;
                holder.removeAllViews();
                if (open) holder.addView(makeDetail(p));
                more.setText(open ? "收起 ⌃" : "展开详情 ⌄");
                meta.setMaxLines(open ? Integer.MAX_VALUE : 2);
                meta.setEllipsize(open ? null : TextUtils.TruncateAt.END);
                if (open) expandedLogs.add(key);
                else expandedLogs.remove(key);
            });
        }

        // 点整行：详情弹窗 + 一键复制
        row.setOnClickListener(v -> showLogDetail(p));
        return row;
    }

    /** 一条日志展开后的代码块：time / level / duration / 元信息拆成 key: value。 */
    /** 详情块（延迟创建）：点击复制里面的内容。 */
    private TextView makeDetail(String[] p) {
        TextView det = detailCode(p);
        det.setOnClickListener(v -> {
            copy(det.getText().toString());
            toast("详情已复制");
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(9);
        det.setLayoutParams(dlp);
        return det;
    }

    private TextView detailCode(String[] p) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        long dur = -1;
        try {
            dur = Long.parseLong(p[4]);
        } catch (Throwable ignored) {
        }
        if (dur >= 0) kv(sb, "duration", dur + "ms", false);
        if (!p[3].isEmpty()) {
            StringBuilder plain = new StringBuilder();
            for (String token : p[3].split(" · ")) {
                int idx = token.indexOf(':');
                if (idx <= 0) idx = token.indexOf('=');
                if (idx > 0 && idx <= 14) {
                    kv(sb, token.substring(0, idx).trim(), token.substring(idx + 1).trim(), false);
                } else {
                    if (plain.length() > 0) plain.append(" · ");
                    plain.append(token.trim());
                }
            }
            if (plain.length() > 0) kv(sb, "src", plain.toString(), false);
        }
        TextView t = new TextView(this);
        t.setText(sb, TextView.BufferType.SPANNABLE);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(10);
        t.setLineSpacing(dp(4), 1f);
        t.setPadding(dp(10), dp(9), dp(10), dp(9));
        t.setBackground(McpUi.round(this, McpUi.SURFACE2, 8, McpUi.LINE2));
        return t;
    }

    private void kv(android.text.SpannableStringBuilder sb, String k, String v, boolean rawLevel) {
        int start = sb.length();
        sb.append(k).append(": ");
        sb.setSpan(new android.text.style.ForegroundColorSpan(McpUi.G2), start, start + k.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int vs = sb.length();
        sb.append(v);
        int color = v.startsWith("\"") ? McpUi.BLUE : McpUi.AMBER;
        sb.setSpan(new android.text.style.ForegroundColorSpan(color), vs, sb.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append('\n');
    }

    /** 一条日志的完整内容：不截断，可选中，可复制。 */
    private void showLogDetail(String[] p) {
        StringBuilder sb = new StringBuilder();
        sb.append(p[0]).append("  ").append(p[1]).append('\n').append(p[2]);
        if (!p[3].isEmpty()) sb.append('\n').append(p[3]);
        long dur = -1;
        try {
            dur = Long.parseLong(p[4]);
        } catch (Throwable ignored) {
        }
        if (dur >= 0) sb.append("\n耗时 ").append(dur).append("ms");
        final String full = sb.toString();

        TextView t = mono(full, 10.5f, McpUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView s = new ScrollView(this);
        s.addView(t);
        new AlertDialog.Builder(this)
            .setTitle("日志详情")
            .setView(s)
            .setPositiveButton("复制", (d, w) -> {
                copy(full);
                toast("已复制");
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    // ------------------------------------------------------------ 会话屏

    // 「最近结束」数据源统一在 McpShell.recentEnded()：所有 kill 路径（UI / MCP 工具 / 超时）
    // 都经 McpShell.killSession/killAll 汇聚记录，避免工具层关闭会话时漏记。

    private View buildSessions() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("会话", "TERMUX · MCP", "0 活跃", false));
        sessLive = lastLiveText;
        sessDot = lastLiveDot;

        LinearLayout stats = McpUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = McpUi.statCard(this, "ACTIVE", "0", "活跃会话");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = McpUi.statCard(this, "CMDS", "0", "会话内命令");
        stats.addView(c2, weight(1f, 9));
        LinearLayout c3 = McpUi.statCard(this, "UPTIME", "—", "服务运行");
        stats.addView(c3, weight(1f, 9));
        sessStatCards = new LinearLayout[]{c1, c2, c3};

        // 搜索框
        LinearLayout search = McpUi.horizontal(this);
        search.setBackground(McpUi.round(this, McpUi.SURFACE2, 10, McpUi.LINE2));
        search.setPadding(dp(12), dp(2), dp(12), dp(2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(14);
        b.addView(search, sp);
        search.addView(McpUi.icon(this, McpIconView.Kind.SEARCH, 15, McpUi.TX3));
        EditText input = new EditText(this);
        input.setHint("搜索会话 ID / 目录…");
        input.setHintTextColor(McpUi.TX3);
        input.setTextColor(McpUi.TX);
        input.setTextSize(12.5f);
        input.setBackground(null);
        input.setPadding(dp(10), dp(11), 0, dp(11));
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
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsp.topMargin = dp(12);
        b.addView(hs, hsp);
        LinearLayout chips = McpUi.horizontal(this);
        hs.addView(chips);
        for (String label : new String[]{"全部", "运行中", "空闲"}) {
            final String L = label;
            TextView ch = McpUi.chip(this, label, L.equals(sessFilter));
            ch.setOnClickListener(v -> {
                sessFilter = L;
                for (int i = 0; i < chips.getChildCount(); i++) {
                    View cv = chips.getChildAt(i);
                    if (!(cv instanceof TextView)) continue;
                    TextView ctv = (TextView) cv;
                    boolean sel = ctv.getText().toString().equals(L);
                    ctv.setTextColor(sel ? McpUi.G2 : McpUi.TX2);
                    ctv.setBackground(McpUi.round(this, sel ? McpUi.G_BG : McpUi.SURFACE2,
                        20, sel ? McpUi.G_LINE : McpUi.LINE2));
                }
                renderSessions();
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = dp(8);
            chips.addView(ch, cp);
        }

        LinearLayout liveHead = McpUi.groupHead(this, "活跃会话", "00");
        sessLiveCount = (TextView) liveHead.getChildAt(1);
        b.addView(liveHead);
        sessHost = McpUi.vertical(this);
        b.addView(sessHost);

        LinearLayout endedHead = McpUi.groupHead(this, "最近结束", "00");
        sessEndedCount = (TextView) endedHead.getChildAt(1);
        b.addView(endedHead);
        LinearLayout endedHost = McpUi.vertical(this);
        b.addView(endedHost);
        sessEndedHost = endedHost;

        // 操作按钮
        LinearLayout actions = McpUi.horizontal(this);
        actions.setPadding(0, dp(18), 0, 0);
        b.addView(actions);
        LinearLayout btnNew = actionButton(McpIconView.Kind.REFRESH, "新建会话", McpUi.G2);
        btnNew.setOnClickListener(v -> newSession());
        actions.addView(btnNew, weight(1f, 0));
        LinearLayout btnClean = actionButton(McpIconView.Kind.TRASH, "清理空闲", McpUi.TX2);
        btnClean.setOnClickListener(v -> cleanIdle());
        actions.addView(btnClean, weight(1f, 9));

        TextView foot = mono("空闲 30 分钟自动回收 · 也可手动清理", 9.5f, McpUi.TX4);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.topMargin = dp(18);
        b.addView(foot, fp);

        renderSessions();
        return s;
    }

    private LinearLayout sessEndedHost;
    private TextView sessLiveCount;
    private TextView sessEndedCount;
    private String sessQuery = "";

    private LinearLayout actionButton(McpIconView.Kind kind, String label, int color) {
        LinearLayout btn = McpUi.horizontal(this);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(McpUi.round(this, McpUi.SURFACE2, 10, McpUi.LINE2));
        btn.setPadding(0, dp(11), 0, dp(11));
        btn.addView(McpUi.icon(this, kind, 14, color));
        TextView t = txt(label, 11.5f, color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(7);
        btn.addView(t, lp);
        return btn;
    }

    private void renderSessions() {
        if (sessHost == null) return;
        java.util.List<String[]> rows = McpShell.listSessions();
        int alive = 0;
        for (String[] r : rows) if (Boolean.parseBoolean(r[1])) alive++;
        java.util.List<String[]> endedRows = McpShell.recentEnded();
        if (sessLiveCount != null) sessLiveCount.setText(pad2(alive));
        if (sessEndedCount != null) sessEndedCount.setText(pad2(endedRows.size()));

        if (sessLive != null) {
            sessLive.setText(alive + " 活跃");
            sessLive.setTextColor(alive > 0 ? McpUi.G2 : McpUi.TX3);
        }
        if (sessDot != null) sessDot.setAlpha(alive > 0 ? 1f : 0.35f);
        if (sessStatCards != null) {
            ((TextView) sessStatCards[0].getChildAt(1)).setText(String.valueOf(alive));
            int cmdSum = 0;
            for (String[] one : McpShell.listSessions()) {
                if (one.length > 3) {
                    try {
                        cmdSum += Integer.parseInt(one[3]);
                    } catch (Throwable ignored) {
                    }
                }
            }
            ((TextView) sessStatCards[1].getChildAt(1)).setText(String.valueOf(cmdSum));
            ((TextView) sessStatCards[2].getChildAt(1)).setText(uptimeText());
        }

        sessHost.removeAllViews();
        int shown = 0;
        for (String[] r : rows) {
            String id = r[0];
            boolean isAlive = Boolean.parseBoolean(r[1]);
            long last = parseLong(r[2], System.currentTimeMillis());
            if ("运行中".equals(sessFilter) && !isAlive) continue;
            if ("空闲".equals(sessFilter) && isAlive) continue;
            if (!sessQuery.isEmpty() && !id.toLowerCase().contains(sessQuery.toLowerCase())) continue;
            if (shown++ > 0) sessHost.addView(McpUi.divider(this, McpUi.LINE2, 14));

            String cwd = TermuxEnv.pretty(TermuxEnv.HOME);
            String ago = agoText(last);
            LinearLayout row = McpUi.row(this, McpIconView.Kind.TERMINAL,
                id + " · " + (isAlive ? "bash" : "已退出"),
                cwd + " · " + ago,
                isAlive ? "运行中" : "空闲",
                isAlive ? McpUi.G2 : McpUi.TX3, false);
            final String sid = id;
            row.setOnClickListener(v -> confirmKillSession(sid));
            row.setOnLongClickListener(v -> { showSessionDetail(sid); return true; });
            sessHost.addView(row);
        }
        if (shown == 0) {
            sessHost.addView(McpUi.row(this, McpIconView.Kind.TERMINAL,
                "没有匹配的会话", null, "—", McpUi.TX3, false));
        }

        // 最近结束
        if (sessEndedHost != null) {
            sessEndedHost.removeAllViews();
            if (endedRows.isEmpty()) {
                sessEndedHost.addView(McpUi.row(this, McpIconView.Kind.LIST,
                    "暂无已结束会话", null, "—", McpUi.TX3, false));
            } else {
                int i = 0;
                for (String[] e : endedRows) {
                    if (i >= 12) break; // 只画最近 12 条，避免 UI 卡顿
                    if (i++ > 0) sessEndedHost.addView(McpUi.divider(this, McpUi.LINE2, 14));
                    String ago = agoText(parseLong(e[1], System.currentTimeMillis()));
                    sessEndedHost.addView(McpUi.row(this, McpIconView.Kind.TERMINAL,
                        e[0] + " · bash", TermuxEnv.pretty(TermuxEnv.HOME),
                        ago, McpUi.TX3, false));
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
    private void refreshSessionsLive() {
        if (sessStatCards == null || sessLive == null) return;
        try {
            java.util.List<String[]> rows = McpShell.listSessions();
            java.util.List<String[]> ended = McpShell.recentEnded();
            int alive = 0;
            for (String[] r : rows) if (Boolean.parseBoolean(r[1])) alive++;
            if (sessLiveCount != null) sessLiveCount.setText(pad2(alive));
            if (sessEndedCount != null) sessEndedCount.setText(pad2(ended.size()));
            if (sessLive != null) sessLive.setText(alive + " 活跃");
            if (sessDot != null) sessDot.setAlpha(alive > 0 ? 1f : 0.35f);
            if (sessStatCards != null) {
                ((TextView) sessStatCards[0].getChildAt(1)).setText(String.valueOf(alive));
                int cmdSum2 = 0;
                for (String[] one : McpShell.listSessions()) {
                    if (one.length > 3) {
                        try {
                            cmdSum2 += Integer.parseInt(one[3]);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                ((TextView) sessStatCards[1].getChildAt(1)).setText(String.valueOf(cmdSum2));
                ((TextView) sessStatCards[2].getChildAt(1)).setText(uptimeText());
            }
            String sig = sessionSig(rows, ended);
            if (sessListSig == null || !sig.equals(sessListSig)) {
                sessListSig = sig;
                renderSessions(); // 列表结构变化才重建，避免每秒闪烁
            }
        } catch (Throwable ignore) {}
    }

    private void rebuildSessionsPage() {
        sessListSig = null; // 页面重建后按最新数据重算签名
        stage.removeView(sessionsScroll);
        sessionsScroll = buildSessions();
        stage.addView(sessionsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sessionsScroll.setVisibility(tab == TAB_SESSIONS ? View.VISIBLE : View.GONE);
    }

    private void newSession() {
        try {
            McpShell.Session s = McpShell.createSession();
            toast("已新建会话 " + s.id);
            renderSessions();
        } catch (Throwable e) {
            toast("新建失败: " + e.getMessage());
        }
    }

    private void cleanIdle() {
        long cutoff = System.currentTimeMillis() - 30 * 60 * 1000L;
        int n = 0;
        for (String[] r : McpShell.listSessions()) {
            long last = parseLong(r[2], 0);
            if (last > 0 && last < cutoff) {
                if (McpShell.killSession(r[0])) n++;
            }
        }
        toast(n > 0 ? "已清理 " + n + " 个空闲会话" : "没有超过 30 分钟的空闲会话");
        renderSessions();
    }

    private void confirmKillSession(final String id) {
        new AlertDialog.Builder(this)
            .setTitle("结束会话")
            .setMessage("结束会话 " + id + "？")
            .setPositiveButton("结束", (d, w) -> {
                if (McpShell.killSession(id)) {
                    toast("已结束 " + id);
                    renderSessions();
                }
            })
            // 取消只关闭确认框；会话详情改为长按会话行查看
            .setNegativeButton("取消", (d, w) -> d.dismiss())
            .show();
    }

    private void showSessionDetail(String id) {
        McpShell.Session s = McpShell.session(id);
        String detail = "会话 ID: " + id + "\n"
            + "状态: " + (s == null ? "已结束" : (s.alive() ? "运行中" : "已退出")) + "\n"
            + "工作目录: " + TermuxEnv.pretty(TermuxEnv.HOME) + "\n"
            + "最后使用: " + (s == null ? "—" : agoText(s.lastUsed));
        TextView t = mono(detail, 11, McpUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(dp(16), dp(16), dp(16), dp(16));
        ScrollView sv = new ScrollView(this);
        sv.addView(t);
        new AlertDialog.Builder(this).setTitle("会话详情").setView(sv)
            .setPositiveButton("关闭", null).show();
    }

    private long parseLong(String v, long def) {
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

    // ------------------------------------------------------------ 统计屏

    private View buildUsage() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("统计", "TERMUX · MCP", "今日", false));
        usageLive = lastLiveText;
        usageDot = lastLiveDot;

        LinearLayout stats = McpUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = McpUi.statCard(this, "CALLS",
            String.valueOf(TermuxToolHost.totalCalls()), "本次运行");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = McpUi.statCard(this, "SUCCESS", "—", "成功率");
        stats.addView(c2, weight(1f, 9));
        LinearLayout c3 = McpUi.statCard(this, "P95", "—", "P95 耗时");
        stats.addView(c3, weight(1f, 9));
        usageStatCards = new LinearLayout[]{c1, c2, c3};

        // 一屏只讲一个时间基准：三张卡、趋势、排行、错误分布都是"本次运行"，
        // 历史累计单独一行，不再让 380 和 29 并排互相打架
        TextView basis = mono("本次运行 · 历史累计 " + StatsStore.total() + " 次（跨重启保留）",
            10, McpUi.TX4);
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
        LinearLayout chips = McpUi.horizontal(this);
        hs.addView(chips);
        for (String label : new String[]{"今日", "7 天", "30 天"}) {
            final String L = label;
            TextView ch = McpUi.chip(this, label, "今日".equals(label));
            ch.setOnClickListener(v -> { usageRange = L; rebuildUsagePage(); });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = dp(8);
            chips.addView(ch, cp);
        }

        usageHost = McpUi.vertical(this);
        b.addView(usageHost);
        rankSig = "";
        errSig = "";

        TextView foot = mono("USAGE AGGREGATED · LOCAL ONLY", 9.5f, McpUi.TX4);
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
            sc.setTextColor(success >= 95 ? McpUi.G2 : (success >= 80 ? McpUi.AMBER : McpUi.RED));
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
            usageHost.addView(McpUi.groupHead(this, "调用趋势 · 24H", String.valueOf(sum(series))));
        } else if ("7 天".equals(usageRange)) {
            series = StatsStore.daily(7);
            xlabels = dateLabels(7, new int[]{0, 2, 4, 6});
            usageHost.addView(McpUi.groupHead(this, "调用趋势 · 7D", String.valueOf(sum(series))));
        } else {
            series = StatsStore.daily(30);
            xlabels = dateLabels(30, new int[]{0, 10, 20, 29});
            usageHost.addView(McpUi.groupHead(this, "调用趋势 · 30D", String.valueOf(sum(series))));
        }
        usageHost.addView(barChart(series, xlabels, McpUi.G));

        // === 工具调用排行 ===
        usageHost.addView(McpUi.groupHead(this, "工具调用排行 · 本次运行", "TOP 5"));
        usageRankCard = McpUi.card(this);
        usageHost.addView(usageRankCard, McpUi.matchWrap());
        fillRankCard();

        // === 错误分布（按工具故障次数，与 CALLS/SUCCESS 同源）===
        usageHost.addView(McpUi.groupHead(this, "工具失败 · 本次运行", "按工具"));
        usageErrCard = McpUi.card(this);
        usageHost.addView(usageErrCard, McpUi.matchWrap());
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
            usageRankCard.addView(McpUi.row(this, McpIconView.Kind.GRID,
                "还没有调用记录", null, "—", McpUi.TX3, false));
            return;
        }
        int maxC = (int) parseLong(ranks.get(0)[1], 1);
        for (int i = 0; i < ranks.size() && i < 5; i++) {
            if (i > 0) usageRankCard.addView(McpUi.divider(this, McpUi.LINE2, 12));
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
            usageErrCard.addView(McpUi.row(this, McpIconView.Kind.INFO,
                "无错误", "运行平稳", "0", McpUi.G2, false));
            return;
        }
        java.util.List<java.util.Map.Entry<String, Integer>> es =
            new java.util.ArrayList<java.util.Map.Entry<String, Integer>>(fails.entrySet());
        java.util.Collections.sort(es, (a, b) -> b.getValue() - a.getValue());
        int i = 0;
        for (java.util.Map.Entry<String, Integer> e : es) {
            if (i++ > 0) usageErrCard.addView(McpUi.divider(this, McpUi.LINE2, 12));
            usageErrCard.addView(rankRow2(e.getKey(), e.getValue(), McpUi.RED));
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
            sc.setTextColor(success >= 95 ? McpUi.G2 : (success >= 80 ? McpUi.AMBER : McpUi.RED));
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
        LinearLayout chart = McpUi.horizontal(this);
        chart.setPadding(0, dp(14), 0, dp(6));
        int max = 1;
        for (int v : values) if (v > max) max = v;
        int n = values.length;
        for (int i = 0; i < n; i++) {
            LinearLayout col = McpUi.vertical(this);
            col.setGravity(Gravity.BOTTOM);
            FrameLayout slot = new FrameLayout(this);
            View bar = new View(this);
            int h = Math.max(dp(3), Math.round(dp(68) * (values[i] / (float) max)));
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(9), h);
            bp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            bar.setLayoutParams(bp);
            bar.setBackground(McpUi.round(this, color, 3, 0));
            slot.addView(bar);
            col.addView(slot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            String lb = (i < labels.length) ? labels[i] : "";
            TextView t = mono(lb, 8f, McpUi.TX4);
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
        LinearLayout r = McpUi.horizontal(this);
        r.setPadding(dp(14), dp(10), dp(14), dp(10));
        TextView nm = mono(name, 10.5f, McpUi.TX2);
        r.addView(nm, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f));
        FrameLayout track = new FrameLayout(this);
        track.setBackground(McpUi.round(this, McpUi.SURFACE3, 3, 0));
        int w = Math.max(dp(4), Math.round(dp(80) * (value / (float) Math.max(1, max))));
        View fill = new View(this);
        fill.setBackground(McpUi.round(this, McpUi.G, 3, 0));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(w, dp(8));
        fp.gravity = Gravity.CENTER_VERTICAL;
        fill.setLayoutParams(fp);
        track.addView(fill);
        r.addView(track, new LinearLayout.LayoutParams(0, dp(8), 1f));
        TextView v = mono(String.valueOf(value), 11, McpUi.G2);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(
            dp(42), ViewGroup.LayoutParams.WRAP_CONTENT);
        vp.gravity = Gravity.END;
        r.addView(v, vp);
        return r;
    }

    private View rankRow2(String label, int value, int color) {
        LinearLayout r = McpUi.horizontal(this);
        r.setPadding(dp(14), dp(11), dp(14), dp(11));
        TextView nm = txt(label, 12, McpUi.TX2);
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
        LinearLayout bar = McpUi.horizontal(this);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(0xF70B0E0C);
        bar.setPadding(0, dp(8), 0, dp(10));

        bar.addView(tabItem(McpIconView.Kind.LAYERS, "服务", TAB_SERVICE));
        bar.addView(tabItem(McpIconView.Kind.GRID, "工具", TAB_TOOLS));
        bar.addView(tabItem(McpIconView.Kind.LIST, "日志", TAB_LOGS));
        bar.addView(tabItem(McpIconView.Kind.TERMINAL, "会话", TAB_SESSIONS));
        bar.addView(tabItem(McpIconView.Kind.PULSE, "统计", TAB_USAGE));
        return bar;
    }

    private View tabItem(McpIconView.Kind iconKind, String label, final int index) {
        LinearLayout item = McpUi.vertical(this);
        item.setGravity(Gravity.CENTER);
        item.setOnClickListener(v -> selectTab(index));

        McpIconView ic = McpUi.icon(this, iconKind, 18, McpUi.TX3);
        ic.setId(1000 + index * 2);
        item.addView(ic);

        TextView t = txt(label, 10, McpUi.TX3);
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
            int color = i == index ? McpUi.G : McpUi.TX3;
            View ic = findViewById(1000 + i * 2);
            TextView tv = findViewById(1001 + i * 2);
            if (ic instanceof McpIconView) ((McpIconView) ic).tint(color);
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
                McpPrefs.allowDangerous(this),
                TermuxToolHost.defaultRoots()).listTools();
            TermuxToolHost.LAST_COUNT = allTools.size();
            renderTools();
        }
        if (index == TAB_LOGS) rebuildLogsPage();
        if (index == TAB_SESSIONS) rebuildSessionsPage();
        if (index == TAB_USAGE) rebuildUsagePage();
    }

    // ------------------------------------------------------------ 交互

    private void copyUrl() {
        String url = McpPrefs.getTunnelUrl(this);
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

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("termux-mcp", s == null ? "" : s));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** 本机在局域网里的 IPv4，取不到就 127.0.0.1。 */
    private String localIp() {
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
        final String log = McpCrash.read(this);
        if (log == null) return;
        TextView t = mono(log, 9, McpUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView sc = new ScrollView(this);
        sc.addView(t);
        new AlertDialog.Builder(this)
            .setTitle("上次闪退的堆栈")
            .setView(sc)
            .setPositiveButton("复制", (d, w) -> copy(log))
            .setNeutralButton("清除", (d, w) -> McpCrash.clear(this))
            .setNegativeButton("关闭", null)
            .show();
    }

    private void showCrash(Throwable e) {
        java.io.StringWriter sw = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(sw));
        ScrollView s = new ScrollView(this);
        TextView t = mono("界面初始化失败\n\n" + sw, 10, McpUi.TX);
        t.setPadding(dp(16), dp(40), dp(16), dp(16));
        t.setTextIsSelectable(true);
        s.setBackgroundColor(McpUi.BG);
        s.addView(t);
        setContentView(s);
    }
}
