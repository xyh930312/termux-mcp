package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.SysLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.TermuxApplication;
import com.termux.app.mcp.ui.overlay.IconView;
import android.app.AlertDialog;
import android.view.Gravity;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.recyclerview.widget.RecyclerView;
import java.util.*;

/**
 * 日志屏门面：页面骨架、工具栏与重建；导出、来源、列表、行与现场渲染分别委托子模块。
 */
public final class LogScreen {
    private final BridgeSettingsActivity owner;
    private final LogStatsView stats;
    private final LogExporter exporter;
    private final LogDetailView detail;
    private final CrashSceneView crashScene;
    private final LogRows rows;
    private final LogListRenderer list;
    private final LogSourceRenderer source;
    final LogAdapter.Host logViewHost;

    public LogScreen(BridgeSettingsActivity owner) {
        this.owner = owner;
        this.stats = new LogStatsView(owner);
        this.exporter = new LogExporter(owner);
        this.detail = new LogDetailView(owner);
        this.crashScene = new CrashSceneView(owner, this, stats);
        this.rows = new LogRows(owner, detail, crashScene);
        this.list = new LogListRenderer(owner, this, rows, stats, crashScene);
        this.source = new LogSourceRenderer(owner, this);
        this.logViewHost = rows.logViewHost;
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
        this.stats.bind(new LinearLayout[]{c1, c2, c3});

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
                    LogScreen.this.rebuildLogsPage();
                } else if ("跟随".equals(id)) {
                    owner.follow = !owner.follow;
                    t.setTextColor(owner.follow ? BridgeUi.G2 : BridgeUi.TX2);
                    owner.toast(owner.follow ? "跟随已开" : "跟随已关");
                    LogScreen.this.renderLogRows();
                } else if ("复制".equals(id)) {
                    String text = LogScreen.this.currentLogText();
                    owner.copy(text);
                    owner.toast("已复制 " + lineCount(text) + " 行（按当前筛选）");
                } else if ("导出".equals(id)) {
                    LogScreen.this.exportLogs();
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
                            LogScreen.this.rebuildLogsPage();
                        })
                        .show();
                } else {
                    BridgeLog.clear();
                    // 统计页那三张卡、排行、错误分布都读内存，不清掉会显得"清空没生效"
                    TermuxApplication.mcpDependencies().stats().clear();
                    owner.toast("已清空日志与本次运行统计");
                    LogScreen.this.rebuildLogsPage();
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
        LogScreen.this.renderSourceChips();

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
            LogScreen.this.renderLogRows();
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
        owner.logAdapter = new LogAdapter(rows.logViewHost);
        owner.logHost.setAdapter(owner.logAdapter);
        b.addView(owner.logHost, BridgeUi.matchWrap());
        // 探测 adb、刷新 logcat 快照都扔后台：这两个进程以前是主线程同步起的，
        // adb 没连上时会卡住整页渲染
        SysLog.probeAdb(() -> owner.runOnUiThread(() -> {
            if (!owner.isFinishing() && !owner.isDestroyed()) LogScreen.this.renderSourceChips();
        }));
        SysLog.refreshAsync();
        LogScreen.this.renderLogRows();
        return s;
    }

    private LinearLayout[] logStatCards;

    public void renderSourceChips() { source.renderSourceChips(); }
    public void maybeRenderLogs() { source.maybeRenderLogs(); }
    public String currentLogText() { return exporter.currentLogText(); }
    private int lineCount(String s) { return exporter.lineCount(s); }
    private void exportLogs() { exporter.exportLogs(); }
    public void renderLogRows() { list.renderLogRows(); }
    public void updateLogLive() { source.updateLogLive(); }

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
}
