package com.termux.app.mcp.ui.settings;
import java.util.HashMap;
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
import com.termux.app.TermuxApplication;
import com.termux.app.mcp.core.ToolStats;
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


/** 工具页：工具列表、筛选、详情与测试执行。 */
public class SettingsToolsScreen extends SettingsServiceScreen {
    protected ToolStats stats() { return TermuxApplication.mcpDependencies().stats(); }

View buildTools() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("工具", "TERMUX · MCP", "— 就绪", false));
        toolsLive = lastLiveText;   // 显式绑定工具屏的实时标签，不靠 header 副作用（header 会被其它屏覆盖）

        LinearLayout stats = BridgeUi.horizontal(this);
        stats.setPadding(0, dp(16), 0, 0);
        b.addView(stats);
        LinearLayout c1 = BridgeUi.statCard(this, "ENABLED", "—/—", "已启用");
        stats.addView(c1, weight(1f, 0));
        LinearLayout c2 = BridgeUi.statCard(this, "CALLS", "0", "本次调用");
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

void refreshEnabledStat() {
        Set<String> disabled = new HashSet<>(BridgePrefs.getDisabledTools(this));
        int enabled = 0;
        for (McpToolSpec t : allTools) if (!disabled.contains(t.name)) enabled++;
        if (enabledStat != null) enabledStat.setText(String.valueOf(enabled));
        // 100/100 这种七字符数字在窄卡里会折成两行，分母挪到副标题
        if (enabledSub != null) enabledSub.setText("已启用 / 共 " + allTools.size());
        if (toolsLive != null) toolsLive.setText(enabled + " 就绪");
    }

void refreshToolsLive() {
        if (allTools.isEmpty()) return;
        try {
            refreshEnabledStat();
            if (callsStat != null) callsStat.setText(String.valueOf(stats().totalCalls()));
            if (avgStat != null) {
                long avg = stats().totalAvg();
                avgStat.setText(avg <= 0 ? "—" : avg + "ms");
            }
        } catch (Throwable ignore) {}
    }

void renderTools() {
        if (allTools.isEmpty()) {
            // 传 null context 跳过 TermuxToolHost.listTools() 的禁用过滤，
            // 让工具屏始终展示完整清单，被禁用的工具以灰色开关留在列表里，
            // 用户可以在界面上重新启用（否则禁用后从列表消失、无法恢复）。
            // 服务端 tools/list 仍用带 context 的 host，按 disabled 正常过滤。
            allTools = new TermuxToolHost(null, 60_000L, 600_000L,
                BridgePrefs.allowDangerous(this),
                TermuxToolHost.defaultRoots(), TermuxApplication.mcpDependencies()).listTools();
            com.termux.app.TermuxApplication.mcpDependencies().stats().lastCount = allTools.size();
        }
        refreshEnabledStat();
        callsStat.setText(String.valueOf(stats().totalCalls()));
        long avg = stats().totalAvg();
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

View toolRow(McpToolSpec spec, boolean on) {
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

        TextView cnt = mono(String.valueOf(stats().callsOf(spec.name)), 10.5f, BridgeUi.TX3);
        LinearLayout.LayoutParams cnp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cnp.rightMargin = dp(6);
        r.addView(cnt, cnp);

        ToggleView sw = BridgeUi.toggle(this, on, checked -> {
            Set<String> set = new HashSet<>(BridgePrefs.getDisabledTools(this));
            if (checked) set.remove(spec.name);
            else set.add(spec.name);
            BridgePrefs.setDisabledTools(this, set);
            // 服务端 listTools/callTool 每次实时读禁用集；同时广播 list_changed 让客户端刷新
            TermuxMcpServer.notifyToolsChanged();
            refreshEnabledStat();
        });
        r.addView(sw);

        r.setOnClickListener(v -> showToolDetail(spec));
        return r;
    }

void showToolDetail(McpToolSpec spec) {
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
        List<String> tagList = new ArrayList<>();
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
        int tcalls = stats().callsOf(spec.name);
        int terrs = stats().errorsOf(spec.name);
        double tsuccess = tcalls == 0 ? 100.0 : (100.0 * (tcalls - terrs) / tcalls);
        if (tsuccess < 0) tsuccess = 0;
        stat.addView(BridgeUi.statCard(this, "CALLS",
            String.valueOf(tcalls), "本次调用"), weight(1f, 0));
        stat.addView(BridgeUi.statCard(this, "SUCCESS",
            String.format(Locale.US, "%.0f%%", tsuccess), "成功率"), weight(1f, 9));
        long avg = stats().avgOf(spec.name);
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

void closeDetail() {
        if (detailView == null) return;
        content.removeView(detailView);
        detailView = null;
    }

void addParamRows(LinearLayout card, String schema) {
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

void runTest(McpToolSpec spec) {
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
                final Context appCtx = getApplicationContext();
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
                            TermuxToolHost.defaultRoots(), TermuxApplication.mcpDependencies())
                            .callTool(spec.name, args == null ? new HashMap<>() : args);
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

void showResult(String text) {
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

}
