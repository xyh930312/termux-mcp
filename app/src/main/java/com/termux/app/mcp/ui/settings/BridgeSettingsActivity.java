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
public final class BridgeSettingsActivity extends SettingsTabsScreen {
    { logScreen = new LogScreen(this); sessionsScreen = new SessionsScreen(this); }

    // ---- 共享格式化辅助（原定义在会话屏区块，拆出后多处复用，保留在此） ----
    
    
    
    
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

    
    
    
    
    
    
    
    
    // ------------------------------------------------------------ 服务屏

    
    
    
    
    /** 给别的 AI 用：端点 + token 复制走，地址变了看主题。 */
    
    
    
    // ------------------------------------------------------------ 工具屏

    
    /** 刷新工具屏 ENABLED 计数与「N 就绪」，基于完整清单减去当前禁用集。 */
    
    /** 工具屏轻量刷新：ticker 每秒调，只更新数字，不重建列表（避免滚动/焦点丢失）。 */
    
    
    
    
    
    
    
    // ------------------------------------------------------------ 工具详情

    
    
    
    
    /** 请求示例里的示例值：按参数名给一个能直接跑的例子，而不是空串。 */
    
    
    
    
    // ------------------------------------------------------------ 日志屏

    
    
    /** P95 只取日志环里带耗时的条目，所以标签写"最近 N 次"，不冒充全量。 */

    
    
    
    
    /** 轻量刷新统计卡，ticker 每秒调。 */
    
    
    /** 自绘柱状图：等宽竖条，高度按值归一化。 */
    
    /** 排行行：名称 + 归一化的绿色条 + 数值。 */
    
    
    

    /** 生成与柱子等长的标签数组，只在指定下标填文字，其余留空（barChart 按 index 贴标签）。 */
    
    /** 按真实日期生成 MM/dd 标签：idx 0=今天，idx n=n 天前，只在指定下标标注。 */
    
    
    // ------------------------------------------------------------ 页签

    
    
    
    
    
    // ------------------------------------------------------------ 交互

    
    
    
    
    /** 本机在局域网里的 IPv4，取不到就 127.0.0.1。 */
    
    
    // ------------------------------------------------------------ 崩溃回显

    
    }
