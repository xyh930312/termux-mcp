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
import com.termux.app.mcp.core.ToolStats;
import com.termux.app.mcp.ui.overlay.IconView;
import com.termux.app.mcp.ui.overlay.SparkView;
import com.termux.app.mcp.ui.overlay.HeatGridView;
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


/** 用量统计页：卡片、图表、排行与错误统计。 */
public class SettingsUsageScreen extends SettingsToolsScreen {
View buildUsage() {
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

void renderUsage() {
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
        LinearLayout heatWrap = BridgeUi.vertical(this);
        heatWrap.setPadding(0, dp(12), 0, dp(2));
        HeatGridView heat = new HeatGridView(this);
        heat.setData(series, BridgeUi.G);
        heatWrap.addView(heat, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        usageHost.addView(heatWrap, BridgeUi.matchWrap());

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

void fillRankCard() {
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

void fillErrCard() {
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

void refreshUsageLive() {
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

void rebuildUsagePage() {
        stage.removeView(usageScroll);
        usageScroll = buildUsage();
        stage.addView(usageScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        usageScroll.setVisibility(tab == TAB_USAGE ? View.VISIBLE : View.GONE);
    }

View barChart(int[] values, String[] labels, int color) {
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

View rankRow(String name, int value, int max) {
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

View rankRow2(String label, int value, int color) {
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

}
