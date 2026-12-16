package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.SysLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.server.TermuxToolHost;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 日志列表数据过滤、统计、分组与适配器刷新。 */
final class LogListRenderer {
    private static final Pattern SYS_LINE = Pattern.compile(
        "^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+)\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEFA])\\s+(.*)$");
    private final BridgeSettingsActivity owner;
    private final LogScreen screen;
    private final LogRows rows;
    private final LogStatsView stats;
    private final CrashSceneView crashScene;
    LogListRenderer(BridgeSettingsActivity owner, LogScreen screen, LogRows rows,
                    LogStatsView stats, CrashSceneView crashScene) {
        this.owner = owner; this.screen = screen; this.rows = rows;
        this.stats = stats; this.crashScene = crashScene;
    }

    private static String sysLevel(String c) {
        if ("E".equals(c) || "F".equals(c) || "A".equals(c)) return BridgeLog.ERROR.name();
        if ("W".equals(c)) return BridgeLog.WARN.name();
        if ("D".equals(c) || "V".equals(c)) return BridgeLog.DEBUG.name();
        return BridgeLog.INFO.name();
    }

    String[][] currentRaw() {
        if ("系统".equals(owner.logSource)) {
            // 源没变就复用解析结果：正则 + 聚合原来每次渲染都全量重算
            long at = SysLog.cacheAt();
            if (owner.sysParsedRows != null && at == owner.sysParsedAt) return owner.sysParsedRows;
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
            owner.sysParsedRows = out;
            owner.sysParsedAt = at;
            return out;
        }
        // 只取最近 400 条：UI 最多显示 200 行，全量 2000 条格式化是浪费。
        // 暂停时仍用冻结的全量快照，保证复制/导出拿到用户停下那一刻看到的内容。
        return owner.paused && owner.frozenRows != null ? owner.frozenRows : BridgeLog.rowsLast(400);
    }

