package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.ui.overlay.IconView;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.*;

/** 日志列表行视图构建：分组、普通行与崩溃现场卡片。 */
final class LogRows {
    private final BridgeSettingsActivity owner;
    private final LogDetailView detail;
    private final CrashSceneView crashScene;
    final LogAdapter.Host logViewHost;

    LogRows(BridgeSettingsActivity owner, LogDetailView detail, CrashSceneView crashScene) {
        this.owner = owner;
        this.detail = detail;
        this.crashScene = crashScene;
        this.logViewHost = (item, position) -> {
        switch (item.type) {
            case LogAdapter.GROUP: {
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
            case LogAdapter.SCENE: {
                int idx = (int) owner.parseLong(item.rows.get(0)[0], -1);
                if (idx < 0 || idx >= owner.sceneItems.size()) return null;
                LinearLayout card = BridgeUi.card(owner);
                card.addView(crashScene.sceneRow(owner.sceneItems.get(idx)));
                return card;
            }
            case LogAdapter.TAIL: {
                LinearLayout tail = BridgeUi.card(owner);
                tail.setPadding(owner.dp(14), owner.dp(12), owner.dp(14), owner.dp(12));
                TextView t = owner.txt(item.rows.get(0)[0], 10.5f, BridgeUi.TX4);
                t.setLineSpacing(owner.dp(3), 1f);
                tail.addView(t);
                return tail;
            }
            case LogAdapter.EMPTY: {
                LinearLayout empty = BridgeUi.card(owner);
                empty.addView(BridgeUi.row(owner, IconView.Kind.LIST,
                    item.rows.get(0)[0], item.rows.get(0)[1], "—", BridgeUi.TX3, false));
                return empty;
            }
            default: return null;
        }
        };
    }

    View dayHeader(String text, int position) {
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

    View logRow(String[] p) {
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
            if (wasOpen) holder.addView(detail.makeDetail(p));

            more.setOnClickListener(v -> {
                boolean open = holder.getChildCount() == 0;
                holder.removeAllViews();
                if (open) holder.addView(detail.makeDetail(p));
                more.setText(open ? "收起 ⌃" : "展开详情 ⌄");
                meta.setMaxLines(open ? Integer.MAX_VALUE : 2);
                meta.setEllipsize(open ? null : TextUtils.TruncateAt.END);
                if (open) owner.expandedLogs.add(key);
                else owner.expandedLogs.remove(key);
            });
        }

        // 点整行：详情弹窗 + 一键复制
        row.setOnClickListener(v -> detail.showLogDetail(p));
        return row;
    }

    /** 一条日志展开后的代码块：time / level / duration / 元信息拆成 key: value。 */
    /** 详情块（延迟创建）：点击复制里面的内容。 */
}
