package com.termux.app.mcp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 网页窗：一个独立的 TYPE_APPLICATION_OVERLAY 窗口，主体是 WebView。
 * 圆角裁切、× 关闭、– 最小化成小胶囊、顶部隐形拖动区，全部不走 Activity。
 */
public final class McpWeb {

    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** 顶栏高度 dp：26 而不是 22，×/– 才有 21dp 的圆按钮空间。 */
    private static final int BAR_DP = 26;
    private static Context app;
    private static WindowManager wm;

    /** 窗口根视图（常驻，最小化时只换尺寸与子视图可见性）。 */
    private static FrameLayout host;
    /** 内容容器：WebView + 顶栏。 */
    private static FrameLayout box;
    /** 最小化后的小胶囊。 */
    private static LinearLayout pill;
    private static android.webkit.WebView web;
    private static WindowManager.LayoutParams params;

    private static boolean minimized;
    private static int sizeW;
    private static int sizeH;
    /** 顶栏高度（px），崩溃重建 WebView 时要用。 */
    private static int barHeightPx;
    /** 主题色：0 表示用设计稿默认深色，非 0 时顶栏/边框/胶囊/按钮全部跟着它走。 */
    private static int accentColor;
    /** 自定义 UA；null 表示用 WebView 默认（带 "; wv)" 标记）。 */
    private static String userAgent;

    // —— 会话态：给 web_info / web_console / web_downloads 用
    private static final java.util.ArrayDeque<String> CONSOLE = new java.util.ArrayDeque<>();
    private static final int CONSOLE_MAX = 200;
    private static final java.util.ArrayList<String> DOWNLOADS = new java.util.ArrayList<>();
    private static volatile int progress = 100;
    private static volatile String lastError = "";
    private static volatile String pageTitle = "";
    private static volatile String currentUrl = "";
    /** WebView 自定义视图（video 全屏）占位。 */
    private static View fullscreenView;
    private static android.webkit.WebChromeClient.CustomViewCallback fullscreenCallback;

    private McpWeb() {}

