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


/** 设置页共享状态与通用 UI/格式化辅助。 */
public class SettingsBaseActivity extends Activity {
    int p95Samples;
    static final int TAB_SERVICE = 0;
    static final int TAB_TOOLS = 1;
    static final int TAB_LOGS = 2;
    static final int TAB_SESSIONS = 3;
    static final int TAB_USAGE = 4;

    int tab = TAB_SERVICE;
    static final int TAB_COUNT = 5;

    final Handler ui = new Handler(Looper.getMainLooper());
    /** 各 tab 上次刷新时刻：只在当前 tab 跑，且按各自间隔节流，避免每秒全量重建。 */
    final long[] lastTickAt = new long[TAB_COUNT];

    FrameLayout content;
    LinearLayout screen;
    FrameLayout stage;
    View serviceScroll;
    View toolsScroll;
    View logsScroll;
    View sessionsScroll;
    View usageScroll;
    View detailView;

    // 服务屏
    final List<TextView> liveTexts = new ArrayList<>();
    final List<View> liveDots = new ArrayList<>();
    TextView ovEndpoint;
    TextView ovMeta;
    SparkView spark;
    TextView tunValue;
    TextView tunSub;
    TextView toolsValue;
    TextView toolsSub;
    TextView tunPill;
    TextView urlText;
    final View[] railDots = new View[5];
    final TextView[] railLabels = new TextView[5];
    LinearLayout credList;
    LinearLayout shareList;
    /** 分享卡的重建签名：值没变就不重绘，免得每秒闪一下 */
    String shareSig;
    LinearLayout callList;
    TextView errLine;

    // 工具屏
    LinearLayout toolList;
    List<McpToolSpec> allTools = new ArrayList<>();
    String query = "";
    String chip = "全部";
    TextView toolsLive;
    View lastLiveBox;
    TextView lastLiveText;
    View lastLiveDot;
    TextView logsLive;
    View logsDot;
    TextView enabledStat;
    TextView enabledSub;
    TextView callsStat;
    TextView avgStat;

    // 日志屏
    LogScreen logScreen;
    SessionsScreen sessionsScreen;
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
    LinearLayout usageHost;
    LinearLayout[] usageStatCards;
    TextView usageBasis;
    LinearLayout usageRankCard;
    LinearLayout usageErrCard;
    String rankSig = "";
    /** 上一次真正画到屏幕上的那批条目：复制要拿"所见"，不是拿全量。 */
    String lastRenderedText = "";
    String lastRenderedSource = "";
    String errSig = "";
    TextView usageLive;
    View usageDot;
    String usageRange = "今日";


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

View pad(View v) {
        LinearLayout wrap = BridgeUi.vertical(this);
        wrap.setPadding(dp(16), 0, dp(16), 0);
        wrap.addView(v);
        return wrap;
    }

void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("termux-mcp", s == null ? "" : s));
    }

void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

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

String uptime(long ms) {
        long sec = ms / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        if (h > 0) return h + " 小时 " + m + " 分";
        if (m > 0) return m + " 分钟";
        return Math.max(1, sec) + " 秒";
    }

void copyUrl() {
        String url = BridgePrefs.getTunnelUrl(this);
        if (url.isEmpty()) {
            toast("还没有公网域名，长按此框可重启隧道");
            return;
        }
        copy(url + "/mcp");
        toast("端点已复制");
    }



int countOf(String chipName) {
        if ("全部".equals(chipName)) return allTools.size();
        int n = 0;
        for (McpToolSpec t : allTools) {
            if (chipName.equals(shortGroup(groupOf(t.name)))) n++;
        }
        return n;
    }

static String groupOf(String name) {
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

static String shortGroup(String g) {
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

static IconView.Kind iconOf(String name) {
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

String exampleFor(String tool, String key, String type) {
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

String sampleJson(McpToolSpec spec) {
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

long p95OfLogs() {
        java.util.List<Long> costs = new java.util.ArrayList<Long>();
        // P95 只看最近 400 条即可：更早的耗时对"当前性能"没有参考价值，且省掉全量格式化
        for (String[] p : BridgeLog.rowsLast(400)) {
            long ms = parseLong(p[4], -1);
            if (ms >= 0) costs.add(ms);
        }
        p95Samples = costs.size();
        return percentile(costs, 95);
    }

static String sig(java.util.Map<String, Integer> m) {
        java.util.List<String> ks = new java.util.ArrayList<String>(m.keySet());
        java.util.Collections.sort(ks);
        StringBuilder sb = new StringBuilder();
        for (String k : ks) sb.append(k).append('=').append(m.get(k)).append(';');
        return sb.toString();
    }

long floorDay(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

String[] sparseLabels(int len, int[] marks, String[] texts) {
        String[] out = new String[len];
        for (int i = 0; i < marks.length && i < texts.length; i++) {
            if (marks[i] >= 0 && marks[i] < len) out[marks[i]] = texts[i];
        }
        return out;
    }

String[] dateLabels(int days, int[] marks) {
        String[] out = new String[days];
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MM/dd", Locale.US);
        long today = floorDay(System.currentTimeMillis());
        for (int mark : marks) {
            if (mark < 0 || mark >= days) continue;
            out[mark] = sdf.format(new java.util.Date(today - mark * 86_400_000L));
        }
        return out;
    }

long percentile(java.util.List<Long> vals, int pct) {
        if (vals.isEmpty()) return 0;
        java.util.List<Long> cp = new java.util.ArrayList<Long>(vals);
        java.util.Collections.sort(cp);
        int i = (int) Math.ceil(cp.size() * (pct / 100.0)) - 1;
        if (i < 0) i = 0;
        if (i >= cp.size()) i = cp.size() - 1;
        return cp.get(i);
    }


    int sum(int[] a) { int s = 0; for (int v : a) s += v; return s; }


void showLastCrash() {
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


void showCrash(Throwable e) {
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
