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
import com.termux.app.mcp.ui.overlay.ToggleView;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowManager;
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


/** 服务页：端点/隧道概览、分享与凭据信息、调用统计入口。 */
public class SettingsServiceScreen extends SettingsBaseActivity {
View buildService() {
        ScrollView s = page();
        LinearLayout b = body(s);
        b.addView(header("服务", "TERMUX · MCP", "运行中", true));

        LinearLayout ov = BridgeUi.horizontal(this);
        ov.setPadding(0, dp(16), 0, 0);
        ov.setGravity(Gravity.TOP);
        b.addView(ov);

        LinearLayout left = BridgeUi.card(this);
        left.setPadding(dp(15), dp(14), dp(15), dp(12));
        ov.addView(left, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.MATCH_PARENT, 1.36f));

        left.addView(mono("ENDPOINT", 9.5f, BridgeUi.TX3));
        ovEndpoint = mono("0.0.0.0:8765", 21, BridgeUi.TX);
        ovEndpoint.setSingleLine(true);
        ovEndpoint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        ovEndpoint.setLetterSpacing(-0.04f);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = dp(6);
        left.addView(ovEndpoint, ep);

        ovMeta = mono("", 10.5f, BridgeUi.TX2);
        ovMeta.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(7);
        left.addView(ovMeta, mp);

        spark = new SparkView(this);
        spark.setColor(BridgeUi.G);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sp.topMargin = dp(12);
        left.addView(spark, sp);

        LinearLayout right = BridgeUi.vertical(this);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp.leftMargin = dp(9);
        ov.addView(right, rp);

        LinearLayout tun = BridgeUi.card(this);
        tun.setPadding(dp(14), dp(12), dp(14), dp(12));
        right.addView(tun);
        tun.addView(mono("TUNNEL", 9.5f, BridgeUi.TX3));
        tunValue = mono("—", 20, BridgeUi.TX);
        tunValue.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        LinearLayout.LayoutParams tvp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvp.topMargin = dp(4);
        tun.addView(tunValue, tvp);
        TextView tsub = mono("QUIC · v4", 9.5f, BridgeUi.TX3);
        tunSub = tsub;
        LinearLayout.LayoutParams tsp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsp.topMargin = dp(4);
        tun.addView(tsub, tsp);

        LinearLayout tools = BridgeUi.card(this);
        tools.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(9);
        right.addView(tools, tp);
        tools.addView(mono("TOOLS", 9.5f, BridgeUi.TX3));
        toolsValue = mono("—", 20, BridgeUi.TX);
        toolsValue.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        LinearLayout.LayoutParams tvp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvp2.topMargin = dp(4);
        tools.addView(toolsValue, tvp2);
        toolsSub = txt("尚未加载", 9.5f, BridgeUi.TX3);
        LinearLayout.LayoutParams tsp2 = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsp2.topMargin = dp(4);
        tools.addView(toolsSub, tsp2);

        // 公网隧道
        LinearLayout card = BridgeUi.card(this);
        card.setPadding(dp(15), dp(14), dp(15), dp(12));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(12);
        b.addView(card, cp);

        LinearLayout head = BridgeUi.horizontal(this);
        head.addView(BridgeUi.icon(this, IconView.Kind.SIGNAL, 15, BridgeUi.G));
        TextView ht = txt("公网隧道", 13, BridgeUi.TITLE);
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htp.leftMargin = dp(9);
        head.addView(ht, htp);
        tunPill = BridgeUi.pill(this, "未连接", BridgeUi.TX2, BridgeUi.SURFACE2, BridgeUi.LINE);
        tunPill.setOnLongClickListener(v -> {
            boolean live = com.termux.app.TermuxApplication.mcpDependencies().tunnel().isRunning() || com.termux.app.TermuxApplication.mcpDependencies().tunnel().state() == TunnelManager.State.STARTING;
            if (live) {
                com.termux.app.TermuxApplication.mcpDependencies().tunnel().stop();
                toast("隧道已关闭（长按地址栏可重开）");
            } else {
                toast(com.termux.app.TermuxApplication.mcpDependencies().tunnel().retryNow(this));
            }
            refreshService();
            return true;
        });
        head.addView(tunPill);
        card.addView(head);