    public static boolean granted(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) return Settings.canDrawOverlays(c);
        return true;
    }

    public static boolean isShowing() {
        return host != null;
    }

    public static boolean isMinimized() {
        return minimized;
    }

    public static String show(Context c, String url, int wDp, int hDp, int x, int y,
                              boolean withBar, int radiusDp, boolean closeButton, boolean minButton,
                              boolean resizeHandle, boolean focusable, int accent, boolean xyPx) {
        if (!granted(c)) return "没有悬浮窗权限，先 open_settings(overlay) 授权";
        if (url == null || url.trim().isEmpty()) return "url 不能为空";
        // detail 必须在 mcp-conn 线程写；onUi 会切主线程，那里 ThreadLocal 上下文收不到
        BridgeLog.detail("web_show " + wDp + "x" + hDp + (focusable ? " · 可输入" : "") + " · " + url.trim());
        return onUi(() -> showOnUi(c, url.trim(), wDp, hDp, x, y, withBar, radiusDp, closeButton, minButton,
            resizeHandle, focusable, accent, xyPx));
    }

    private static String showOnUi(Context c, String url, int wDp, int hDp, int x, int y,
                                   boolean withBar, int radiusDp, boolean closeButton, boolean minButton,
                                   boolean resizeHandle, boolean focusable, int accent, boolean xyPx) {
        app = c.getApplicationContext();
        if (wm == null) wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        if (host != null) {
            try {
                web.loadUrl(url);
            } catch (Throwable ignored) {
            }
            applyFocusMode(focusable);
            if (minimized) restoreOnUi();
            return "窗口已在显示，已切换地址" + (focusable ? "（可输入）" : "")
                + (accent != 0 && accent != accentColor ? "；换色要先 web_hide 再 web_show" : "");
        }

        accentColor = accent;
        ensureDisplayWatch();
        int barH = withBar ? McpUi.dp(app, BAR_DP) : 0;
        final int radiusPx = McpUi.dp(app, Math.max(0, Math.min(36, radiusDp)));
        // 尺寸上限按真实可用区域算，不再写死 480x760
        android.graphics.Rect area = usablePx();
        int margin = McpUi.dp(app, 6);
        int maxW = Math.max(McpUi.dp(app, 140), area.width() - 2 * margin);
        int maxH = Math.max(McpUi.dp(app, 90), area.height() - barH - 2 * margin);
        sizeW = Math.min(Math.max(McpUi.dp(app, 140), McpUi.dp(app, wDp)), maxW);
        sizeH = Math.min(Math.max(McpUi.dp(app, 90), McpUi.dp(app, hDp)), maxH);
        // x/y 默认按 dp 解释（xy_unit=px 时按像素），负数表示自动落位
        int px = x < 0 ? McpUi.dp(app, 16) : (xyPx ? x : McpUi.dp(app, x));
        int py = y < 0 ? McpUi.dp(app, 120) : (xyPx ? y : McpUi.dp(app, y));
        int[] pos = {px, py};
        clampInto(area, pos, sizeW, sizeH + barH);
        x = pos[0];
        y = pos[1];

        final int AC = accentColor;
        final int barFill = AC == 0 ? 0xFF14161A : mix(0xFF14161A, AC, 0.30f);
        final int edge = AC == 0 ? 0x1AFFFFFF : withAlpha(AC, 0.55f);
        final int labelColor = AC == 0 ? McpUi.TX3 : withAlpha(lift(AC), 0.92f);
        // 默认主题也不再用「深底 + 55 alpha 描边」，那个在深色壁纸上等于看不见
        final int minFill = AC == 0 ? 0xFF20261F : withAlpha(AC, 0.20f);
        final int minStroke = AC == 0 ? 0x99FFFFFF : withAlpha(AC, 0.70f);
        // × 永远红底：换任何主题色都能一眼找到「关」
        final int closeFill = withAlpha(McpUi.RED, AC == 0 ? 0.22f : 0.24f);
        final int closeStroke = withAlpha(McpUi.RED, AC == 0 ? 0.80f : 0.85f);

        host = new FrameLayout(app);

        // ---------------- 内容容器
        box = new FrameLayout(app);
        box.setBackground(McpUi.round(app, 0xE014161A, radiusDp, edge));   // #14161A @88%：既留桌面轮廓又不糊字
        clipRound(box, radiusPx);

        mountWeb(radiusPx, barH);

        LinearLayout bar = McpUi.horizontal(app);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(barFill);
        bar.setPadding(McpUi.dp(app, 8), 0, McpUi.dp(app, 5), 0);
        bar.addView(McpUi.monoText(app, "▶ WEB", 9f, labelColor));
        bar.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView min = roundButton("–", 17f, minFill, minStroke, AC == 0 ? 0x44FFFFFF : withAlpha(AC, 0.40f));
        min.setOnClickListener(v -> minimize());
        TextView close = roundButton("×", 15f, closeFill, closeStroke, 0x44E8756B);
        close.setOnClickListener(v -> hide());

        if (withBar) {
            int btn = McpUi.dp(app, BAR_DP - 5);
            LinearLayout.LayoutParams mlp1 = new LinearLayout.LayoutParams(btn, btn);
            mlp1.rightMargin = McpUi.dp(app, 4);
            if (minButton) bar.addView(min, mlp1);
            if (closeButton) bar.addView(close, new LinearLayout.LayoutParams(btn, btn));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, barH, Gravity.TOP);
            box.addView(bar, blp);
            if (AC != 0) {
                // 顶栏底边一条 2dp 主题色描边，换色后在桌面壁纸上能一眼认出边界
                View rule = new View(app);
                rule.setBackgroundColor(withAlpha(AC, 0.75f));
                FrameLayout.LayoutParams rlp2 = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, McpUi.dp(app, 2), Gravity.TOP);
                rlp2.topMargin = barH - McpUi.dp(app, 2);
                box.addView(rule, rlp2);
            }
        } else {
            // 无条模式：右上角浮两个按钮，盖在网页角上，不挡主要内容。
            int slot = 0;
            if (closeButton) {
                FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(
                    McpUi.dp(app, 24), McpUi.dp(app, 24), Gravity.TOP | Gravity.END);
                xlp.topMargin = McpUi.dp(app, 4);
                xlp.rightMargin = McpUi.dp(app, 4);
                box.addView(close, xlp);
                slot++;
            }
            if (minButton) {
                FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                    McpUi.dp(app, 24), McpUi.dp(app, 24), Gravity.TOP | Gravity.END);
                mlp.topMargin = McpUi.dp(app, 4);
                mlp.rightMargin = McpUi.dp(app, 4 + slot * 28);
                box.addView(min, mlp);
            }
        }

        host.addView(box, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 右下角缩放手柄：拖它改宽高，松手记住尺寸
        View resizer = new View(app) {
            @Override
            protected void onDraw(Canvas cv) {
                Paint pt = new Paint();
                pt.setColor(AC == 0 ? 0x99E8EEE9 : withAlpha(lift(AC), 0.85f));
                pt.setStrokeWidth(McpUi.dp(app, 1.2f));
                int w = getWidth();
                int h = getHeight();
                for (int i = 1; i <= 3; i++) {
                    int o = McpUi.dp(app, i * 4.5f);
                    cv.drawLine(w - o, h - 1, w - 1, h - o, pt);
                }
            }
        };
        resizer.setBackground(McpUi.round(app, 0x33151917, 10,
            AC == 0 ? 0x44FFFFFF : withAlpha(AC, 0.60f)));
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
            McpUi.dp(app, 22), McpUi.dp(app, 22), Gravity.BOTTOM | Gravity.END);
        rlp.bottomMargin = McpUi.dp(app, 3);
        rlp.rightMargin = McpUi.dp(app, 3);
        if (resizeHandle) {
            host.addView(resizer, rlp);
            attachResize(resizer);
        }

        // ---------------- 最小化胶囊
        pill = new LinearLayout(app);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setBackground(McpUi.round(app, AC == 0 ? 0xE6151917 : mix(0xE6151917, AC, 0.25f), 20,
            AC == 0 ? McpUi.G_LINE : withAlpha(AC, 0.65f)));
        pill.addView(McpUi.monoText(app, "▶ WEB", 9f, AC == 0 ? McpUi.G2 : lift(AC)));
        pill.setVisibility(View.GONE);
        pill.setOnClickListener(v -> restore());
        host.addView(pill, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        params = new WindowManager.LayoutParams(
            sizeW, sizeH + barH,
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE,
            (focusable
                ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED),
            PixelFormat.TRANSLUCENT);
        if (focusable) {
            // 键盘弹出时把窗口顶上去，而不是盖住输入框
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        }
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = x;
        params.y = y;

        // 拖动：有条拖条，无条拖顶部 14dp 隐形区
        final int[] down = new int[4];
        final boolean[] moved = new boolean[1];
        View grip = withBar ? bar : new View(app);
        grip.setOnTouchListener(dragListener(down, moved));
        if (!withBar) {
            FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, McpUi.dp(app, 14), Gravity.TOP);
            glp.rightMargin = (closeButton || minButton) ? McpUi.dp(app, 50) : 0;
            box.addView(grip, glp);
        }

        try {
            wm.addView(host, params);
        } catch (Throwable e) {
            web = null;
            host = null;
            box = null;
            return "窗口加不上: " + e;
        }
        // addView 之后再要焦点，否则 requestFocus 打在还没挂到窗口上的 View 上无效
        applyFocusMode(focusable);
        if (focusable) {
            // 点窗口外 → 立刻把焦点还给下面的应用，否则它会一直打不了字
            host.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    applyFocusMode(false);
                    BridgeLog.detail("窗口外触摸，已交还输入焦点");
                }
                return false;
            });
        }
        try {
            android.media.AudioManager am =
                (android.media.AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            am.requestAudioFocus(null, android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.AUDIOFOCUS_GAIN);
        } catch (Throwable ignored) {
        }
        try {
            web.loadUrl(url);
        } catch (Throwable e) {
            return "窗口已显示，但地址加载失败: " + e;
        }
        return "窗口已显示 " + toDp(sizeW) + "x" + toDp(sizeH)
            + (toDp(sizeW) != wDp || toDp(sizeH) != hDp ? "（请求 " + wDp + "x" + hDp + "，已按屏幕钳制）" : "")
            + (withBar ? "，拖动顶部条移动" : "，拖动顶部 14dp 隐形区移动")
            + (radiusDp > 0 ? "，圆角 " + radiusDp + "dp" : "");
    }

    /**
     * 切换「能不能打字」：NOT_FOCUSABLE 时窗口不参与输入，键盘不会弹；
     * 去掉它之后窗口会拿到焦点，点输入框才出软键盘。
     */
    private static void applyFocusMode(boolean focusable) {
        if (host == null || params == null || web == null) return;
        int flags = params.flags;
        if (focusable) {
            flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        } else {
            // 交还焦点：别的应用才能重新拿到键盘
            flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            flags &= ~(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
        }
        params.flags = flags;
        try {
            wm.updateViewLayout(host, params);
        } catch (Throwable ignored) {
        }
        try {
            web.setFocusable(focusable);
            web.setFocusableInTouchMode(focusable);
            if (focusable) {
                web.requestFocus();
            } else {
                web.clearFocus();
                android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && web != null) imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 顶栏圆按钮：实心填充 + 1dp 描边 + 按压水波纹。
     * 早期的 0xFF10140F + 55 alpha 白描边在深色壁纸上基本看不见，这里改成跟主题色走的实心块。
     */
    private static TextView roundButton(String glyph, float size, int fill, int stroke, int ripple) {
        TextView t = McpUi.monoText(app, glyph, size, 0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        Drawable bg = new RippleDrawable(ColorStateList.valueOf(ripple),
            McpUi.round(app, fill, 8, stroke), McpUi.round(app, 0xFFFFFFFF, 8, 0));
        t.setBackground(bg);
        t.setClickable(true);
        return t;
    }

    // ------------------------------------------------------------ 屏幕适配

    /**
     * 当前可用矩形（px）：扣掉状态栏、导航栏、挖孔。
     * API 30+ 用 getCurrentWindowMetrics，能跟着旋转、分屏、折叠变化；低版本退回 realMetrics。
     */
    private static android.graphics.Rect usablePx() {
        android.graphics.Rect r = new android.graphics.Rect();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
                android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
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
            if (wm != null) wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable ignored) {
        }
        r.set(0, 0, dm.widthPixels, dm.heightPixels);
        try {
            int id = app.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) r.top += app.getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) {
        }
        return r;
    }

    /** px → dp，供返回文案用；不能用 McpUi.dp(app,1) 反算（3.5 的 dpi 会被四舍五入成 4）。 */
    private static int toDp(int px) {
        float d = app.getResources().getDisplayMetrics().density;
        return d <= 0 ? px : Math.round(px / d);
    }

    /** 把左上角钳进可见矩形，保证 [x, x+w] × [y, y+h] 整块都在屏幕内。 */
    private static void clampInto(android.graphics.Rect area, int[] xy, int w, int h) {
        if (area == null) return;
        int maxX = Math.max(area.left, area.right - w);
        int maxY = Math.max(area.top, area.bottom - h);
        xy[0] = Math.min(Math.max(area.left, xy[0]), maxX);
        xy[1] = Math.min(Math.max(area.top, xy[1]), maxY);
    }

    private static boolean watching;

    /** 旋转 / 分屏 / 折叠 / 改 DPI 时重新钳位；只注册一次。 */
    private static void ensureDisplayWatch() {
        if (watching || app == null) return;
        watching = true;
        try {
            android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager)
                app.getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                dm.registerDisplayListener(new android.hardware.display.DisplayManager.DisplayListener() {
                    @Override public void onDisplayAdded(int id) { }
                    @Override public void onDisplayRemoved(int id) { }
                    @Override public void onDisplayChanged(int id) { reclamp(); }
                }, UI);
            }
        } catch (Throwable ignored) {
        }
        try {
            app.registerComponentCallbacks(new android.content.ComponentCallbacks() {
                @Override public void onConfigurationChanged(android.content.res.Configuration c) { reclamp(); }
                @Override public void onLowMemory() { }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 屏幕可用区域变了：把已有窗口重新钳回可视范围，尺寸超了也一起收。 */
    private static void reclamp() {
        UI.post(() -> {
            if (host == null || params == null || wm == null) return;
            android.graphics.Rect area = usablePx();
            if (area.width() <= 0 || area.height() <= 0) return;
            int w = Math.min(params.width, area.width());
            int h = Math.min(params.height, area.height());
            if (w != params.width) {
                params.width = w;
                if (!minimized) sizeW = Math.min(sizeW, w);
            }
            if (h != params.height) {
                params.height = h;
                if (!minimized) sizeH = Math.max(McpUi.dp(app, 90), h - barHeightPx);
            }
            int[] pos = {params.x, params.y};
            clampInto(area, pos, params.width, params.height);
            params.x = pos[0];
            params.y = pos[1];
            try {
                wm.updateViewLayout(host, params);
            } catch (Throwable ignored) {
            }
            invalidateOutlineDeep();
        });
    }

    /** 两个颜色按比例混：t=0 全 base，t=1 全 over。 */
    private static int mix(int base, int over, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int a = Math.round(255 * (1 - k) + ((over >>> 24) & 0xFF) * k);
        int r = Math.round(((base >> 16) & 0xFF) * (1 - k) + ((over >> 16) & 0xFF) * k);
        int g = Math.round(((base >> 8) & 0xFF) * (1 - k) + ((over >> 8) & 0xFF) * k);
        int b = Math.round((base & 0xFF) * (1 - k) + (over & 0xFF) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** 只换 alpha，保留 RGB。 */
    private static int withAlpha(int color, float a) {
        return (Math.round(255 * Math.max(0f, Math.min(1f, a))) << 24) | (color & 0x00FFFFFF);
    }

    /** 提亮：往白色混 35%，保证深底上的文字/描边够清楚。 */
    private static int lift(int color) {
        return mix(color, 0xFFFFFFFF, 0.35f);
    }

    /** 解析 #RGB / #RRGGBB / #AARRGGBB / 0x 前缀 / 颜色名；失败返回 0。 */
    public static int parseColor(String s) {
        if (s == null) return 0;
        s = s.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.isEmpty()) return 0;
        switch (s) {
            case "green": case "绿": return McpUi.G;
            case "amber": case "yellow": case "黄": return McpUi.AMBER;
            case "red": case "红": return McpUi.RED;
            case "blue": case "蓝": return McpUi.BLUE;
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
    private static void clipRound(View v, final int radiusPx) {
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
    private static void attachResize(View handle) {
        final int[] start = new int[4];
        final int[] minW = {McpUi.dp(app, 140)};
        final int[] minH = {McpUi.dp(app, 90)};
        handle.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = (int) e.getRawX();
                    start[1] = (int) e.getRawY();
                    start[2] = params.width;
                    start[3] = params.height;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    android.graphics.Rect area = usablePx();
                    int capW = Math.max(minW[0], area.right - params.x - McpUi.dp(app, 4));
                    int capH = Math.max(minH[0], area.bottom - params.y - McpUi.dp(app, 4));
                    int w = Math.min(Math.max(minW[0], start[2] + (int) e.getRawX() - start[0]), capW);
                    int h = Math.min(Math.max(minH[0], start[3] + (int) e.getRawY() - start[1]), capH);
                    params.width = w;
                    params.height = h;
                    try {
                        wm.updateViewLayout(host, params);
                    } catch (Throwable ignored) {
                    }
                    invalidateOutlineDeep();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    sizeW = params.width;
                    sizeH = params.height;
                    return true;
                default:
                    return false;
            }
        });
    }

    /** 尺寸变了要让圆角 outline 重新算一遍，否则裁切框停在旧尺寸。 */
    private static void invalidateOutlineDeep() {
        if (box != null) {
            box.invalidateOutline();
        }
        if (web != null) {
            web.invalidateOutline();
        }
    }

    /** 按 dp 设置窗口尺寸。 */

    @SuppressLint("ClickableViewAccessibility")
    private static View.OnTouchListener dragListener(int[] down, boolean[] moved) {
        return (v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = (int) e.getRawX();
                    down[1] = (int) e.getRawY();
                    down[2] = params.x;
                    down[3] = params.y;
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) e.getRawX() - down[0];
                    int dy = (int) e.getRawY() - down[1];
                    if (Math.abs(dx) > McpUi.dp(app, 4) || Math.abs(dy) > McpUi.dp(app, 4)) moved[0] = true;
                    if (moved[0] && host != null) {
                        int[] p = {down[2] + dx, down[3] + dy};
                        clampInto(usablePx(), p, params.width, params.height);
                        params.x = p[0];
                        params.y = p[1];
                        try {
                            wm.updateViewLayout(host, params);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                default:
                    return false;
            }
        };
    }

    /** 最小化成 64x28 的小胶囊，点一下还原。 */
    public static String minimize() {
        forceBlurOnHide();
        return onUi(() -> {
            if (host == null) return "窗口没开";
            if (box == null || pill == null) return "窗口状态异常，先 web_hide 再 web_show";
            if (minimized) return "已经是最小化";
            minimized = true;
            box.setVisibility(View.GONE);
            pill.setVisibility(View.VISIBLE);
            params.width = McpUi.dp(app, 64);
            params.height = McpUi.dp(app, 28);
            try {
                wm.updateViewLayout(host, params);
            } catch (Throwable ignored) {
            }
            return "已最小化，点击小胶囊还原";
        });
    }

    public static String restore() {
        return onUi(() -> {
            if (host == null) return "窗口没开";
            if (box == null || pill == null) return "窗口状态异常，先 web_hide 再 web_show";
            if (!minimized) return "没有最小化";
            restoreOnUi();
            return "已还原";
        });
    }

    private static void restoreOnUi() {
        minimized = false;
        pill.setVisibility(View.GONE);
        box.setVisibility(View.VISIBLE);
        params.width = sizeW;
        params.height = sizeH;
        try {
            wm.updateViewLayout(host, params);
        } catch (Throwable ignored) {
        }
    }

    public static String blur() {
        return onUi(() -> {
            if (host == null) return "窗口没开";
            applyFocusMode(false);
            return "已交还输入焦点";
        });
    }

    public static String focus() {
        return onUi(() -> {
            if (host == null) return "窗口没开";
            applyFocusMode(true);
            return "窗口已接管输入焦点";
        });
    }

    private static void forceBlurOnHide() {
        try {
            if (host != null) applyFocusMode(false);
        } catch (Throwable ignored) {
        }
    }

    public static String hide() {
        return onUi(() -> {
            if (host != null) {
                try {
                    wm.removeView(host);
                } catch (Throwable ignored) {
                }
                host = null;
                box = null;
                pill = null;
                minimized = false;
            }
            if (web != null) {
                try {
                    web.loadUrl("about:blank");
                    web.destroy();
                } catch (Throwable ignored) {
                }
                web = null;
            }
            return "窗口已关闭";
        });
    }

    /** 打开内置的 BLE 调试台（app assets 里的 ble.html）。 */
    public static String blePage(Context c, int wDp, int hDp) {
        Context ctx = c != null ? c : app;
        if (ctx == null) return "App 还没初始化";
        return show(ctx, "file:///android_asset/ble.html", wDp, hDp, -1, -1,
            true, 16, true, true, true, true, 0, false);
    }

    /** 改浏览器标识并重载；对之后新开的窗口也生效。null/空 = 回 WebView 默认。 */
    public static String setUa(String spec) {
        return onUi(() -> {
            String ua = resolveUa(spec);
            userAgent = ua;
            if (web != null) {
                try {
                    web.getSettings().setUserAgentString(ua);
                    web.reload();
                } catch (Throwable e) {
                    return "设 UA 失败: " + e;
                }
            }
            if (ua == null) return "UA 已恢复 WebView 默认（带 ; wv 标记）";
            return "UA 已切换并重载 · " + ua;
        });
    }

    /** 预设名 → UA 串；认不出来的当成用户直接给的一整条 UA。 */
    private static String resolveUa(String spec) {
        String s = spec == null ? "" : spec.trim();
        String low = s.toLowerCase(java.util.Locale.ROOT);
        if (s.isEmpty() || low.equals("default") || low.equals("webview")) return null;
        switch (low) {
            case "android": case "mobile": case "chrome":
                return "Mozilla/5.0 (Linux; Android 17; V2307A) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/144.0.7559.132 Mobile Safari/537.36";
            case "desktop": case "pc": case "windows":
                return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/144.0.7559.132 Safari/537.36";
            case "mac":
                return "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/144.0.7559.132 Safari/537.36";
            case "iphone": case "ios":
                return "Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/18.2 Mobile/15E148 Safari/604.1";
            case "ipad":
                return "Mozilla/5.0 (iPad; CPU OS 18_2 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/18.2 Mobile/15E148 Safari/604.1";
            case "wechat": case "weixin": case "微信":
                return "Mozilla/5.0 (Linux; Android 17; V2307A) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Version/4.0 Chrome/144.0.7559.132 Mobile Safari/537.36 MicroMessenger/8.0.60.2660(0x28003C37) "
                    + "WeChat/arm64 Weixin NetType/WIFI Language/zh_CN ABI/arm64";
            case "baidu": case "baiduapp":
                return "Mozilla/5.0 (Linux; Android 17; V2307A Build/CP2A.260605.016; wv) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Version/4.0 Chrome/144.0.7559.132 Mobile Safari/537.36 "
                    + "baiduboxapp/13.60.0.10 (Baidu; P1 17)";
            case "bot": case "googlebot":
                return "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";
            default:
                return s;
        }
    }

    /** 直接改尺寸（dp），已最小化则先还原。 */
    public static String setSize(int wDp, int hDp) {
        return onUi(() -> {
            if (host == null) return "窗口没开";
            if (box == null || pill == null) return "窗口状态异常，先 web_hide 再 web_show";
            if (minimized) restoreOnUi();
            int barH = Math.max(0, params.height - sizeH);
            android.graphics.Rect area = usablePx();
            int margin = McpUi.dp(app, 6);
            int maxW = Math.max(McpUi.dp(app, 140), area.width() - 2 * margin);
            int maxH = Math.max(McpUi.dp(app, 90), area.height() - barH - 2 * margin);
            sizeW = Math.min(Math.max(McpUi.dp(app, 140), McpUi.dp(app, wDp)), maxW);
            sizeH = Math.min(Math.max(McpUi.dp(app, 90), McpUi.dp(app, hDp)), maxH);
            int[] pos = {params.x, params.y};
            clampInto(area, pos, sizeW, sizeH + barH);
            params.width = sizeW;
            params.height = sizeH + barH;
            params.x = pos[0];
            params.y = pos[1];
            try {
                wm.updateViewLayout(host, params);
            } catch (Throwable ignored) {
            }
            invalidateOutlineDeep();
            return "尺寸已改为 " + toDp(sizeW) + "x" + toDp(sizeH) + " dp"
                + (toDp(sizeW) != wDp || toDp(sizeH) != hDp ? "（请求 " + wDp + "x" + hDp + "，已按屏幕钳制）" : "");
        });
    }

    public static String nav(String url) {
        return onUi(() -> {
            if (web == null) return "窗口没开";
            if (url == null || url.trim().isEmpty()) return "url 不能为空";
            web.loadUrl(url.trim());
            return "已打开 " + url;
        });
    }

    public static String js(String code) {
        final android.webkit.WebView wv = web;
        if (wv == null) return "窗口没开";
        final String[] out = new String[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        Runnable r = () -> {
            try {
                wv.evaluateJavascript(code == null ? "" : code, v -> {
                    out[0] = v;
                    latch.countDown();
                });
            } catch (Throwable t) {
                out[0] = "执行失败: " + t;
                latch.countDown();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else UI.post(r);
        try {
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return out[0] == null ? "(无返回)" : out[0];
    }

    // ------------------------------------------------------------ 建 WebView

    /** 会把 web 建好并挂进 box；崩溃重建时也复用这一份。 */
    private static void mountWeb(final int radiusPx, final int barH) {
        barHeightPx = barH;
        web = new android.webkit.WebView(app);
        web.setBackgroundColor(0x00000000);   // 让网页自己决定底色，窗口可透出桌面
        try {
            android.webkit.WebView.setWebContentsDebuggingEnabled(true);
        } catch (Throwable ignored) {
        }
        android.webkit.WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        // 双指缩放
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setSupportZoom(true);
        // 本地文件互访
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        try {
            ws.setAllowFileAccessFromFileURLs(true);
            ws.setAllowUniversalAccessFromFileURLs(false);
        } catch (Throwable ignored) {
        }
        // 弹窗与自动开窗
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setSupportMultipleWindows(true);
        ws.setGeolocationEnabled(true);
        try {
            if (userAgent != null) ws.setUserAgentString(userAgent);
        } catch (Throwable ignored) {
        }
        try {
            // 跟系统字体大小
            ws.setTextZoom((int) (100 * app.getResources().getConfiguration().fontScale));
        } catch (Throwable ignored) {
        }
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(web, true);
        } catch (Throwable ignored) {
        }
        try {
            // WebView 没有 Web Bluetooth，这里把自己的原生 BLE 暴露成 window.ble
            web.addJavascriptInterface(new McpBle.Js(), "ble");
        } catch (Throwable ignored) {
        }
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener(new Downloader());
        web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        clipRound(web, radiusPx);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        wlp.topMargin = barH;
        box.addView(web, wlp);
    }

    /** 渲染进程被系统杀掉后，老 WebView 已经是死的，只能丢掉重建。 */
    private static void rebuildAfterCrash() {
        try {
            BridgeLog.detail("渲染进程挂了，重建 WebView");
            note("error: 渲染进程崩溃，已重建");
            final String url = currentUrl;
            if (web != null) {
                try {
                    box.removeView(web);
                    web.destroy();
                } catch (Throwable ignored) {
                }
                web = null;
            }
            mountWeb(McpUi.dp(app, 12), barHeightPx);
            if (url != null && !url.isEmpty()) web.loadUrl(url);
        } catch (Throwable t) {
            note("error: 重建失败 " + t);
        }
    }

    /** 往控制台环形缓冲里塞一条，供 web_console 读。 */
    public static void note(String line) {
        if (line == null) return;
        synchronized (CONSOLE) {
            CONSOLE.addLast(line.length() > 400 ? line.substring(0, 400) : line);
            while (CONSOLE.size() > CONSOLE_MAX) CONSOLE.removeFirst();
        }
    }

    // ------------------------------------------------------------ Client / Chrome

    private static boolean hasPerm(String perm) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
            return app.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static class Client extends android.webkit.WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(android.webkit.WebView v, String url) {
            return handOff(url) || super.shouldOverrideUrlLoading(v, url);
        }

        @Override
        public void onPageStarted(android.webkit.WebView v, String url, android.graphics.Bitmap fav) {
            currentUrl = url == null ? "" : url;
            progress = 0;
            lastError = "";
        }

        @Override
        public void onPageFinished(android.webkit.WebView v, String url) {
            currentUrl = url == null ? "" : url;
            if (progress < 100) progress = 100;
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onReceivedError(android.webkit.WebView v, int code, String desc, String failingUrl) {
            lastError = "[" + code + "] " + desc + " @ " + failingUrl;
            note("error: " + lastError);
        }

        @Override
        public boolean onRenderProcessGone(android.webkit.WebView v,
                                           android.webkit.RenderProcessGoneDetail detail) {
            UI.post(McpWeb::rebuildAfterCrash);
            return true;
        }
    }

    /** 把 tel:/mailto:/intent:// 之类交给系统，返回 true 表示我们自己消化了。 */
    private static boolean handOff(String url) {
        if (url == null) return false;
        String low = url.toLowerCase();
        if (low.startsWith("http://") || low.startsWith("https://") || low.startsWith("file:")
            || low.startsWith("about:") || low.startsWith("data:") || low.startsWith("javascript:")
            || low.startsWith("blob:")) {
            return false;
        }
        try {
            android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url));
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(it);
            note("info: 外链已交给系统 " + url);
        } catch (Throwable t) {
            note("error: 外链打不开 " + url + " · " + t);
        }
        return true;
    }

    private static class Chrome extends android.webkit.WebChromeClient {
        @Override
        public void onProgressChanged(android.webkit.WebView v, int p) {
            progress = p;
        }

        @Override
        public void onReceivedTitle(android.webkit.WebView v, String title) {
            pageTitle = title == null ? "" : title;
        }

        @Override
        public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
            note("console " + m.messageLevel() + ": " + m.message()
                + "  (" + m.sourceId() + ":" + m.lineNumber() + ")");
            return true;
        }

        @Override
        public boolean onShowFileChooser(android.webkit.WebView v,
                                         android.webkit.ValueCallback<android.net.Uri[]> cb,
                                         FileChooserParams params) {
            return openChooser(cb, params);
        }

        @Override
        public void onPermissionRequest(final android.webkit.PermissionRequest req) {
            UI.post(() -> {
                try {
                    java.util.List<String> ok = new java.util.ArrayList<>();
                    for (String res : req.getResources()) {
                        String perm = null;
                        if (res != null && res.endsWith("AUDIO_CAPTURE")) perm = android.Manifest.permission.RECORD_AUDIO;
                        else if (res != null && res.endsWith("VIDEO_CAPTURE")) perm = android.Manifest.permission.CAMERA;
                        if (perm != null && hasPerm(perm)) ok.add(res);
                    }
                    if (ok.isEmpty()) {
                        req.deny();
                        note("warn: 摄像头/麦克风被拒（应用未授权，先 web_grant audio,camera）");
                    } else {
                        req.grant(ok.toArray(new String[0]));
                        note("info: 已放行 " + ok);
                    }
                } catch (Throwable t) {
                    note("error: 权限应答失败 " + t);
                }
            });
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin,
                                                       android.webkit.GeolocationPermissions.Callback cb) {
            boolean ok = hasPerm(android.Manifest.permission.ACCESS_FINE_LOCATION)
                || hasPerm(android.Manifest.permission.ACCESS_COARSE_LOCATION);
            cb.invoke(origin, ok, false);
            note(ok ? "info: 定位放行 " + origin : "warn: 定位被拒（先 web_grant location）");
        }

        @Override
        public boolean onCreateWindow(android.webkit.WebView v, boolean isDialog,
                                      boolean isUserGesture, android.os.Message resultMsg) {
            // 悬浮窗没有多窗口概念，新窗口一律在当前窗口里打开
            final android.webkit.WebView tmp = new android.webkit.WebView(app);
            tmp.setWebViewClient(new android.webkit.WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(android.webkit.WebView vv, String url) {
                    if (web != null) web.loadUrl(url);
                    note("info: 新窗口转为当前窗口 " + url);
                    try {
                        tmp.destroy();
                    } catch (Throwable ignored) {
                    }
                    return true;
                }
            });
            try {
                ((android.webkit.WebView.WebViewTransport) resultMsg.obj).setWebView(tmp);
                resultMsg.sendToTarget();
                return true;
            } catch (Throwable t) {
                note("error: 新窗口承接失败 " + t);
                return false;
            }
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback cb) {
            if (fullscreenView != null) {
                cb.onCustomViewHidden();
                return;
            }
            fullscreenView = view;
            fullscreenCallback = cb;
            try {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                host.addView(view, lp);
                note("info: 进入自定义全屏");
            } catch (Throwable t) {
                note("error: 全屏挂载失败 " + t);
            }
        }

        @Override
        public void onHideCustomView() {
            if (fullscreenView == null) return;
            try {
                host.removeView(fullscreenView);
            } catch (Throwable ignored) {
            }
            fullscreenView = null;
            if (fullscreenCallback != null) {
                try {
                    fullscreenCallback.onCustomViewHidden();
                } catch (Throwable ignored) {
                }
                fullscreenCallback = null;
            }
            note("info: 退出全屏");
        }

        @Override
        public boolean onJsAlert(android.webkit.WebView v, String url, String msg,
                                 final android.webkit.JsResult r) {
            dialog(null, msg, "确定", null, r::confirm, r::cancel);
            return true;
        }

        @Override
        public boolean onJsConfirm(android.webkit.WebView v, String url, String msg,
                                   final android.webkit.JsResult r) {
            dialog(null, msg, "确定", "取消", r::confirm, r::cancel);
            return true;
        }

        @Override
        public boolean onJsPrompt(android.webkit.WebView v, String url, String msg, String def,
                                  final android.webkit.JsPromptResult r) {
            promptDialog(msg, def, r::confirm, r::cancel);
            return true;
        }
    }

    private static class Downloader implements android.webkit.DownloadListener {
        @Override
        public void onDownloadStart(String url, String ua, String contentDisposition, String mime, long len) {
            try {
                if (url == null) return;
                if (url.startsWith("blob:")) {
                    note("warn: blob: 下载需要 JS 侧取内容，暂不支持");
                    return;
                }
                if (url.startsWith("data:")) {
                    note("warn: data: 下载暂不支持，可用 web_js 取内容再 fs_write");
                    return;
                }
                android.app.DownloadManager dm =
                    (android.app.DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) {
                    note("error: 系统没有 DownloadManager");
                    return;
                }
                android.app.DownloadManager.Request rq =
                    new android.app.DownloadManager.Request(android.net.Uri.parse(url));
                if (mime != null && !mime.isEmpty()) rq.setMimeType(mime);
                String cookie = android.webkit.CookieManager.getInstance().getCookie(url);
                if (cookie != null) rq.addRequestHeader("Cookie", cookie);
                if (ua != null) rq.addRequestHeader("User-Agent", ua);
                String name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mime);
                rq.setTitle(name);
                rq.setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                rq.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name);
                long id = dm.enqueue(rq);
                synchronized (DOWNLOADS) {
                    DOWNLOADS.add(id + " · " + name + " · " + url);
                    while (DOWNLOADS.size() > 50) DOWNLOADS.remove(0);
                }
                note("info: 已加入下载队列 #" + id + " " + name);
            } catch (Throwable t) {
                note("error: 下载启动失败 " + t);
            }
        }
    }

    // ------------------------------------------------------------ 桥接

    private static boolean openChooser(android.webkit.ValueCallback<android.net.Uri[]> cb,
                                       android.webkit.WebChromeClient.FileChooserParams params) {
        try {
            McpBridgeActivity.setFileCallback(cb);
            android.content.Intent it = new android.content.Intent(app, McpBridgeActivity.class);
            it.setAction(McpBridgeActivity.ACTION_FILE);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("multiple",
                params != null && params.getMode() == android.webkit.WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE);
            String[] accept = params == null ? null : params.getAcceptTypes();
            if (accept != null) it.putExtra("accept", accept);
            app.startActivity(it);
            note("info: 已拉起文件选择器");
            return true;
        } catch (Throwable t) {
            McpBridgeActivity.setFileCallback(null);
            note("error: 文件选择器拉不起来 " + t);
            try {
                cb.onReceiveValue(null);
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    /** 代发运行时权限申请，用户同意后摄像头/麦克风/定位才真的能用。 */
    /** app/wm 原本只在 showOnUi 里赋值：冷启动后第一枪就调 grant 会拿 null 去 new Intent，必 NPE。 */
    private static void attach(Context c) {
        if (c == null) return;
        try {
            if (app == null) app = c.getApplicationContext();
            if (wm == null && app != null) wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        } catch (Throwable ignored) {
        }
    }

    public static String grant(Context c, String[] perms) {
        if (perms == null || perms.length == 0) return "没有要申请的权限";
        attach(c);
        if (app == null) return "权限申请弹不出来：应用上下文未就绪，先调一次 web_show 或重试";
        try {
            android.content.Intent it = new android.content.Intent(app, McpBridgeActivity.class);
            it.setAction(McpBridgeActivity.ACTION_PERM);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("permissions", perms);
            app.startActivity(it);
            return "已弹出权限申请，请在系统弹窗上确认；结果用 web_info 看 permissions 字段";
        } catch (Throwable t) {
            return "权限申请弹不出来（可能被系统限制后台弹窗）: " + t;
        }
    }

    public static String permissionState() {
        return McpBridgeActivity.lastPermissionResult;
    }

    // ------------------------------------------------------------ 对话框

    private interface StrCb {
        void run(String v);
    }

    private static void dialog(String title, String msg, String ok, String cancel,
                               final Runnable onOk, final Runnable onCancel) {
        UI.post(() -> {
            try {
                android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(
                    app, android.R.style.Theme_DeviceDefault_Dialog_Alert);
                if (title != null) b.setTitle(title);
                b.setMessage(msg);
                b.setPositiveButton(ok, (d, w) -> {
                    try {
                        onOk.run();
                    } catch (Throwable ignored) {
                    }
                });
                if (cancel != null) {
                    b.setNegativeButton(cancel, (d, w) -> {
                        try {
                            onCancel.run();
                        } catch (Throwable ignored) {
                        }
                    });
                }
                b.setOnCancelListener(d -> {
                    try {
                        (onCancel != null ? onCancel : onOk).run();
                    } catch (Throwable ignored) {
                    }
                });
                android.app.AlertDialog d = b.create();
                if (d.getWindow() != null) {
                    d.getWindow().setType(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE);
                }
                d.show();
            } catch (Throwable t) {
                note("error: 对话框弹不出来 " + t);
                try {
                    onOk.run();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void promptDialog(String msg, String def, final StrCb onOk, final Runnable onCancel) {
        UI.post(() -> {
            try {
                final android.widget.EditText et = new android.widget.EditText(app);
                et.setText(def == null ? "" : def);
                android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(
                    app, android.R.style.Theme_DeviceDefault_Dialog_Alert);
                b.setTitle(msg == null ? "" : msg);
                b.setView(et);
                b.setPositiveButton("确定", (d, w) -> {
                    try {
                        onOk.run(et.getText().toString());
                    } catch (Throwable ignored) {
                    }
                });
                b.setNegativeButton("取消", (d, w) -> {
                    try {
                        onCancel.run();
                    } catch (Throwable ignored) {
                    }
                });
                b.setOnCancelListener(d -> {
                    try {
                        onCancel.run();
                    } catch (Throwable ignored) {
                    }
                });
                android.app.AlertDialog d = b.create();
                if (d.getWindow() != null) {
                    d.getWindow().setType(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE);
                }
                d.show();
            } catch (Throwable t) {
                note("error: 输入框弹不出来 " + t);
                try {
                    onOk.run(def == null ? "" : def);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    // ------------------------------------------------------------ 新工具实现

    public static String back() {
        return onUi(() -> {
            if (web == null) return "窗口没开";
            if (!web.canGoBack()) return "没有上一页";
            web.goBack();
            return "已后退";
        });
    }

    public static String forward() {
        return onUi(() -> {
            if (web == null) return "窗口没开";
            if (!web.canGoForward()) return "没有下一页";
            web.goForward();
            return "已前进";
        });
    }

    public static String reload() {
        return onUi(() -> {
            if (web == null) return "窗口没开";
            lastError = "";
            progress = 0;
            web.reload();
            return "已刷新";
        });
    }

    public static String info() {
        // WebView 的所有 getter 都必须在主线程，这里必须切过去
        return onUi(() -> {
            String url = currentUrl;
            String title = pageTitle;
            boolean canBack = false, canForward = false;
            if (web != null) {
                try {
                    canBack = web.canGoBack();
                    canForward = web.canGoForward();
                    if (url == null || url.isEmpty()) url = web.getUrl();
                    if (title == null || title.isEmpty()) title = web.getTitle();
                } catch (Throwable ignored) {
                }
            }
            return "url: " + (url == null ? "" : url)
                + "\ntitle: " + (title == null ? "" : title)
                + "\nprogress: " + progress
                + "\ncanBack: " + canBack + "  canForward: " + canForward
                + "\nshowing: " + (host != null) + "  minimized: " + minimized
                + "\naccent: " + (accentColor == 0 ? "default"
                    : String.format(java.util.Locale.ROOT, "#%06X", accentColor & 0xFFFFFF))
                + "\nlastError: " + (lastError == null || lastError.isEmpty() ? "(无)" : lastError)
                + "\npermissions: " + permissionState()
                + "\nconsoleLines: " + CONSOLE.size();
        });
    }

    public static String console(boolean clear) {
        StringBuilder sb = new StringBuilder();
        synchronized (CONSOLE) {
            for (String l : CONSOLE) sb.append(l).append('\n');
            if (clear) CONSOLE.clear();
        }
        return sb.length() == 0 ? "(控制台是空的)" : sb.toString();
    }

    public static String downloads() {
        StringBuilder sb = new StringBuilder();
        synchronized (DOWNLOADS) {
            for (String d : DOWNLOADS) sb.append(d).append('\n');
        }
        return sb.length() == 0 ? "(还没有下载)" : sb.toString();
    }

    /** MCP 调用线程没有 Looper，所有 View 操作切主线程再回结果。 */
    private static String onUi(java.util.concurrent.Callable<String> task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                return task.call();
            } catch (Throwable t) {
                return "窗口操作失败: " + t;
            }
        }
        final String[] out = new String[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        UI.post(() -> {
            try {
                out[0] = task.call();
            } catch (Throwable t) {
                out[0] = "窗口操作失败: " + t;
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(6, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return out[0] == null ? "窗口操作超时" : out[0];
    }
}
