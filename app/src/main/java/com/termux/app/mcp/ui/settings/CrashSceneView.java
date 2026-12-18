package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.Entry;
import com.termux.app.mcp.infra.log.SysLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.TermuxApplication;
import com.termux.app.mcp.ui.overlay.IconView;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;
import java.util.Locale;

/** 崩溃/卡死现场列表与全文渲染。 */
final class CrashSceneView {
    private final BridgeSettingsActivity owner;
    private final LogScreen screen;
    private final LogStatsView stats;
    CrashSceneView(BridgeSettingsActivity owner, LogScreen screen, LogStatsView stats) {
        this.owner = owner; this.screen = screen; this.stats = stats;
    }

    void renderSceneRows() {
        screen.updateLogLive();
        final int savedY = (owner.logsScroll instanceof ScrollView)
            ? ((ScrollView) owner.logsScroll).getScrollY() : 0;

        owner.sceneItems = CrashFiles.list(owner);
        stats.updateScene(owner.sceneItems.size(), TermuxApplication.mcpDependencies().stats().totalErrors());
        if (owner.logChipRow != null) owner.logChipRow.removeAllViews();

        List<LogAdapter.Item> items = new ArrayList<LogAdapter.Item>();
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

    View sceneRow(final CrashFiles.Item it) {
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
                    screen.renderSourceChips();
                    screen.renderLogRows();
                })
                .show();
            return true;
        });
        return row;
    }

    /** 现场全文：等宽、可选中、可一键复制。 */
    void showSceneDetail(final CrashFiles.Item it) {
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
}
