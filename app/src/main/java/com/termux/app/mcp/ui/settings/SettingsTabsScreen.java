package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.BridgePrefs;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.server.TermuxToolHost;
import com.termux.app.mcp.core.ToolStats;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.ui.overlay.IconView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 设置页标签栏：5 个页签的构建、着色、切换与显隐。 */
public class SettingsTabsScreen extends SettingsUsageScreen {
LinearLayout buildTabBar() {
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

View tabItem(IconView.Kind iconKind, String label, final int index) {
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

void tintTabs(int index) {
        for (int i = 0; i < TAB_COUNT; i++) {
            int color = i == index ? BridgeUi.G : BridgeUi.TX3;
            View ic = findViewById(1000 + i * 2);
            TextView tv = findViewById(1001 + i * 2);
            if (ic instanceof IconView) ((IconView) ic).tint(color);
            if (tv != null) tv.setTextColor(color);
        }
    }

void selectTab(int index) {
        try {
            applyTab(index);
        } catch (Throwable e) {
            showCrash(e);
        }
    }

void applyTab(int index) {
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
                TermuxToolHost.defaultRoots(),
                com.termux.app.TermuxApplication.mcpDependencies()).listTools();
            com.termux.app.TermuxApplication.mcpDependencies().stats().lastCount = allTools.size();
            renderTools();
        }
        if (index == TAB_LOGS) logScreen.rebuildLogsPage();
        if (index == TAB_SESSIONS) sessionsScreen.rebuildSessionsPage();
        if (index == TAB_USAGE) rebuildUsagePage();
    }

}
