package com.termux.app.mcp.tools.web.render;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;
import android.os.Build;
import android.annotation.SuppressLint;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.widget.TextView;
import android.view.*;
import java.util.*;

/** WebGeometry：WebOverlayManager 拆出的职责模块，持有 owner 引用访问共享窗口状态。 */
public final class WebGeometry {
    private final WebOverlayManager owner;
    public WebGeometry(WebOverlayManager owner) { this.owner = owner; }

    public TextView roundButton(String glyph, float size, int fill, int stroke, int ripple) {
        TextView t = BridgeUi.monoText(owner.app, glyph, size, 0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        Drawable bg = new RippleDrawable(ColorStateList.valueOf(ripple),
            BridgeUi.round(owner.app, fill, 8, stroke), BridgeUi.round(owner.app, 0xFFFFFFFF, 8, 0));
        t.setBackground(bg);
        t.setClickable(true);
        return t;
    }

    // ------------------------------------------------------------ 屏幕适配

    /**
     * 当前可用矩形（px）：扣掉状态栏、导航栏、挖孔。
     * API 30+ 用 getCurrentWindowMetrics，能跟着旋转、分屏、折叠变化；低版本退回 realMetrics。
     */
    public android.graphics.Rect usablePx() {
        android.graphics.Rect r = new android.graphics.Rect();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && owner.wm != null) {
                android.view.WindowMetrics m = owner.wm.getCurrentWindowMetrics();
                r.set(m.getBounds());
                android.view.WindowInsets ins = m.getWindowInsets();
                if (ins != null) {
                    android.graphics.Insets i = ins.getInsets(
                        android.view.WindowInsets.Type.statusBars()
                            | android.view.WindowInsets.Type.navigationBars()
                            | android.view.WindowInsets.Type.displayCutout());
                    r.inset(i.left, i.top, i.right, i.bottom);
                }
                if (r.width() > 0 && r.height() > 0) return r;
            }
        } catch (Throwable ignored) {
        }
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        try {
            if (owner.wm != null) owner.wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable ignored) {
        }
        r.set(0, 0, dm.widthPixels, dm.heightPixels);
        try {
            int id = owner.app.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) r.top += owner.app.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        return r;
    }

    /** px → dp，供返回文案用；不能用 BridgeUi.dp(owner.app,1) 反算（3.5 的 dpi 会被四舍五入成 4）。 */
    public int toDp(int px) {
        float d = owner.app.getResources().getDisplayMetrics().density;
        return d <= 0 ? px : Math.round(px / d);
    }

    /** 把左上角钳进可见矩形，保证 [x, x+w] × [y, y+h] 整块都在屏幕内。 */
    public void clampInto(android.graphics.Rect area, int[] xy, int w, int h) {
        if (area == null) return;
        int maxX = Math.max(area.left, area.right - w);
        int maxY = Math.max(area.top, area.bottom - h);
        xy[0] = Math.min(Math.max(area.left, xy[0]), maxX);
        xy[1] = Math.min(Math.max(area.top, xy[1]), maxY);
    }

    private boolean watching;

    /** 旋转 / 分屏 / 折叠 / 改 DPI 时重新钳位；只注册一次。 */
    public void ensureDisplayWatch() {
        if (watching || owner.app== null) return;
        watching = true;
        try {
            android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager)
                owner.app.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                dm.registerDisplayListener(new android.hardware.display.DisplayManager.DisplayListener() {
                    @Override public void onDisplayAdded(int id) { }
                    @Override public void onDisplayRemoved(int id) { }
                    @Override public void onDisplayChanged(int id) { reclamp(); }
                }, owner.UI);
            }
        } catch (Throwable ignored) {
        }
        try {
            owner.app.registerComponentCallbacks(new android.content.ComponentCallbacks() {
                @Override public void onConfigurationChanged(android.content.res.Configuration c) { reclamp(); }
                @Override public void onLowMemory() { }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 屏幕可用区域变了：把已有窗口重新钳回可视范围，尺寸超了也一起收。 */
    public void reclamp() {
        owner.UI.post(() -> {
            if (owner.host== null || owner.params== null || owner.wm== null) return;
            android.graphics.Rect area = usablePx();
            if (area.width() <= 0 || area.height() <= 0) return;
            int w = Math.min(owner.params.width, area.width());
            int h = Math.min(owner.params.height, area.height());
            if (w != owner.params.width) {
                owner.params.width = w;
                if (!owner.minimized) owner.sizeW= Math.min(owner.sizeW, w);
            }
            if (h != owner.params.height) {
                owner.params.height = h;
                if (!owner.minimized) owner.sizeH= Math.max(BridgeUi.dp(owner.app, 90), h - owner.barHeightPx);
            }
            int[] pos = {owner.params.x, owner.params.y};
            clampInto(area, pos, owner.params.width, owner.params.height);
            owner.params.x = pos[0];
            owner.params.y = pos[1];
            try {
                owner.wm.updateViewLayout(owner.host, owner.params);
            } catch (Throwable ignored) {
            }
            owner.invalidateOutlineDeep(owner.box);
        });
    }

    /** 两个颜色按比例混：t=0 全 base，t=1 全 over。 */
    public int mix(int base, int over, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int a = Math.round(255 * (1 - k) + ((over >>> 24) & 0xFF) * k);
        int r = Math.round(((base >> 16) & 0xFF) * (1 - k) + ((over >> 16) & 0xFF) * k);
        int g = Math.round(((base >> 8) & 0xFF) * (1 - k) + ((over >> 8) & 0xFF) * k);
        int b = Math.round((base & 0xFF) * (1 - k) + (over & 0xFF) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** 只换 alpha，保留 RGB。 */
    public int withAlpha(int color, float a) {
        return (Math.round(255 * Math.max(0f, Math.min(1f, a))) << 24) | (color & 0x00FFFFFF);
    }

    /** 提亮：往白色混 35%，保证深底上的文字/描边够清楚。 */
    public int lift(int color) {
        return mix(color, 0xFFFFFFFF, 0.35f);
    }

    /** 解析 #RGB / #RRGGBB / #AARRGGBB / 0x 前缀 / 颜色名；失败返回 0。 */
    public int parseColor(String s) {
        if (s == null) return 0;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.isEmpty()) return 0;
        switch (s) {
            case "green": case "绿": return BridgeUi.G;
            case "amber": case "yellow": case "黄": return BridgeUi.AMBER;
            case "red": case "红": return BridgeUi.RED;
            case "blue": case "蓝": return BridgeUi.BLUE;
            case "orange": case "橙": return 0xFFFF7A45;
            case "purple": case "紫": return 0xFFB37FEB;
            case "cyan": case "青": return 0xFF36CFC9;
            case "pink": case "粉": return 0xFFF759AB;
            default: break;
        }
        if (s.startsWith("0x")) s = s.substring(2);
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 3) {
            s = "" + s.charAt(0) + s.charAt(0) + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2);
        }
        try {
            long v = Long.parseLong(s, 16);
            if (s.length() <= 6) v |= 0xFF000000L;
            return (int) v;
        } catch (Throwable e) {
            return 0;
        }
    }

    /** 用 outline 把整棵子树裁成圆角；WebView 自己是矩形，必须单独裁。 */
    public void clipRound(View v, final int radiusPx) {
        if (radiusPx <= 0) {
            v.setClipToOutline(false);
            return;
        }
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        v.invalidateOutline();
    }

    /** 右下角手柄：拖动改窗口尺寸，最小 140x90dp，最大不超出屏幕。 */
    @SuppressLint("ClickableViewAccessibility")
    /** 拖动调试日志：logcat 在 Android 13+ 拿不到自己的日志了，同步落一份文件方便远程排障。 */
    public void rlog(String s) {
        BridgeLog.detail(s);
        try {
            java.io.File dir = new java.io.File("/data/data/com.termux/files/home/.mcp");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "resize.log");
            if (f.length() > 300_000L) f.delete();
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
                + " " + s + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }

}