        LinearLayout urlBox = BridgeUi.horizontal(this);
        urlBox.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 9, BridgeUi.LINE2));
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
        View copyIcon = BridgeUi.icon(this, IconView.Kind.COPY, 14, BridgeUi.TX3);
        LinearLayout.LayoutParams cpp = new LinearLayout.LayoutParams(dp(14), dp(14));
        cpp.leftMargin = dp(8);
        urlBox.addView(copyIcon, cpp);
        urlBox.setOnClickListener(v -> copyUrl());
        urlBox.setOnLongClickListener(v -> {
            toast(com.termux.app.TermuxApplication.mcpDependencies().tunnel().retryNow(this));
            return true;
        });

        LinearLayout rail = BridgeUi.horizontal(this);
        rail.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        railLp.topMargin = dp(16);
        card.addView(rail, railLp);

        String[] steps = {"启动", "注册", "已连接", "抖动", "退避"};
        for (int i = 0; i < steps.length; i++) {
            LinearLayout col = BridgeUi.vertical(this);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            View dot = new View(this);
            dot.setBackground(dotDrawable(false, false));
            col.addView(dot, new LinearLayout.LayoutParams(dp(11), dp(11)));
            TextView lb = txt(steps[i], 9.5f, BridgeUi.TX3);
            LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lbp.topMargin = dp(9);
            col.addView(lb, lbp);
            rail.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            railDots[i] = dot;
            railLabels[i] = lb;
        }

        errLine = txt("", 11.5f, BridgeUi.AMBER);
        errLine.setPadding(0, dp(12), 0, 0);
        errLine.setOnClickListener(v -> toast(com.termux.app.TermuxApplication.mcpDependencies().tunnel().retryNow(this)));
        card.addView(errLine);

        b.addView(sectionLabel("分享给 AI"));
        LinearLayout shareCard = BridgeUi.card(this);
        b.addView(shareCard);
        shareList = BridgeUi.vertical(this);
        shareCard.addView(shareList);

        b.addView(sectionLabel("访问凭证"));
        LinearLayout credCard = BridgeUi.card(this);
        b.addView(credCard);
        credList = BridgeUi.vertical(this);
        credCard.addView(credList);

        b.addView(sectionLabel("最近调用"));
        LinearLayout callCard = BridgeUi.card(this);
        b.addView(callCard);
        callList = BridgeUi.vertical(this);
        callCard.addView(callList);

        return s;
    }

android.graphics.drawable.GradientDrawable dotDrawable(boolean lit, boolean now) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        if (lit) {
            d.setColor(BridgeUi.G);
            d.setStroke(dp(now ? 4 : 0), now ? 0x2B3DDC84 : 0);
        } else {
            d.setColor(0xFF2A322C);
        }
        return d;
    }

void paintRail(TunnelManager.State st) {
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
            railLabels[i].setTextColor(isDone || isNow ? BridgeUi.G2 : BridgeUi.TX3);
        }
    }

