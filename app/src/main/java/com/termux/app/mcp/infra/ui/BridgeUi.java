package com.termux.app.mcp.infra.ui;
import android.text.TextUtils;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.ui.overlay.IconView;
import com.termux.app.mcp.ui.overlay.ToggleView;
import android.content.Context;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 设计稿（termux-mcp-screens.html）里的那一套设计令牌，落成 Android 的构造函数。
 * 所有数值按 390 宽稿子的 px 直接当 dp 用，改样式只改这里。
 */
public final class BridgeUi {

    public static final int BG = 0xFF0B0E0C;
    public static final int PAGE = 0xFF070908;
    public static final int SURFACE = 0xFF151917;
    public static final int SURFACE2 = 0xFF0F1210;
    public static final int SURFACE3 = 0xFF1C201D;
    public static final int LINE = 0xFF242A25;
    public static final int LINE2 = 0xFF1D221E;
    public static final int TX = 0xFFE8EEE9;
    public static final int TX2 = 0xFF98A29A;
    public static final int TX3 = 0xFF626D64;
    public static final int TX4 = 0xFF464F48;
    public static final int TITLE = 0xFFDCE4DD;
    public static final int G = 0xFF3DDC84;
    public static final int G2 = 0xFF7CF0AC;
    public static final int AMBER = 0xFFE2B45C;
    public static final int RED = 0xFFE8756B;
    public static final int BLUE = 0xFF6FB3E0;

    public static final int G_BG = 0x1A3DDC84;
    public static final int G_LINE = 0x4D3DDC84;
    public static final int A_BG = 0x1FE2B45C;
    public static final int R_BG = 0x1FE8756B;
    public static final int B_BG = 0x1F6FB3E0;

    private BridgeUi() {}

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static Typeface mono() {
        return Typeface.MONOSPACE;
    }

    // ------------------------------------------------------------ 文本

    public static TextView text(Context c, String s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView monoText(Context c, String s, float size, int color) {
        TextView t = text(c, s, size, color);
        t.setTypeface(mono());
        return t;
    }



    // ------------------------------------------------------------ 容器

    public static GradientDrawable round(Context c, int fill, float radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0) d.setStroke(Math.max(1, dp(c, 1)), strokeColor);
        return d;
    }