    void renderLogRows() {
        if (owner.logHost == null) return;
        if ("现场".equals(owner.logSource)) {
            crashScene.renderSceneRows();
            return;
        }
        screen.updateLogLive();
        // 全量重建会丢滚动位置：跟随开→回顶部看最新；跟随关→保持原位置看历史
        final int savedY = (owner.logsScroll instanceof ScrollView)
            ? ((ScrollView) owner.logsScroll).getScrollY() : 0;

        String[][] raw = currentRaw();
        long now = System.currentTimeMillis();

        // 搜索先过一遍：计数和列表必须基于同一份过滤结果，
        // 否则出现"全部 429"但列表只有几十条的错位
        // 顺序很重要：先折叠，再搜索。反过来搜同一句话时会把刚合掉的重复行又放回来。
        java.util.List<String[]> all = new java.util.ArrayList<String[]>(raw.length);
        for (String[] r : raw) all.add(r);
        final int rawCount = all.size();
        if ("系统".equals(owner.logSource) && all.size() > 1) all = collapseSys(all);
        // 缓冲总数（折叠后、筛选前）——它不该跟着搜索框变，否则搜不到时 ENTRIES 显示 0 像丢日志
        final int buffered = all.size();

        java.util.List<String[]> rows = new java.util.ArrayList<String[]>(all.size());
        int info = 0;
        int debug = 0;
        int warn = 0;
        int error = 0;
        int rate = 0;
        for (String[] p : all) {
            if (!owner.searchKey.isEmpty()) {
                String hay = (p[2] + " " + p[3] + " " + p[1]).toLowerCase(Locale.ROOT);
                if (!hay.contains(owner.searchKey)) continue;
            }
            rows.add(p);
            if (p[1].equals(BridgeLog.DEBUG.name())) debug++;
            else if (p[1].equals(BridgeLog.WARN.name())) warn++;
            else if (p[1].equals(BridgeLog.ERROR.name())) error++;
            else info++;
            long ts = owner.parseLong(p[5], 0);
            if (ts > 0 && now - ts >= 0 && now - ts < 60_000L) rate++;
        }

        int totalBuffered = "系统".equals(owner.logSource) ? rawCount : BridgeLog.count();
        String subText = !owner.searchKey.isEmpty() ? "匹配 " + rows.size() + " 条"
            : (totalBuffered > buffered ? "显示最近 " + buffered + " 条" : "缓冲条目");
        String rateText = "系统".equals(owner.logSource) ? "—" : rate + "/min";
        stats.updateEntries(totalBuffered, subText, rateText, TermuxToolHost.totalErrors());

        if (owner.logChipRow != null) {
            owner.logChipRow.removeAllViews();
            String[][] chips = {{"全部", String.valueOf(rows.size())},
                {"INFO", String.valueOf(info)}, {"DEBUG", String.valueOf(debug)},
                {"WARN", String.valueOf(warn)}, {"ERROR", String.valueOf(error)}};
            for (final String[] c : chips) {
                String shown = "ERROR".equals(c[0]) ? "ERR" : c[0];
                TextView ch = BridgeUi.chip(owner, shown + " " + c[1], c[0].equals(owner.levelFilter));
                ch.setOnClickListener(v -> {
                    owner.levelFilter = c[0];
                    owner.lastRenderedSeq = -1;
                    // 只重画列表和 chip，不重建整页：以前这里 rebuildLogsPage 会把
                    // 搜索框一起重建，刚输入的关键字瞬间失焦
                    renderLogRows();
                });
                // 等分而不是 wrap_content：五个 chip 加起来比屏宽时最后一个会被切掉半截，
                // 而它偏偏是 ERR——最该看见的那个
                ch.setGravity(Gravity.CENTER);
                ch.setTextSize(9.5f);
                ch.setPadding(owner.dp(6), owner.dp(5), owner.dp(6), owner.dp(5));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.rightMargin = owner.dp(3);
                owner.logChipRow.addView(ch, lp);
            }
            if (owner.logChipRow.getParent() instanceof HorizontalScrollView) {
                ((HorizontalScrollView) owner.logChipRow.getParent()).scrollTo(0, 0);
            }
        }

        final int LIMIT = 200;
        java.util.List<String[]> list = new java.util.ArrayList<>();
        int matched = 0;
        for (int i = rows.size() - 1; i >= 0; i--) {
            String[] p = rows.get(i);
            if (!"全部".equals(owner.levelFilter) && !owner.levelFilter.equals(p[1])) continue;
            matched++;
            if (list.size() < LIMIT) list.add(p);
        }
        java.util.List<LogAdapter.Item> items = new java.util.ArrayList<LogAdapter.Item>();
        StringBuilder cap = new StringBuilder();
        if (list.isEmpty()) {
            boolean searching = !owner.searchKey.isEmpty();
            boolean sysBusy = "系统".equals(owner.logSource) && !SysLog.cacheReady();
            String title = searching ? "没有匹配的日志"
                : (sysBusy ? "正在读取系统日志…"
                    : ("系统".equals(owner.logSource) ? "没有系统日志" : "还没有日志"));
            String sub = null;
            if (searching) {
                sub = "关键字「" + owner.searchKey + "」在 " + rows.size() + " 条记录里没命中";
            } else if ("系统".equals(owner.logSource) && !sysBusy) {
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
            owner.lastRenderedText = cap.toString();
            owner.lastRenderedSource = owner.logSource;
            // 只画 200 行是性能取舍，但必须说出来，否则"共 429 条"和滚到底就断会让人以为丢日志
            if (matched > list.size() || rawCount > rows.size()) {
                items.add(LogAdapter.Item.tail("以上是最近 " + list.size() + " 条，共 " + matched
                    + " 条 · 要看更早的用「导出」或加关键字缩小范围"
                    + (rawCount > rows.size() ? " · 原始 " + rawCount + " 条已合并重复" : "")));
            }
        }
        // 签名包含来源/过滤/时间/统计，避免同样内容反复 notify
        String sig = owner.logSource + "|" + owner.levelFilter + "|" + owner.searchKey + "|" + list.size()
            + "|" + matched + "|" + cap.toString().hashCode();
        owner.logAdapter.setItems(items, sig);
        owner.lastRenderedSeq = BridgeLog.lastSeq();
        owner.lastRenderAt = System.currentTimeMillis();

        final ScrollView sv = owner.logsScroll instanceof ScrollView ? (ScrollView) owner.logsScroll : null;
        if (sv != null) sv.post(() -> sv.scrollTo(0, owner.follow ? 0 : savedY));
    }

    /**
     * 系统日志里同一句话会连着刷几十上百遍（SurfaceFlinger 的 LayerState 最典型），
     * 497 条里往往只有 5 件事。这里只折叠"连续且同消息"的段，数字和十六进制先归一化，
     * 免得 0000000… 长度不同就被当成新消息。次数写进 p[5] 前缀 x，渲染时变成徽标。
     */
    java.util.List<String[]> collapseSys(java.util.List<String[]> rows) {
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
}
