package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.Entry;
import com.termux.app.mcp.infra.log.SysLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.server.TermuxToolHost;
import com.termux.app.mcp.ui.overlay.IconView;
import android.app.AlertDialog;
import android.view.Gravity;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.text.TextUtils;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.util.*;
import java.text.SimpleDateFormat;

/**
 * 日志屏：日志/场景/系统日志的渲染、筛选、导出与详情。
 * 从 BridgeSettingsActivity 按职责拆出，持有 owner 引用访问共享 UI 状态与辅助方法。
 */
public final class LogScreen {
    private final BridgeSettingsActivity owner;
    final LogAdapter.Host logViewHost;
    public LogScreen(BridgeSettingsActivity owner) {
        this.owner = owner;
        this.logViewHost = (item, position) -> {
        switch (item.type) {
            case LogAdapter.GROUP: { // 一个分钟分组：头 + 卡片 + 行 + 分隔线
                LinearLayout wrap = BridgeUi.vertical(owner);
                wrap.addView(dayHeader(item.rows.get(0)[0], position));
                LinearLayout card = BridgeUi.card(owner);
                wrap.addView(card, BridgeUi.matchWrap());
                for (int i = 0; i < item.rows.size(); i++) {
                    if (i > 0) card.addView(BridgeUi.divider(owner, BridgeUi.LINE2, 12));
                    card.addView(logRow(item.rows.get(i)));
                }
                return wrap;
            }
            case LogAdapter.SCENE: { // 崩溃现场卡：rows[0][0] 是 owner.sceneItems 下标
                int idx = (int) owner.parseLong(item.rows.get(0)[0], -1);
                if (idx < 0 || idx >= owner.sceneItems.size()) return null;
                LinearLayout card = BridgeUi.card(owner);
                card.addView(sceneRow(owner.sceneItems.get(idx)));
                return card;
            }
            case LogAdapter.TAIL: { // 尾部提示
                LinearLayout tail = BridgeUi.card(owner);
                tail.setPadding(owner.dp(14), owner.dp(12), owner.dp(14), owner.dp(12));
                TextView t = owner.txt(item.rows.get(0)[0], 10.5f, BridgeUi.TX4);
                t.setLineSpacing(owner.dp(3), 1f);
                tail.addView(t);
                return tail;
            }
            case LogAdapter.EMPTY: { // 空态
                LinearLayout empty = BridgeUi.card(owner);
                empty.addView(BridgeUi.row(owner, IconView.Kind.LIST,
                    item.rows.get(0)[0], item.rows.get(0)[1], "—", BridgeUi.TX3, false));
                return empty;
            }
            default:
                return null;
        }
        };
    }