void refreshService() {
        boolean running = TermuxMcpServer.isRunning();
        for (TextView t : liveTexts) {
            t.setText(running ? "运行中" : "未运行");
            t.setTextColor(running ? BridgeUi.G2 : BridgeUi.TX3);
        }
        for (View d : liveDots) d.setAlpha(running ? 1f : 0.35f);

        int port = BridgePrefs.getPort(this);
        boolean lan = BridgePrefs.allowLan(this);
        ovEndpoint.setText((lan ? "0.0.0.0" : "127.0.0.1") + ":" + port);

        long started = TermuxMcpServer.getStartedAt();
        ovMeta.setText("pid " + android.os.Process.myPid() + " · "
            + (started <= 0 ? "未启动" : "已运行 " + uptime(System.currentTimeMillis() - started)));

        spark.push(TermuxMcpServer.getRequestCount());

        TunnelManager.State st = com.termux.app.TermuxApplication.mcpDependencies().tunnel().state();
        tunPill.setText(com.termux.app.TermuxApplication.mcpDependencies().tunnel().stateLabel());
        boolean up = st == TunnelManager.State.UP;
        tunPill.setTextColor(up ? BridgeUi.G2 : BridgeUi.TX2);
        tunPill.setBackground(BridgeUi.round(this, up ? BridgeUi.G_BG : BridgeUi.SURFACE2, 6,
            up ? BridgeUi.G_LINE : BridgeUi.LINE));
        // 这里以前写死 "1.0s"，看着像握手延迟，其实永远是那个字符串
        long upMs = com.termux.app.TermuxApplication.mcpDependencies().tunnel().upSince();
        tunValue.setText(up && upMs > 0
            ? uptime(System.currentTimeMillis() - upMs) : (up ? "刚连接" : "—"));
        if (tunSub != null) {
            if (st == TunnelManager.State.BACKOFF) {
                long left = Math.max(1, (BridgePrefs.getBackoffUntil(this) - System.currentTimeMillis()) / 60000);
                tunSub.setText("QUIC · v4 · 退避 " + left + " 分");
            } else if (st == TunnelManager.State.STARTING) {
                tunSub.setText("QUIC · v4 · 注册中");
            } else {
                tunSub.setText("QUIC · v4");
            }
        }

        int count = com.termux.app.TermuxApplication.mcpDependencies().stats().lastCount;
        toolsValue.setText(count > 0 ? String.valueOf(count) : "—");
        toolsSub.setText(count > 0 ? "全部就绪" : "尚未加载");

        String url = BridgePrefs.getTunnelUrl(this);
        if (st == TunnelManager.State.BACKOFF) {
            urlText.setText("上次域名已失效，长按重启");
            urlText.setTextColor(BridgeUi.TX3);
        } else {
            urlText.setText(url.isEmpty() ? "等待域名…" : url.replace("https://", ""));
            urlText.setTextColor(0xFFCDD6CE);
        }
        paintRail(st);

        String err = BridgePrefs.getLastError(this);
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

void fillShare() {
        String base = BridgePrefs.getTunnelUrl(this);
        String tok = TermuxMcpServer.readToken(this);
        String topic = TunnelBeacon.topicFor(tok);
        String sig = base + "|" + tok + "|" + topic;
        if (sig.equals(shareSig) && shareList.getChildCount() > 0) return;
        shareSig = sig;
        shareList.removeAllViews();

        boolean ready = base != null && !base.isEmpty();
        String endpoint = ready ? base + "/mcp" : "";

        LinearLayout epRow = BridgeUi.row(this, IconView.Kind.GLOBE, "MCP 端点", null,
            ready ? base.replace("https://", "") : "等待域名…", ready ? BridgeUi.G2 : BridgeUi.TX3, false);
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
        shareList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout topicRow = BridgeUi.row(this, IconView.Kind.SIGNAL, "地址播报主题", null,
            topic, BridgeUi.TX2, false);
        topicRow.setOnClickListener(v -> {
            copy("https://ntfy.sh/" + topic);
            toast("主题地址已复制");
        });
        shareList.addView(topicRow);
        shareList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout allRow = BridgeUi.row(this, IconView.Kind.COPY, "复制全部给 AI", null,
            null, BridgeUi.TX3, false);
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

void fillCreds() {
        credList.removeAllViews();
        LinearLayout token = BridgeUi.row(this, IconView.Kind.KEY, "访问 token", null,
            TermuxMcpServer.maskedToken(this), BridgeUi.TX2, true);
        token.setOnClickListener(v -> {
            copy(TermuxMcpServer.readToken(this));
            toast("token 已复制");
        });
        credList.addView(token);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout portRow = BridgeUi.row(this, IconView.Kind.SLIDERS, "监听端口", null,
            String.valueOf(BridgePrefs.getPort(this)), BridgeUi.TX2, false);
        portRow.setOnClickListener(v -> showPortDialog());
        credList.addView(portRow);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        boolean lan = BridgePrefs.allowLan(this);
        LinearLayout lanRow = BridgeUi.row(this, IconView.Kind.WIFI, "局域网访问", null,
            lan ? localIp() + ":" + BridgePrefs.getPort(this) : "已关闭", lan ? BridgeUi.G2 : BridgeUi.TX3, false);
        lanRow.setOnClickListener(v -> {
            boolean now = !BridgePrefs.allowLan(this);
            BridgePrefs.setAllowLan(this, now);
            TermuxMcpServer.restart(this);
            refreshService();
            toast(now ? "局域网已开" : "局域网已关");
        });
        credList.addView(lanRow);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        boolean danger = BridgePrefs.allowDangerous(this);
        LinearLayout dangerRow = BridgeUi.row(this, IconView.Kind.BOLT, "允许高危命令", null,
            danger ? "已允许" : "拦截中", danger ? BridgeUi.AMBER : BridgeUi.TX3, false);
        dangerRow.setOnClickListener(v -> {
            boolean now = !BridgePrefs.allowDangerous(this);
            BridgePrefs.setAllowDangerous(this, now);
            TermuxMcpServer.reloadHost(this);
            refreshService();
            toast(now ? "已放行 mkfs/dd/rm -rf 等" : "已恢复拦截");
        });
        credList.addView(dangerRow);
        credList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));

        LinearLayout regen = BridgeUi.row(this, IconView.Kind.REFRESH, "重新生成 token",
            null, null, BridgeUi.TX3, false);
        regen.addView(BridgeUi.warnTag(this, "旧值即时失效"));
        regen.setOnClickListener(v -> confirmRegenerate());
        credList.addView(regen);
    }