    /** 卡片：surface + 1px line + 14 圆角。 */
    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(c, SURFACE, 14, LINE));
        return l;
    }

    public static LinearLayout vertical(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout horizontal(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    public static View divider(Context c, int color, float marginStartDp) {
        View v = new View(c);
        v.setBackgroundColor(color);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        p.leftMargin = dp(c, marginStartDp);
        v.setLayoutParams(p);
        return v;
    }

    public static IconView icon(Context c, IconView.Kind kind, int sizeDp, int color) {
        return IconView.make(c, kind, sizeDp, color);
    }


    public static TextView warnTag(Context c, String s) {
        TextView t = text(c, s, 10, AMBER);
        t.setPadding(dp(c, 7), dp(c, 4), dp(c, 7), dp(c, 4));
        t.setBackground(round(c, 0x12E2B45C, 5, 0x4DE2B45C));
        return t;
    }

    /** 稿子的 .dot：7px 实心，外圈 3px 淡光。 */
    public static View statusDot(Context c) {
        View v = new View(c);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(G);
        d.setStroke(dp(c, 3), 0x223DDC84);
        v.setBackground(d);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 7), dp(c, 7)));
        return v;
    }


    /** 稿子的 pill：圆角胶囊，可选描边。 */
    public static TextView pill(Context c, String s, int fg, int bg, int stroke) {
        TextView t = text(c, s, 10, fg);
        t.setPadding(dp(c, 9), dp(c, 4), dp(c, 9), dp(c, 4));
        t.setBackground(round(c, bg, 6, stroke));
        return t;
    }

    /** 工具页/详情页左侧那种 34dp 圆角图标砖。 */
    public static FrameLayout iconTile(Context c, IconView.Kind kind, float sizeDp,
                                       int iconColor, int bgColor) {
        FrameLayout tile = new FrameLayout(c);
        GradientDrawable d = round(c, bgColor, 9, 0);
        tile.setBackground(d);
        IconView ic = IconView.make(c, kind, Math.round(sizeDp * 0.55f), iconColor);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            dp(c, sizeDp * 0.55f), dp(c, sizeDp * 0.55f));
        lp.gravity = Gravity.CENTER;
        tile.addView(ic, lp);
        return tile;
    }

    /** 稿子的 chip：未选 surface2 + line2 边，选中 g-bg + g 边 + g 字。 */
    public static TextView chip(Context c, String label, boolean selected) {
        TextView t = monoText(c, label, 10.5f, selected ? G2 : TX2);
        t.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
        t.setBackground(selected ? round(c, G_BG, 20, G_LINE) : round(c, SURFACE2, 20, LINE2));
        return t;
    }

    /** 统计小卡：英文 kicker、大字、中文说明，和稿子一致。 */
    public static LinearLayout statCard(Context c, String kicker, String num, String sub) {
        LinearLayout card = card(c);
        card.setPadding(dp(c, 12), dp(c, 11), dp(c, 12), dp(c, 10));
        if (kicker != null && !kicker.isEmpty()) {
            TextView k = monoText(c, kicker, 9, TX3);
            k.setLetterSpacing(0.1f);
            card.addView(k);
        }
        TextView n = monoText(c, num, 21, TX);
        n.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        n.setLetterSpacing(-1.2f / 21f);
        card.addView(n);
        TextView s = text(c, sub, 10, TX3);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(c, 3);
        card.addView(s, sp);
        return card;
    }

    /** 分组头：左边标题，右边两位序号。 */
    public static LinearLayout groupHead(Context c, String title, String count) {
        LinearLayout h = horizontal(c);
        h.setPadding(dp(c, 2), dp(c, 21), dp(c, 2), dp(c, 9));
        TextView t = text(c, title, 12, TX2);
        h.addView(t, new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView n = monoText(c, count, 10.5f, TX4);
        h.addView(n);
        return h;
    }

    /** 日志等级徽章。 */
    public static TextView levelBadge(Context c, String level) {
        int fg;
        int bg;
        if (level.equals(BridgeLog.ERROR.name())) {
            fg = RED; bg = R_BG;
        } else if (level.equals(BridgeLog.WARN.name())) {
            fg = AMBER; bg = A_BG;
        } else if (level.equals(BridgeLog.DEBUG.name())) {
            fg = BLUE; bg = B_BG;
        } else {
            fg = G2; bg = G_BG;
        }
        TextView t = monoText(c, level, 9, fg);
        t.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
        t.setBackground(round(c, bg, 4, 0));
        return t;
    }

    /** 绿色开关：自绘 31x18 胶囊。 */
    public static ToggleView toggle(Context c, boolean checked, ToggleView.OnChange l) {
        ToggleView t = new ToggleView(c);
        t.setChecked(checked);
        t.setOnChange(l);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 31), dp(c, 18)));
        return t;
    }

    /** 稿子的 .row：14 内边距、54 最小高、底部 line2 分隔。 */
    public static LinearLayout row(Context c, IconView.Kind iconKind, String title, String sub,
                                   String right, int rightColor, boolean chevron) {
        LinearLayout r = horizontal(c);
        r.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        r.setMinimumHeight(dp(c, 54));

        if (iconKind != null) r.addView(icon(c, iconKind, 16, TX2));

        LinearLayout main = vertical(c);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mp.leftMargin = dp(c, 11);
        r.addView(main, mp);

        TextView t = text(c, title, 13, TITLE);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        main.addView(t);
        if (sub != null && !sub.isEmpty()) {
            TextView s = monoText(c, sub, 11, TX3);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = dp(c, 4);
            main.addView(s, sp);
        }

        if (right != null && !right.isEmpty()) {
            TextView v = monoText(c, right, 12, rightColor);
            v.setSingleLine(true);
            int max = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.46f);
            v.setMaxWidth(max);
            v.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            r.addView(v);
        }
        if (chevron) {
            IconView ch = icon(c, IconView.Kind.CHEVRON, 14, TX4);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14));
            cp.leftMargin = dp(c, 7);
            r.addView(ch, cp);
        }
        return r;
    }
}
