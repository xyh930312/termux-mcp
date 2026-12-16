package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.log.CrashFiles;
import com.termux.app.mcp.infra.log.Entry;
import com.termux.app.mcp.infra.log.SysLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.server.TermuxToolHost;
import com.termux.app.mcp.ui.overlay.IconView;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;
import java.util.Locale;

/** 日志行详情与弹窗渲染。 */
final class LogDetailView {
    private final BridgeSettingsActivity owner;
    LogDetailView(BridgeSettingsActivity owner) { this.owner = owner; }

    TextView makeDetail(String[] p) {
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

    TextView detailCode(String[] p) {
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

    void kv(android.text.SpannableStringBuilder sb, String k, String v, boolean rawLevel) {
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
    void showLogDetail(String[] p) {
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