    public View buildLogs() {
        ScrollView s = owner.page();
        LinearLayout b = owner.body(s);
        b.addView(owner.header("日志", "TERMUX · MCP", "实时", false));
        owner.logsLive = owner.lastLiveText;
        owner.logsDot = owner.lastLiveDot;

        LinearLayout stats = BridgeUi.horizontal(owner);
        stats.setPadding(0, owner.dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = BridgeUi.statCard(owner, "ENTRIES", "0", "缓冲条目");
        stats.addView(c1, owner.weight(1f, 0));
        LinearLayout c2 = BridgeUi.statCard(owner, "RATE", "0/min", "接收速率");
        stats.addView(c2, owner.weight(1f, 9));
        LinearLayout c3 = BridgeUi.statCard(owner, "FAILS", "0", "本次失败");
        stats.addView(c3, owner.weight(1f, 9));
        logStatCards = new LinearLayout[]{c1, c2, c3};

        // 操作条五个按钮等分整行，不再横向滚动（滚动会把最后一个按钮切掉半个）
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = owner.dp(14);
        LinearLayout tools = BridgeUi.horizontal(owner);
        b.addView(tools, tp);

        String[][] btns = {{"暂停", "PAUSE"}, {"跟随", "PULSE"}, {"复制", "COPY"},
            {"导出", "COPY"}, {"清空", "TRASH"}};
        for (String[] item : btns) {
            final String id = item[0];
            final String label = "暂停".equals(id) ? (owner.paused ? "继续" : "暂停") : id;
            LinearLayout btn = BridgeUi.horizontal(owner);
            btn.setGravity(Gravity.CENTER);
            btn.setBackground(BridgeUi.round(owner, BridgeUi.SURFACE2, 10, BridgeUi.LINE2));
            btn.setPadding(owner.dp(6), owner.dp(9), owner.dp(6), owner.dp(9));
            IconView.Kind kind = "暂停".equals(id)
                ? (owner.paused ? IconView.Kind.PLAY : IconView.Kind.PAUSE)
                : ("清空".equals(id) ? IconView.Kind.TRASH : IconView.Kind.valueOf(item[1]));
            btn.addView(BridgeUi.icon(owner, kind, 13,
                "跟随".equals(id) && owner.follow ? BridgeUi.G2 : BridgeUi.TX2));
            TextView t = owner.txt(label, 11.5f,
                "跟随".equals(id) && owner.follow ? BridgeUi.G2 : BridgeUi.TX2);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = owner.dp(6);
            btn.addView(t, lp);
            btn.setOnClickListener(v -> {
                if ("暂停".equals(id)) {
                    owner.paused = !owner.paused;
                    if (owner.paused) owner.frozenRows = BridgeLog.rows();
                    rebuildLogsPage();
                } else if ("跟随".equals(id)) {
                    owner.follow = !owner.follow;
                    t.setTextColor(owner.follow ? BridgeUi.G2 : BridgeUi.TX2);
                    owner.toast(owner.follow ? "跟随已开" : "跟随已关");
                    renderLogRows();
                } else if ("复制".equals(id)) {
                    String text = currentLogText();
                    owner.copy(text);
                    owner.toast("已复制 " + lineCount(text) + " 行（按当前筛选）");
                } else if ("导出".equals(id)) {
                    exportLogs();
                } else if ("现场".equals(owner.logSource)) {
                    final int n = CrashFiles.count(owner);
                    if (n == 0) {
                        owner.toast("没有现场文件");
                        return;
                    }
                    new AlertDialog.Builder(owner)
                        .setTitle("删除 " + n + " 份现场文件？")
                        .setMessage("崩溃和卡死记录删掉就找不回来了，建议先导出。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d, w) -> {
                            CrashFiles.deleteAll(owner);
                            owner.toast("已清空现场");
                            rebuildLogsPage();
                        })
                        .show();
                } else {
                    BridgeLog.clear();
                    // 统计页那三张卡、排行、错误分布都读内存，不清掉会显得"清空没生效"
                    TermuxToolHost.clearStats();
                    owner.toast("已清空日志与本次运行统计");
                    rebuildLogsPage();
                }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            bp.rightMargin = owner.dp(6);
            tools.addView(btn, bp);
        }

        // 来源切换：桥自己的日志 / 系统 logcat（本进程）
        HorizontalScrollView srcScroll = new HorizontalScrollView(owner);
        srcScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp2.topMargin = owner.dp(12);
        b.addView(srcScroll, sp2);
        owner.logSourceRow = BridgeUi.horizontal(owner);
        srcScroll.addView(owner.logSourceRow);
        renderSourceChips();

        // 关键字搜索：上千行时按级别筛不够用，真正想干的是搜 "tunnel"、"401"
        EditText se = new EditText(owner);
        se.setSingleLine(true);
        se.setTextSize(12);
        se.setTextColor(BridgeUi.TX);
        se.setHint("搜索关键字…");
        se.setHintTextColor(BridgeUi.TX4);
        se.setBackground(null);
        se.setPadding(owner.dp(12), owner.dp(9), owner.dp(6), owner.dp(9));
        se.setInputType(InputType.TYPE_CLASS_TEXT);
        se.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        se.setText(owner.searchKey);

        LinearLayout searchWrap = BridgeUi.horizontal(owner);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setBackground(BridgeUi.round(owner, BridgeUi.SURFACE2, 10, BridgeUi.LINE2));
        searchWrap.addView(se, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 有内容才出现的清除键：不然换关键字得点进输入框手动删
        final TextView clear = owner.mono("×", 17, BridgeUi.TX3);
        clear.setPadding(owner.dp(8), owner.dp(4), owner.dp(10), owner.dp(4));
        clear.setVisibility(owner.searchKey.isEmpty() ? View.GONE : View.VISIBLE);
        clear.setOnClickListener(v -> {
            se.setText("");
            owner.searchKey = "";
            clear.setVisibility(View.GONE);
            renderLogRows();
        });
        searchWrap.addView(clear);

        LinearLayout.LayoutParams sep = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sep.topMargin = owner.dp(10);
        searchWrap.setVisibility("现场".equals(owner.logSource) ? View.GONE : View.VISIBLE);
        b.addView(searchWrap, sep);
        owner.logSearch = se;
        se.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) {
                String v = s.toString().trim().toLowerCase(Locale.ROOT);
                clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                if (v.equals(owner.searchKey)) return;
                owner.searchKey = v;
                if (se != null) {
                    se.removeCallbacks(owner.logSearchRun);
                    se.postDelayed(owner.logSearchRun, 220);
                }
            }
        });

        HorizontalScrollView hs = new HorizontalScrollView(owner);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams hsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hsp.topMargin = owner.dp(8);
        b.addView(hs, hsp);
        owner.logChipRow = BridgeUi.horizontal(owner);
        hs.addView(owner.logChipRow);

        // 日志列表改用 RecyclerView：行容器由 LogAdapter 复用，外层仍是 ScrollView，
        // 用全展开 LayoutManager 让自身高度=内容高度，滚动交给外层，避免嵌套滚动冲突。
        owner.logHost = new RecyclerView(owner);
        owner.logHost.setLayoutManager(new LogAdapter.ExpandLayoutManager(owner));
        owner.logHost.setNestedScrollingEnabled(false);
        owner.logHost.setItemViewCacheSize(16);
        owner.logAdapter = new LogAdapter(logViewHost);
        owner.logHost.setAdapter(owner.logAdapter);
        b.addView(owner.logHost, BridgeUi.matchWrap());
        // 探测 adb、刷新 logcat 快照都扔后台：这两个进程以前是主线程同步起的，
        // adb 没连上时会卡住整页渲染
        SysLog.probeAdb(() -> owner.runOnUiThread(() -> {
            if (!owner.isFinishing() && !owner.isDestroyed()) renderSourceChips();
        }));
        SysLog.refreshAsync();
        renderLogRows();
        return s;
    }