void fillCalls() {
        callList.removeAllViews();
        String[] calls = com.termux.shared.mcp.HttpMcpServer.RecentCalls.snapshot();
        if (calls == null || calls.length == 0) {
            callList.addView(BridgeUi.row(this, IconView.Kind.TERMINAL, "还没有调用",
                null, "—", BridgeUi.TX3, false));
            return;
        }
        for (int i = 0; i < calls.length; i++) {
            String[] p = calls[i].split("\u0000");
            if (p.length < 2) continue;
            if (i > 0) callList.addView(BridgeUi.divider(this, BridgeUi.LINE2, 14));
            long ms;
            try {
                ms = Long.parseLong(p[1]);
            } catch (Throwable e) {
                ms = 0;
            }
            callList.addView(BridgeUi.row(this, iconOf(p[0]), p[0], null,
                ms + "ms", BridgeUi.G2, false));
        }
    }


void showPortDialog() {
        final int oldPort = BridgePrefs.getPort(this);
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = BridgeUi.vertical(this);
        card.setBackground(BridgeUi.round(this, BridgeUi.SURFACE, 18, BridgeUi.LINE));
        card.setPadding(dp(20), dp(18), dp(20), dp(14));

        TextView title = BridgeUi.text(this, "监听端口", 16, BridgeUi.TITLE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView desc = BridgeUi.text(this, "1024–65535 · 保存后 MCP 和公网隧道自动重启，隧道地址会变。", 12, BridgeUi.TX2);
        desc.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(8);
        card.addView(desc, dlp);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(String.valueOf(oldPort));
        input.setSelectAllOnFocus(true);
        input.setTextSize(20);
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextColor(BridgeUi.TX);
        input.setHintTextColor(BridgeUi.TX3);
        input.setHint("端口");
        input.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 10, BridgeUi.LINE));
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(16);
        card.addView(input, ilp);

        LinearLayout actions = BridgeUi.horizontal(this);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(16);
        card.addView(actions, alp);

        TextView cancel = BridgeUi.text(this, "取消", 13, BridgeUi.TX2);
        cancel.setPadding(dp(18), dp(9), dp(18), dp(9));
        cancel.setBackground(BridgeUi.round(this, BridgeUi.SURFACE2, 8, BridgeUi.LINE2));
        cancel.setOnClickListener(v -> d.dismiss());
        actions.addView(cancel);

        TextView save = BridgeUi.text(this, "保存", 13, BridgeUi.G2);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setPadding(dp(20), dp(9), dp(20), dp(9));
        save.setBackground(BridgeUi.round(this, BridgeUi.G_BG, 8, BridgeUi.G_LINE));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(10);
        actions.addView(save, slp);

        save.setOnClickListener(v -> {
            String raw = input.getText().toString().trim();
            int newPort;
            try {
                newPort = Integer.parseInt(raw);
            } catch (Throwable e) {
                toast("端口必须是数字");
                return;
            }
            if (newPort < 1024 || newPort > 65535) {
                toast("端口范围 1024–65535");
                return;
            }
            if (newPort == oldPort) {
                d.dismiss();
                return;
            }
            try (java.net.ServerSocket probe = new java.net.ServerSocket()) {
                probe.setReuseAddress(true);
                boolean lan = BridgePrefs.allowLan(this);
                probe.bind(new java.net.InetSocketAddress(lan ? "0.0.0.0" : "127.0.0.1", newPort));
            } catch (Throwable e) {
                toast("端口不可用：" + e.getMessage());
                return;
            }
            BridgePrefs.setPort(this, newPort);
            TermuxMcpServer.restart(this);
            if (!TermuxMcpServer.isRunning()) {
                String err = TermuxMcpServer.getLastError();
                BridgePrefs.setPort(this, oldPort);
                TermuxMcpServer.restart(this);
                refreshService();
                toast("启动失败，已恢复 " + oldPort + "：" + err);
                return;
            }
            d.dismiss();
            refreshService();
            toast("端口已改为 " + newPort + "，服务已重启");
        });

        d.setContentView(card);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.88f),
                WindowManager.LayoutParams.WRAP_CONTENT);
        }
        d.show();
        input.requestFocus();
    }

void confirmRegenerate() {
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

}