    private LinearLayout[] logStatCards;

    public void renderSourceChips() {
        if (owner.logSourceRow == null) return;
        owner.logSourceRow.removeAllViews();
        int sceneCount = CrashFiles.count(owner);
        boolean adbOff = Boolean.FALSE.equals(SysLog.adbKnown());
        for (final String base : new String[]{"桥", "系统", "现场"}) {
            String label = base;
            if ("现场".equals(base) && sceneCount > 0) label = "现场 " + sceneCount;
            if ("系统".equals(base) && adbOff) label = "系统 · 未启用";
            TextView ch = BridgeUi.chip(owner, label, base.equals(owner.logSource));
            if ("系统".equals(base) && adbOff) ch.setTextColor(BridgeUi.TX4);
            ch.setOnClickListener(v -> {
                if ("系统".equals(base) && adbOff) {
                    owner.toast("无线调试未连接：Termux 里 adb connect 127.0.0.1:5555");
                    return;
                }
                if (base.equals(owner.logSource)) return;
                owner.logSource = base;
                // 换数据源就把旧关键字丢掉：从"桥"搜 tool 切到"系统"却满屏只有 tool，
                // 看着像系统只打了这些日志
                owner.searchKey = "";
                owner.lastRenderedSeq = -1;
                rebuildLogsPage();
            });
            // 连上无线调试后不用重启应用：长按"系统"重新探一次
            if ("系统".equals(base)) {
                ch.setOnLongClickListener(v -> {
                    SysLog.resetProbe();
                    SysLog.probeAdb(() -> owner.runOnUiThread(() -> {
                        if (owner.isFinishing() || owner.isDestroyed()) return;
                        renderSourceChips();
                        owner.toast(Boolean.TRUE.equals(SysLog.adbKnown())
                            ? "无线调试已连接" : "仍未连接，检查 adb connect");
                    }));
                    owner.toast("重新探测无线调试…");
                    return true;
                });
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = owner.dp(8);
            owner.logSourceRow.addView(ch, lp);
        }
        TextView dbg = BridgeUi.chip(owner, BridgeLog.verbose() ? "DEBUG 开" : "DEBUG 关",
            BridgeLog.verbose());
        dbg.setOnClickListener(v -> {
            BridgeLog.setVerbose(owner, !BridgeLog.verbose());
            renderSourceChips();
            owner.lastRenderedSeq = -1;
            renderLogRows();
        });
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp2.leftMargin = owner.dp(4);
        owner.logSourceRow.addView(dbg, dp2);
    }

    /**
     * ticker 每秒调一次，但只在真有新条目时才重建——以前这里是每秒无条件
     * removeAllViews + 重建 300 行（约 3000 个 View），主线程根本跑不完。
     */
    public void maybeRenderLogs() {
        long now = System.currentTimeMillis();
        // 现场是文件列表，变化不频繁；按时间间隔刷就够，不用比对 seq
        if ("现场".equals(owner.logSource)) {
            if (now - owner.lastRenderAt < 1500L) return;
            renderLogRows();
            return;
        }
        // 系统来源不是从 BridgeLog 来的，seq 永远不变：读后台快照，按时间间隔刷
        if ("系统".equals(owner.logSource)) {
            SysLog.refreshAsync();
            if (now - owner.lastRenderAt < 1200L) return;
            renderLogRows();
            return;
        }
        long seq = BridgeLog.lastSeq();
        if (seq == owner.lastRenderedSeq) return;
        if (now - owner.lastRenderAt < 400L) return;
        renderLogRows();
    }

    public String currentLogText() {
        // 复制 = 复制你看到的：以前系统来源直接吐 600 行原始 logcat，
        // 里面 95% 是同一句重复，粘到聊天里既长又看不出重点。要全量请用「导出」。
        if (owner.lastRenderedText != null && !owner.lastRenderedText.isEmpty()
            && owner.logSource.equals(owner.lastRenderedSource) && !"现场".equals(owner.logSource)) {
            return owner.lastRenderedText;
        }
        if ("系统".equals(owner.logSource)) return SysLog.text(600, null);
        if ("现场".equals(owner.logSource)) {
            StringBuilder sb = new StringBuilder();
            for (CrashFiles.Item it : CrashFiles.list(owner)) {
                sb.append("===== ").append(it.name).append("  ").append(it.when())
                    .append("  ").append(it.sizeText()).append(" =====\n");
                sb.append(CrashFiles.read(it)).append("\n\n");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        if (owner.paused && owner.frozenRows != null) {
            // 暂停后"复制"必须是冻结的那一份：以前这里直接读实时快照，
            // 用户停在第 300 行去复制，拿到的却是后面新刷进来的内容
            for (String[] p : owner.frozenRows) {
                if (!"全部".equals(owner.levelFilter) && !owner.levelFilter.equals(p[1])) continue;
                String line = p[0] + "  " + p[1] + "  " + p[2]
                    + (p[3].isEmpty() ? "" : "  " + p[3]);
                if (!owner.searchKey.isEmpty()
                    && !line.toLowerCase(Locale.ROOT).contains(owner.searchKey)) continue;
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
        for (Entry e : BridgeLog.snapshot()) {
            if (!"全部".equals(owner.levelFilter) && !owner.levelFilter.equals(e.level)) continue;
            String line = e.line();
            if (!owner.searchKey.isEmpty()
                && !line.toLowerCase(Locale.ROOT).contains(owner.searchKey)) continue;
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
        final String src = owner.logSource;
        // 现场内容必须先在 UI 线程取（它读的是渲染缓存），其余全部丢后台：
        // 系统来源要起一次 logcat 读 2000 行，同步做会把界面冻 0.3~2 秒
        final String sceneText = "现场".equals(src) ? currentLogText() : null;
        java.io.File d0 = owner.getExternalFilesDir(null);
        final java.io.File dir = d0 == null ? owner.getFilesDir() : d0;
        owner.toast("正在导出…");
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
                    java.util.List<CrashFiles.Item> scene = CrashFiles.list(owner);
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
                owner.runOnUiThread(() -> owner.toast("已导出 " + path));
            } catch (Throwable e) {
                owner.runOnUiThread(() -> owner.toast("导出失败: " + e));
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

    public void rebuildLogsPage() {
        while (owner.stage.getChildCount() > 0
            && owner.stage.getChildAt(0) != owner.serviceScroll
            && owner.stage.getChildAt(0) != owner.toolsScroll
            && owner.stage.getChildAt(0) != owner.sessionsScroll
            && owner.stage.getChildAt(0) != owner.usageScroll) {
            owner.stage.removeViewAt(0);
        }
        owner.stage.removeView(owner.logsScroll);
        owner.logsScroll = buildLogs();
        owner.stage.addView(owner.logsScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        owner.logsScroll.setVisibility(owner.tab == owner.TAB_LOGS ? View.VISIBLE : View.GONE);
    }

    public void updateLogLive() {
        if (owner.logsLive == null) return;
        // "现场"是磁盘上的文件快照，不是实时流，别写"实时"骗人
        if ("现场".equals(owner.logSource)) {
            owner.logsLive.setText("快照");
            owner.logsLive.setTextColor(BridgeUi.TX3);
            if (owner.logsDot != null) owner.logsDot.setAlpha(0.4f);
            return;
        }
        long dropped = BridgeLog.dropped();
        if (dropped > 0) {
            // logcat 异步队列溢出会丢日志：必须让用户看见，否则排障时以为没发生
            owner.logsLive.setText("丢 " + dropped);
            owner.logsLive.setTextColor(BridgeUi.RED);
        } else {
            owner.logsLive.setText(owner.paused ? "已暂停" : "实时");
            owner.logsLive.setTextColor(owner.paused ? BridgeUi.AMBER : BridgeUi.G2);
        }
        if (owner.logsDot != null) owner.logsDot.setAlpha(owner.paused ? 0.35f : 1f);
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

    public void renderLogRows() {
        if (owner.logHost == null) return;
        if ("现场".equals(owner.logSource)) {
            renderSceneRows();
            return;
        }
        updateLogLive();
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

        if (logStatCards != null) {
            // 主数字显示真实缓冲总数（桥的全部条目），不再受"只渲染最近 400 条"影响
            int totalBuffered = "系统".equals(owner.logSource) ? rawCount : BridgeLog.count();
            ((TextView) logStatCards[0].getChildAt(1)).setText(String.valueOf(totalBuffered));
            ((TextView) logStatCards[0].getChildAt(2)).setText(
                !owner.searchKey.isEmpty() ? "匹配 " + rows.size() + " 条"
                    : (totalBuffered > buffered ? "显示最近 " + buffered + " 条" : "缓冲条目"));
            ((TextView) logStatCards[1].getChildAt(1)).setText(
                "系统".equals(owner.logSource) ? "—" : rate + "/min");
            TextView f = (TextView) logStatCards[2].getChildAt(1);
            int fails = TermuxToolHost.totalErrors();
            f.setText(String.valueOf(fails));
            f.setTextColor(fails > 0 ? BridgeUi.RED : BridgeUi.TX);
        }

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
        final int savedY = (owner.logsScroll instanceof ScrollView)
            ? ((ScrollView) owner.logsScroll).getScrollY() : 0;

        owner.sceneItems = CrashFiles.list(owner);
        if (logStatCards != null) {
            ((TextView) logStatCards[0].getChildAt(1)).setText(String.valueOf(owner.sceneItems.size()));
            ((TextView) logStatCards[1].getChildAt(1)).setText("—");
            TextView f = (TextView) logStatCards[2].getChildAt(1);
            int fails = TermuxToolHost.totalErrors();
            f.setText(String.valueOf(fails));
            f.setTextColor(fails > 0 ? BridgeUi.RED : BridgeUi.TX);
        }
        if (owner.logChipRow != null) owner.logChipRow.removeAllViews();

        java.util.List<LogAdapter.Item> items = new java.util.ArrayList<LogAdapter.Item>();
        if (owner.sceneItems.isEmpty()) {
            items.add(LogAdapter.Item.empty("没有崩溃记录",
                "到现在没有闪退，也没有主线程卡死。是确实没发生，不是没抓到。"));
        } else {
            for (int i = 0; i < owner.sceneItems.size(); i++) {
                items.add(LogAdapter.Item.scene(String.valueOf(i)));
            }
            // 自动裁剪以前只在代码里，用户看见旧记录消失会以为丢了数据
            items.add(LogAdapter.Item.tail("长按可单独删除 · 崩溃保留最近 5 份、ANR 保留最近 3 份，更早的自动清掉"));
        }
        StringBuilder sceneSig = new StringBuilder("现场|");
        for (CrashFiles.Item it : owner.sceneItems) {
            sceneSig.append(it.name).append(':').append(it.mtime).append(';');
        }
        owner.logAdapter.setItems(items, sceneSig.toString());

        owner.lastRenderAt = System.currentTimeMillis();
        final ScrollView sv = owner.logsScroll instanceof ScrollView ? (ScrollView) owner.logsScroll : null;
        if (sv != null) sv.post(() -> sv.scrollTo(0, savedY));
    }

    private View sceneRow(final CrashFiles.Item it) {
        LinearLayout row = BridgeUi.vertical(owner);
        row.setPadding(owner.dp(12), owner.dp(11), owner.dp(12), owner.dp(11));

        LinearLayout top = BridgeUi.horizontal(owner);
        top.addView(owner.mono(it.kind(), 10, it.anr ? BridgeUi.AMBER : BridgeUi.RED));
        TextView when = owner.mono(it.when(), 10, BridgeUi.TX3);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wp.leftMargin = owner.dp(8);
        top.addView(when, wp);
        top.addView(new View(owner), new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(owner.mono(it.sizeText(), 9.5f, BridgeUi.TX4));
        row.addView(top);

        TextView msg = owner.txt(CrashFiles.summary(it), 12, BridgeUi.TX);
        msg.setMaxLines(2);
        msg.setEllipsize(TextUtils.TruncateAt.END);
        msg.setLineSpacing(owner.dp(2), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = owner.dp(7);
        row.addView(msg, mp);

        TextView more = owner.txt("查看现场 ⌄", 10, BridgeUi.G2);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = owner.dp(6);
        row.addView(more, mlp);

        row.setOnClickListener(v -> showSceneDetail(it));
        row.setOnLongClickListener(v -> {
            new AlertDialog.Builder(owner)
                .setTitle("删除 " + it.name + "？")
                .setMessage("删掉就找不回来了，建议先点开复制全文。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    it.file.delete();
                    owner.toast("已删除 " + it.name);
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
        TextView t = new TextView(owner);
        t.setText(body);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(10);
        t.setTextColor(BridgeUi.TX);
        t.setTextIsSelectable(true);
        t.setLineSpacing(owner.dp(4), 1f);
        t.setPadding(owner.dp(14), owner.dp(12), owner.dp(14), owner.dp(12));
        ScrollView s = new ScrollView(owner);
        s.addView(t, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        s.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, owner.dp(420)));
        new AlertDialog.Builder(owner)
            .setTitle(it.name + " · " + it.sizeText())
            .setView(s)
            .setPositiveButton("复制", (d, w) -> {
                owner.copy(body);
                owner.toast("现场已复制");
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    /** 设计稿的分钟分隔条：mono 10 #464F48 + 右侧 1px 线。 */
    private View dayHeader(String text, int position) {
        LinearLayout day = BridgeUi.horizontal(owner);
        LinearLayout.LayoutParams dp0 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp0.topMargin = owner.dp(position == 0 ? 14 : 18);
        dp0.bottomMargin = owner.dp(8);
        day.setLayoutParams(dp0);
        day.setPadding(owner.dp(2), 0, owner.dp(2), 0);
        day.addView(owner.mono(text, 10, BridgeUi.TX4));
        View line = new View(owner);
        line.setBackgroundColor(BridgeUi.LINE2);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, Math.max(1, owner.dp(0.7f)), 1f);
        llp.leftMargin = owner.dp(10);
        day.addView(line, llp);
        return day;
    }

    private View logRow(String[] p) {
        LinearLayout row = BridgeUi.vertical(owner);
        row.setPadding(owner.dp(12), owner.dp(11), owner.dp(12), owner.dp(11));

        LinearLayout top = BridgeUi.horizontal(owner);
        top.addView(owner.mono(p[0], 10, BridgeUi.TX3));
        TextView badge = BridgeUi.levelBadge(owner, p[1]);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.leftMargin = owner.dp(8);
        top.addView(badge, bp);
        if (p[5] != null && p[5].startsWith("x") && p[5].length() > 2) {
            // 折叠掉的重复次数：不写出来就等于悄悄吞日志，写出来一眼就知道"是刷屏不是新问题"
            TextView cnt = owner.mono("×" + p[5].substring(1), 9.5f, BridgeUi.TX3);
            LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cnp.leftMargin = owner.dp(6);
            top.addView(cnt, cnp);
        }
        top.addView(new View(owner), new LinearLayout.LayoutParams(0, 1, 1f));

        long dur = -1;
        try {
            dur = Long.parseLong(p[4]);
        } catch (Throwable ignored) {
        }
        if (dur >= 0) {
            // 统一 ms：列表、详情、BridgeLog 内部以前是三套精度（7.6s / 7.60s / 7600ms）
            top.addView(owner.mono(dur + "ms", 9.5f, BridgeUi.TX4));
        }
        row.addView(top);

        TextView msg = owner.txt(p[2], 12, BridgeUi.TX);
        msg.setLineSpacing(owner.dp(2), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = owner.dp(7);
        row.addView(msg, mp);

        if (!p[3].isEmpty()) {
            // 用时间戳+正文作唯一 key，重建后恢复展开状态
            final String key = p[0] + "|" + p[2];
            final boolean wasOpen = owner.expandedLogs.contains(key);
            final TextView meta = owner.mono(p[3], 10, BridgeUi.TX3);
            meta.setMaxLines(wasOpen ? Integer.MAX_VALUE : 2);
            meta.setEllipsize(wasOpen ? null : TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams mpp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mpp.topMargin = owner.dp(4);
            row.addView(meta, mpp);

            final TextView more = owner.txt(wasOpen ? "收起 ⌃" : "展开详情 ⌄", 10, BridgeUi.G2);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = owner.dp(6);
            row.addView(more, mlp);

            // 详情块延迟构建：收起时不建 Span、不做 split(" · ")。
            // 以前每行每秒都白建一次（300 行 × 1Hz），绝大多数结果永远看不到。
            final LinearLayout holder = new LinearLayout(owner);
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
                if (open) owner.expandedLogs.add(key);
                else owner.expandedLogs.remove(key);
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
            owner.copy(det.getText().toString());
            owner.toast("详情已复制");
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = owner.dp(9);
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
        TextView t = new TextView(owner);
        t.setText(sb, TextView.BufferType.SPANNABLE);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(10);
        t.setLineSpacing(owner.dp(4), 1f);
        t.setPadding(owner.dp(10), owner.dp(9), owner.dp(10), owner.dp(9));
        t.setBackground(BridgeUi.round(owner, BridgeUi.SURFACE2, 8, BridgeUi.LINE2));
        return t;
    }

    private void kv(android.text.SpannableStringBuilder sb, String k, String v, boolean rawLevel) {
        int start = sb.length();
        sb.append(k).append(": ");
        sb.setSpan(new android.text.style.ForegroundColorSpan(BridgeUi.G2), start, start + k.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int vs = sb.length();
        sb.append(v);
        int color = v.startsWith("\"") ? BridgeUi.BLUE : BridgeUi.AMBER;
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

        TextView t = owner.mono(full, 10.5f, BridgeUi.TX);
        t.setTextIsSelectable(true);
        t.setPadding(owner.dp(16), owner.dp(12), owner.dp(16), owner.dp(12));
        ScrollView s = new ScrollView(owner);
        s.addView(t);
        new AlertDialog.Builder(owner)
            .setTitle("日志详情")
            .setView(s)
            .setPositiveButton("复制", (d, w) -> {
                owner.copy(full);
                owner.toast("已复制");
            })
            .setNegativeButton("关闭", null)
            .show();
    }

}
