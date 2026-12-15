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

import com.termux.shared.mcp.Json;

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

    // ------------------------------------------------------------ 多窗口
    //
    // 上面这一堆静态字段是「当前窗口」的镜像。每个窗口的完整状态存在 Win 里，
    // 切换时整体换进换出（capture/load）。这样 1500 行窗口逻辑一行都不用改，
    // 代价是同一时刻只有一份状态在静态字段上，所以必须独占访问——
    // MCP 是单连接串行处理，天然满足。

    /** 一个窗口的全部状态。 */
    private static final class Win {
        String id = "main";
        FrameLayout host;
        FrameLayout box;
        LinearLayout pill;
        android.webkit.WebView web;
        WindowManager.LayoutParams params;
        boolean minimized;
        int sizeW, sizeH, barHeightPx, accentColor;
        String userAgent;
        final java.util.ArrayDeque<String> console = new java.util.ArrayDeque<>();
        final java.util.ArrayList<String> downloads = new java.util.ArrayList<>();
        int progress = 100;
        String lastError = "", pageTitle = "", currentUrl = "";
        View fullscreenView;
        android.webkit.WebChromeClient.CustomViewCallback fullscreenCallback;
        final long createdAt = android.os.SystemClock.uptimeMillis();
        /** 顶栏上的前进/后退按钮，没有历史时置灰。 */
        TextView navBack, navFwd;
    }

    private static final java.util.LinkedHashMap<String, Win> WINS = new java.util.LinkedHashMap<>();
    /** 当前被镜像到静态字段上的窗口，永不为 null。 */
    private static Win cur = new Win();
    static { WINS.put(cur.id, cur); }

    private static void capture(Win w) {
        if (w == null) return;
        w.host = host;
        w.box = box;
        w.pill = pill;
        w.web = web;
        w.params = params;
        w.minimized = minimized;
        w.sizeW = sizeW;
        w.sizeH = sizeH;
        w.barHeightPx = barHeightPx;
        w.accentColor = accentColor;
        w.userAgent = userAgent;
        w.progress = progress;
        w.lastError = lastError;
        w.pageTitle = pageTitle;
        w.currentUrl = currentUrl;
        w.fullscreenView = fullscreenView;
        w.fullscreenCallback = fullscreenCallback;
        w.console.clear();
        w.console.addAll(CONSOLE);
        w.downloads.clear();
        w.downloads.addAll(DOWNLOADS);
    }

    private static void load(Win w) {
        if (w == null) return;
        host = w.host;
        box = w.box;
        pill = w.pill;
        web = w.web;
        params = w.params;
        minimized = w.minimized;
        sizeW = w.sizeW;
        sizeH = w.sizeH;
        barHeightPx = w.barHeightPx;
        accentColor = w.accentColor;
        userAgent = w.userAgent;
        progress = w.progress;
        lastError = w.lastError;
        pageTitle = w.pageTitle;
        currentUrl = w.currentUrl;
        fullscreenView = w.fullscreenView;
        fullscreenCallback = w.fullscreenCallback;
        CONSOLE.clear();
        CONSOLE.addAll(w.console);
        DOWNLOADS.clear();
        DOWNLOADS.addAll(w.downloads);
    }

    /** 切到某个窗口；不存在就建一个空壳（宿主为 null，show 时走新建分支）。 */
    private static Win activate(String id) {
        String key = (id == null || id.trim().isEmpty()) ? "main" : id.trim();
        Win w = WINS.get(key);
        if (w == null) {
            w = new Win();
            w.id = key;
            WINS.put(key, w);
        }
        if (w == cur) return cur;
        capture(cur);
        cur = w;
        load(w);
        return cur;
    }

    /** 工具层入口用：把静态状态切到指定窗口。空 id = 保持当前窗口不动。 */
    public static String select(String id) {
        if (id == null || id.trim().isEmpty()) return "ok";
        return onUi(() -> {
            activate(id);
            return "ok";
        });
    }

    /**
     * 把当前静态状态写回 cur 对象。
     * 每次工具调用结束都要调一次，否则刚创建的窗口在 Win 里的 host/params 是 null，
     * winOfHost 反查不到就会回落成 cur —— 表现出来就是「拖 A 结果 B 在动」。
     */
    public static void checkpoint() {
        onUi(() -> {
            capture(cur);
            return "ok";
        });
    }

    /** WebView 回调里按 tag 找回自己的窗口，别串到别的窗口上去。 */
    private static Win winOf(android.webkit.WebView v) {
        if (v != null) {
            Object t = v.getTag();
            if (t instanceof String) {
                Win w = WINS.get((String) t);
                if (w != null) return w;
            }
        }
        return cur;
    }

    private static void putUrl(android.webkit.WebView v, String url) {
        Win w = winOf(v);
        if (w == null) return;
        w.currentUrl = url == null ? "" : url;
        if (w == cur) currentUrl = w.currentUrl;
    }

    private static void putProgress(android.webkit.WebView v, int p) {
        Win w = winOf(v);
        if (w == null) return;
        w.progress = p;
        if (w == cur) progress = p;
    }

    private static void putTitle(android.webkit.WebView v, String t) {
        Win w = winOf(v);
        if (w == null) return;
        w.pageTitle = t == null ? "" : t;
        if (w == cur) pageTitle = w.pageTitle;
    }

    private static void putError(android.webkit.WebView v, String e) {
        Win w = winOf(v);
        if (w == null) return;
        w.lastError = e;
        if (w == cur) lastError = e;
    }

    /** 按历史可用性刷新顶栏的前进/后退按钮：没得退就置灰。 */
    private static void refreshNav(Win w, android.webkit.WebView v) {
        if (w == null || v == null) return;
        boolean cb, cf;
        try {
            cb = v.canGoBack();
            cf = v.canGoForward();
        } catch (Throwable t) {
            return;
        }
        if (w.navBack != null) w.navBack.setAlpha(cb ? 1f : 0.3f);
        if (w.navFwd != null) w.navFwd.setAlpha(cf ? 1f : 0.3f);
    }

    /** 列出还开着的窗口。 */
    public static String listWins() {
        return onUi(() -> {
            capture(cur);
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (Win w : WINS.values()) {
                if (w.host == null) continue;
                if (n > 0) sb.append('\n');
                sb.append(w.id)
                  .append(" · ").append(Math.round(w.sizeW / density())).append('x')
                  .append(Math.round(w.sizeH / density())).append("dp")
                  .append(w.minimized ? " · 最小化" : "")
                  .append(" · ").append(w.currentUrl == null || w.currentUrl.isEmpty() ? "(空)" : w.currentUrl);
                if (w == cur) sb.append("  ← 当前");
                n++;
            }
            return n == 0 ? "没有打开的窗口" : (n + " 个窗口\n" + sb);
        });
    }

    private static float density() {
        return app == null ? 1f : app.getResources().getDisplayMetrics().density;
    }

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

        // 点回自己时，如果之前被别的窗口的 OUTSIDE 打成了不可获焦，这里把它拿回来
        host = new FrameLayout(app) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    try {
                        WindowManager.LayoutParams p =
                            (WindowManager.LayoutParams) getLayoutParams();
                        if (p != null
                            && (p.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0) {
                            Object t = getTag();
                            applyFocusModeTo(this, p, t instanceof View ? (View) t : null, true);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                return super.dispatchTouchEvent(ev);
            }
        };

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

        // 手势绑死在本窗口上：静态字段随时可能被切到别的窗口，闭包里绝不能直接读它
        final String myId = cur.id;
        final int navBtn = McpUi.dp(app, BAR_DP - 5);
        final LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(navBtn, navBtn);
        navLp.rightMargin = McpUi.dp(app, 2);
        TextView navBack = roundButton("←", 15f, minFill, minStroke, AC == 0 ? 0x55FFFFFF : withAlpha(AC, 0.55f));
        navBack.setAlpha(0.3f);
        navBack.setOnClickListener(v -> {
            activate(myId);
            back();
            refreshNav(winOfHost(host), web);
        });
        TextView navFwd = roundButton("→", 15f, minFill, minStroke, AC == 0 ? 0x55FFFFFF : withAlpha(AC, 0.55f));
        navFwd.setAlpha(0.3f);
        navFwd.setOnClickListener(v -> {
            activate(myId);
            forward();
            refreshNav(winOfHost(host), web);
        });
        cur.navBack = navBack;
        cur.navFwd = navFwd;

        TextView min = roundButton("–", 17f, minFill, minStroke, AC == 0 ? 0x44FFFFFF : withAlpha(AC, 0.40f));
        min.setOnClickListener(v -> {
            activate(myId);
            minimize();
        });
        TextView close = roundButton("×", 15f, closeFill, closeStroke, 0x44E8756B);
        close.setOnClickListener(v -> {
            activate(myId);
            hide();
        });

        if (withBar) {
            int btn = McpUi.dp(app, BAR_DP - 5);
            LinearLayout.LayoutParams mlp1 = new LinearLayout.LayoutParams(btn, btn);
            mlp1.rightMargin = McpUi.dp(app, 4);
            bar.addView(navBack, navLp);
            bar.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1f));
            bar.addView(navFwd, navLp);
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

        // 左下 / 右下两个缩放手柄：拖它改宽高，松手记住尺寸
        // 只画三道细斜线，不加底色块——之前那个小方块压在网页角上太显眼
        View resizerBR = cornerHandle(false, AC);
        View resizerBL = cornerHandle(true, AC);
        if (resizeHandle) {
            FrameLayout.LayoutParams brl = new FrameLayout.LayoutParams(
                McpUi.dp(app, 34), McpUi.dp(app, 34), Gravity.BOTTOM | Gravity.END);
            brl.bottomMargin = McpUi.dp(app, 2);
            brl.rightMargin = McpUi.dp(app, 2);
            host.addView(resizerBR, brl);

            FrameLayout.LayoutParams bll = new FrameLayout.LayoutParams(
                McpUi.dp(app, 34), McpUi.dp(app, 34), Gravity.BOTTOM | Gravity.START);
            bll.bottomMargin = McpUi.dp(app, 2);
            bll.leftMargin = McpUi.dp(app, 2);
            host.addView(resizerBL, bll);
        }

        // ---------------- 最小化胶囊
        pill = new LinearLayout(app);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setBackground(McpUi.round(app, AC == 0 ? 0xE6151917 : mix(0xE6151917, AC, 0.25f), 20,
            AC == 0 ? McpUi.G_LINE : withAlpha(AC, 0.65f)));
        pill.addView(McpUi.monoText(app, "▶ WEB", 9f, AC == 0 ? McpUi.G2 : lift(AC)));
        pill.setVisibility(View.GONE);
        // 手势等 params 建好再挂（见下面 attachPillDrag）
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
        // 关掉系统的窗口进出/尺寸动画，否则 resize 时 vivo 会插值，右边缘看起来在滑
        params.windowAnimations = 0;
        params.x = x;
        params.y = y;

        // params 建好了，缩放手柄的手势现在能绑到这份对象上
        if (resizeHandle) {
            attachResize(resizerBR, host, params, false);
            attachResize(resizerBL, host, params, true);
        }
        // 胶囊拖动：必须在这里挂，pill 建得比 params 早，早挂拿到的是 null
        attachPillDrag(pill, host, params);

        // 拖动：有条拖条，无条拖顶部 14dp 隐形区
        final int[] down = new int[4];
        final boolean[] moved = new boolean[1];
        View grip = withBar ? bar : new View(app);
        grip.setOnTouchListener(dragListener(host, params, down, moved));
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
            // 点窗口外 → 只把**这个窗口**的焦点还回去；这里必须用捕获的引用，
            // 读静态字段会操作成别的窗口（多开时互踩）
            final View fHost = host;
            final WindowManager.LayoutParams fParams = params;
            final View fWeb = web;
            host.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    applyFocusModeTo(fHost, fParams, fWeb, false);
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
     * 切换当前窗口「能不能打字」。
     */
    private static void applyFocusMode(boolean focusable) {
        applyFocusModeTo(host, params, web, focusable);
    }

    /**
     * 对**指定**窗口切「能不能打字」。
     * 多窗口下必须把 host/params/web 显式传进来：静态字段只指向当前窗口，
     * 拿它去处理别的窗口的 OUTSIDE 事件，会把对方打成不可获焦（w2 打不了字就是这个）。
     */
    private static void applyFocusModeTo(View h, WindowManager.LayoutParams p, View wv,
                                        boolean focusable) {
        if (h == null || p == null) return;
        int flags = p.flags;
        if (focusable) {
            flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
            p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        } else {
            // 交还焦点：别的应用才能重新拿到键盘
            flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            flags &= ~(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
        }
        p.flags = flags;
        try {
            wm.updateViewLayout(h, p);
        } catch (Throwable ignored) {
        }
        if (wv != null) {
            try {
                wv.setFocusable(focusable);
                wv.setFocusableInTouchMode(focusable);
                if (focusable) {
                    wv.requestFocus();
                } else {
                    wv.clearFocus();
                    android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(wv.getWindowToken(), 0);
                }
            } catch (Throwable ignored) {
            }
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
            invalidateOutlineDeep(box);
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
    /** 拖动调试日志：logcat 在 Android 13+ 拿不到自己的日志了，同步落一份文件方便远程排障。 */
    private static void rlog(String s) {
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

    private static void attachResize(View handle, final FrameLayout wHost,
                                     final WindowManager.LayoutParams wParams, final boolean left) {
        final int[] start = new int[6];
        final int[] minW = {McpUi.dp(app, 140)};
        final int[] minH = {McpUi.dp(app, 90)};
        final long[] lastLog = {0};
        final String tag = left ? "resizeL" : "resizeR";
        handle.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    start[0] = (int) e.getRawX();
                    start[1] = (int) e.getRawY();
                    // 基准用 view 自身的宽高：scale 作用在它身上，量纲才对得上
                    start[2] = wHost.getWidth();
                    start[3] = wHost.getHeight();
                    start[4] = wParams.x;
                    start[5] = wParams.y;
                    // 拖动全程不动 frame，只动 GPU 变换。缩放轴落在不动的那个角上：
                    // 左手柄固定右边+顶边 → pivot(宽, 0)；右手柄固定左边+顶边 → pivot(0, 0)
                    wHost.setPivotX(left ? wHost.getWidth() : 0f);
                    wHost.setPivotY(0f);
                    wHost.setScaleX(1f);
                    wHost.setScaleY(1f);
                    rlog(tag + " down x=" + start[4] + " y=" + start[5]
                        + " vw=" + start[2] + " vh=" + start[3]
                        + " rx=" + start[0] + " ry=" + start[1]);
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    android.graphics.Rect area = usablePx();
                    int edge = McpUi.dp(app, 4);
                    int dxRaw = (int) e.getRawX() - start[0];
                    int dyRaw = (int) e.getRawY() - start[1];
                    int wNew;
                    if (left) {
                        // 右边固定：左边最远只能到可用区左边界
                        int maxW = Math.max(minW[0], start[4] + start[2] - area.left - edge);
                        wNew = Math.max(minW[0], Math.min(start[2] - dxRaw, maxW));
                    } else {
                        int maxW = Math.max(minW[0], area.right - start[4] - edge);
                        wNew = Math.max(minW[0], Math.min(start[2] + dxRaw, maxW));
                    }
                    int maxH = Math.max(minH[0], area.bottom - start[5] - edge);
                    int hNew = Math.max(minH[0], Math.min(start[3] + dyRaw, maxH));

                    final float sx = Math.max(0.05f, (float) wNew / Math.max(1, start[2]));
                    final float sy = Math.max(0.05f, (float) hNew / Math.max(1, start[3]));
                    wHost.setScaleX(sx);
                    wHost.setScaleY(sy);

                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastLog[0] > 120) {
                        lastLog[0] = now;
                        rlog(tag + " move dxRaw=" + dxRaw + " dyRaw=" + dyRaw
                            + " predW=" + wNew + " predH=" + hNew
                            + " sx=" + String.format(java.util.Locale.US, "%.4f", sx)
                            + " sy=" + String.format(java.util.Locale.US, "%.4f", sy)
                            + " frame=" + wParams.width + "@" + wParams.x);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    // 把 scale 折算回真实尺寸，一次性落到 frame 上
                    int wNew = Math.round(start[2] * wHost.getScaleX());
                    int hNew = Math.round(start[3] * wHost.getScaleY());
                    if (wNew < minW[0]) wNew = minW[0];
                    if (hNew < minH[0]) hNew = minH[0];
                    wParams.width = wNew;
                    wParams.height = hNew;
                    if (left && start[2] > 0) {
                        // 右边缘钉在原来的位置
                        wParams.x = start[4] + start[2] - wNew;
                    }
                    // 复位变换与落 frame 在同一次 traversal 生效，否则会闪一帧
                    wHost.setScaleX(1f);
                    wHost.setScaleY(1f);
                    wHost.setPivotX(0f);
                    wHost.setPivotY(0f);
                    try {
                        wm.updateViewLayout(wHost, wParams);
                    } catch (Throwable t) {
                        rlog(tag + " 落 frame 失败: " + t);
                    }
                    rlog(tag + " up w=" + wNew + " x=" + wParams.x
                        + " y=" + wParams.y + " h=" + hNew
                        + " anchorR=" + (wParams.x + wNew));
                    final int expectW = wNew;
                    final int expectH = hNew;
                    final View hv = wHost;
                    wHost.postDelayed(() -> {
                        wHost.post(() -> invalidateOutlineDeep(hv));
                        int vw = hv.getWidth();
                        int vh = hv.getHeight();
                        boolean ok = vw == expectW && vh == expectH;
                        rlog(tag + " 300ms 回读 view=" + vw + "x" + vh
                            + " expect=" + expectW + "x" + expectH
                            + " @" + wParams.x + "," + wParams.y
                            + (ok ? " 一致" : " 未生效"));
                    }, 300);
                    // 尺寸记到这份窗口对象上，别写静态（可能是别的窗口）
                    Win win = winOfHost(wHost);
                    if (win != null) {
                        win.sizeW = wNew;
                        // sizeH 统一存“内容高”（不含顶栏），和 show 时 sizeH + barH 保持一致
                        win.sizeH = Math.max(McpUi.dp(app, 90), hNew - barHeightPx);
                        win.params = wParams;
                        if (win == cur) {
                            sizeW = win.sizeW;
                            sizeH = win.sizeH;
                        }
                    }
                    return true;
                }
                default:
                    return false;
            }
        });
    }

    /** 最小化后的胶囊：拖动改位置，轻点还原。 */
    @SuppressLint("ClickableViewAccessibility")
    private static void attachPillDrag(final View pillView, final FrameLayout wHost,
                                       final WindowManager.LayoutParams wParams) {
        if (pillView == null || wHost == null || wParams == null) return;
        final int[] start = new int[4];
        final boolean[] moved = new boolean[1];
        pillView.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = (int) e.getRawX();
                    start[1] = (int) e.getRawY();
                    start[2] = wParams.x;
                    start[3] = wParams.y;
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) e.getRawX() - start[0];
                    int dy = (int) e.getRawY() - start[1];
                    if (Math.abs(dx) > McpUi.dp(app, 5) || Math.abs(dy) > McpUi.dp(app, 5)) moved[0] = true;
                    if (moved[0]) {
                        int[] pos = {start[2] + dx, start[3] + dy};
                        clampInto(usablePx(), pos, wParams.width, wParams.height);
                        wParams.x = pos[0];
                        wParams.y = pos[1];
                        try {
                            wm.updateViewLayout(wHost, wParams);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved[0]) {
                        // 没挪动就是一次点击：还原成完整窗口
                        Win w = winOfHost(wHost);
                        if (w != null) activate(w.id);
                        restore();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return false;
            }
        });
    }

    /** 角上的三道细斜线手柄，left=true 画左下角那组（镜像）。 */    private static View cornerHandle(final boolean left, final int AC) {
        return new View(app) {
            @Override
            protected void onDraw(Canvas cv) {
                Paint pt = new Paint();
                pt.setAntiAlias(true);
                pt.setColor(AC == 0 ? 0x77E8EEE9 : withAlpha(lift(AC), 0.70f));
                pt.setStrokeWidth(McpUi.dp(app, 1.1f));
                int w = getWidth();
                int h = getHeight();
                for (int i = 1; i <= 3; i++) {
                    int o = McpUi.dp(app, i * 4f);
                    if (left) cv.drawLine(o, h - 1, 1, h - o, pt);
                    else cv.drawLine(w - o, h - 1, w - 1, h - o, pt);
                }
            }
        };
    }

    /** 按 host 找回它所属的窗口。 */
    private static Win winOfHost(View h) {
        if (h == null) return null;
        for (Win w : WINS.values()) {
            if (w.host == h) return w;
        }
        return cur;
    }

    /** 尺寸变了要让圆角 outline 重新算一遍，否则裁切框停在旧尺寸。 */
    private static void invalidateOutlineDeep(View h) {
        if (h == null) return;
        h.invalidateOutline();
        if (h instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) h;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View c = vg.getChildAt(i);
                if (c != null) c.invalidateOutline();
            }
        }
    }

    /** 按 dp 设置窗口尺寸。 */

    @SuppressLint("ClickableViewAccessibility")
    private static View.OnTouchListener dragListener(final FrameLayout wHost,
                                                     final WindowManager.LayoutParams wParams,
                                                     int[] down, boolean[] moved) {
        return (v, e) -> {
            // 认准「这块 host 属于谁」，不要相信静态字段：它随时可能被切到别的窗口
            final Win w = winOfHost(wHost);
            final WindowManager.LayoutParams p =
                (w != null && w.params != null) ? w.params : wParams;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (w != null) activate(w.id);
                    down[0] = (int) e.getRawX();
                    down[1] = (int) e.getRawY();
                    down[2] = p.x;
                    down[3] = p.y;
                    moved[0] = false;
                    BridgeLog.detail("drag down " + (w == null ? "?" : w.id)
                        + " @" + p.x + "," + p.y);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) e.getRawX() - down[0];
                    int dy = (int) e.getRawY() - down[1];
                    if (Math.abs(dx) > McpUi.dp(app, 4) || Math.abs(dy) > McpUi.dp(app, 4)) moved[0] = true;
                    if (moved[0] && wHost != null) {
                        int[] pos = {down[2] + dx, down[3] + dy};
                        clampInto(usablePx(), pos, p.width, p.height);
                        p.x = pos[0];
                        p.y = pos[1];
                        try {
                            wm.updateViewLayout(wHost, p);
                        } catch (Throwable ignored) {
                        }
                        if (w != null && w == cur) {
                            params.x = p.x;
                            params.y = p.y;
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (w != null) BridgeLog.detail("drag up " + w.id + " @" + p.x + "," + p.y);
                    // p 就是 w.params 本身，位置已经落在对象上，不需要再 capture
                    return false;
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
            params.width = McpUi.dp(app, 140);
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
        params.height = sizeH + barHeightPx;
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

    /**
     * 自测：不经过触摸事件，直接按「左手柄拖动 dx」的效果改宽度，再回读真实 view 宽。
     * 用来区分「窗口管理器不认新 width」和「触摸没打到手柄」。
     */
    public static String resizeTest(String id, int dx) {
        select(id);
        return onUi(() -> {
            if (host == null || params == null) return "窗口没开";
            final View h = host;
            final int right = params.x + params.width;
            int w = Math.max(McpUi.dp(app, 140), params.width - dx);
            if (right - w < 0) w = right;
            final int nx = right - w;
            rlog("test 改宽 w=" + params.width + " x=" + params.x
                + " → w=" + w + " x=" + nx + " dx=" + dx
                + " view前=" + h.getWidth() + "x" + h.getHeight());
            params.width = w;
            params.x = nx;
            try {
                wm.updateViewLayout(h, params);
            } catch (Throwable t) {
                rlog("test updateViewLayout 失败: " + t);
                return "updateViewLayout 失败: " + t;
            }
            h.postDelayed(() -> rlog("test 400ms 回读 view=" + h.getWidth() + "x" + h.getHeight()
                + " params=" + params.width + "x" + params.height + " @" + params.x + "," + params.y
                + (h.getWidth() == params.width ? " 一致" : " 未生效")), 400);
            return "已改宽 w=" + w + " x=" + nx + "，400ms 后读 .mcp/resize.log 看回读";
        });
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
            invalidateOutlineDeep(box);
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

    // ------------------------------------------------------------ 感知与操作

    /** 截当前网页（不是整屏）。走 View.draw，硬件加速内容可能缺失。 */
    public static String shot(final String format, final int quality) {
        return onUi(() -> {
            final android.webkit.WebView wv = web;
            if (wv == null) return Json.obj("error", "窗口没开");
            int w = wv.getWidth(), h = wv.getHeight();
            if (w <= 0 || h <= 0) return Json.obj("error", "窗口还没完成布局");
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                w, h, android.graphics.Bitmap.Config.ARGB_8888);
            wv.draw(new android.graphics.Canvas(bmp));
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            boolean jpg = "jpg".equalsIgnoreCase(format) || "jpeg".equalsIgnoreCase(format);
            bmp.compress(jpg ? android.graphics.Bitmap.CompressFormat.JPEG
                             : android.graphics.Bitmap.CompressFormat.PNG,
                jpg ? Math.max(10, Math.min(100, quality)) : 100, bos);
            bmp.recycle();
            byte[] data = bos.toByteArray();
            return Json.obj("format", jpg ? "jpg" : "png",
                "width", w, "height", h, "bytes", data.length,
                "image_base64", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
        });
    }

    /** 按选择器点击：先把元素滚到视口中央，再按真实坐标派发 DOWN/UP。 */
    public static String click(String selector) {
        final android.webkit.WebView wv = web;
        if (wv == null) return "窗口没开";
        String probe = "(function(){var e=document.querySelector(" + Json.quote(selector) + ");"
            + "if(!e)return '-1,-1,1';e.scrollIntoView({block:'center',inline:'center'});"
            + "var r=e.getBoundingClientRect();"
            + "if(r.width<=0||r.height<=0)return '-2,-2,1';"
            + "return Math.round(r.left+r.width/2)+','+Math.round(r.top+r.height/2)"
            + "+','+(window.devicePixelRatio||1);})()";
        String at = js(probe);
        if (at == null) return "取坐标失败";
        at = at.replace("\"", "").trim();
        if (at.startsWith("-1")) return "找不到元素: " + selector;
        // 宽高为 0 的多半是隐藏节点，按 (0,0) 点下去等于点在左上角，会误报成功
        if (at.startsWith("-2")) return "元素不可见（宽高为 0）: " + selector
            + "；换更具体的选择器，或先让它显示出来";
        String[] xy = at.split(",");
        if (xy.length < 2) return "坐标解析失败: " + at;
        // CSS 像素 → View 物理像素要乘 devicePixelRatio；getScale() 是页面缩放，不是这个因子。
        float dpr = xy.length >= 3 ? Float.parseFloat(xy[2]) : 1f;
        if (dpr <= 0f) dpr = 1f;
        final float x = Float.parseFloat(xy[0]) * dpr;
        final float y = Float.parseFloat(xy[1]) * dpr;
        final String[] out = new String[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        UI.post(() -> {
            try {
                long t = android.os.SystemClock.uptimeMillis();
                android.view.MotionEvent down = android.view.MotionEvent.obtain(t, t,
                    android.view.MotionEvent.ACTION_DOWN, x, y, 0);
                android.view.MotionEvent up = android.view.MotionEvent.obtain(t, t + 60L,
                    android.view.MotionEvent.ACTION_UP, x, y, 0);
                wv.dispatchTouchEvent(down);
                wv.dispatchTouchEvent(up);
                down.recycle();
                up.recycle();
                out[0] = Json.obj("result", "已点击", "x", Math.round(x), "y", Math.round(y));
            } catch (Throwable e) {
                out[0] = "点击失败: " + e;
            } finally {
                latch.countDown();
            }
        });
        try { latch.await(3, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        return out[0] == null ? "点击超时" : out[0];
    }

    /** 往输入框填内容，并补发 input/change 事件，让框架能感知。 */
    public static String type(String selector, String text, boolean submit) {
        String code = "(function(){var e=document.querySelector(" + Json.quote(selector) + ");"
            + "if(!e)return 'nf';e.focus();"
            + "var s=" + Json.quote(text == null ? "" : text) + ";"
            + "if('value' in e){e.value=s;}else{e.textContent=s;}"
            + "e.dispatchEvent(new Event('input',{bubbles:true}));"
            + "e.dispatchEvent(new Event('change',{bubbles:true}));"
            + (submit ? "if(e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit();}"
                      : "")
            + "return 'ok';})()";
        String r = js(code);
        if (r != null && r.contains("nf")) return "找不到元素: " + selector;
        return Json.obj("result", submit ? "已输入并提交" : "已输入", "chars", text == null ? 0 : text.length());
    }

    /** 读元素内容：默认取 value，没有则取文本；attr 指定时按属性读。 */
    public static String read(String selector, String attr, int max) {
        int cap = Math.max(1, Math.min(20000, max));
        String code = "(function(){var e=document.querySelector(" + Json.quote(selector) + ");"
            + "if(!e)return null;var a=" + Json.quote(attr == null ? "" : attr) + ";"
            + "var v=a?e.getAttribute(a):(('value' in e&&e.value!=='')?e.value:(e.innerText||e.textContent||''));"
            + "return String(v==null?'':v).slice(0," + cap + ");})()";
        String r = js(code);
        if (r == null || "null".equals(r)) return Json.obj("found", false, "selector", selector);
        String v = r;
        if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) v = v.substring(1, v.length() - 1);
        v = v.replace("\\n", "\n").replace("\\\"", "\"").replace("\\/", "/");
        return Json.obj("found", true, "selector", selector,
            "attr", attr == null || attr.isEmpty() ? "text" : attr,
            "value", v, "length", v.length(), "truncated", v.length() >= cap);
    }

    /** 强制深色。API 29 起可用，33 起走算法暗色。 */
    public static String setDark(final boolean on) {
        return onUi(() -> {
            if (web == null) return "窗口没开";
            android.webkit.WebSettings ws = web.getSettings();
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                ws.setAlgorithmicDarkeningAllowed(on);
            } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                ws.setForceDark(on
                    ? android.webkit.WebSettings.FORCE_DARK_ON
                    : android.webkit.WebSettings.FORCE_DARK_OFF);
            } else {
                return "系统低于 Android 10，不支持强制深色";
            }
            web.reload();
            return "深色" + (on ? "已开" : "已关") + "，页面已重载";
        });
    }

    /** 整窗透明度，0.2 以下太难点，钳到 20%。 */
    public static String setOpacity(final float alpha) {
        return onUi(() -> {
            if (host == null) return "窗口没开";
            float v = Math.max(0.2f, Math.min(1f, alpha));
            host.setAlpha(v);
            return Json.obj("result", "透明度 " + Math.round(v * 100) + "%", "alpha", v);
        });
    }

    // ------------------------------------------------------------ DOM 监听
    //
    // MutationObserver 把变化记进页面的 window.__mcpQ，poll 时整批取走。
    // 不做服务端主动推：MCP 这边是「一请求一响应」，没有常驻的 SSE 通道能往前端写
    // notification，所以只能是「记录 + 拉取」。要接近实时就高频 poll。

    private static final int WATCH_CAP = 400;
    /** 缓冲里 key 与记录之间的分隔符，避开一切正常文本。 */
    private static final char WSEP = (char) 1;
    /** WATCH_SEL 里「窗口 id」与「选择器」之间的分隔符。 */
    private static final char WSEP2 = (char) 2;
    /** 变化先进这里（JS 侧推过来），poll 从这儿取；不进页面队列，所以跨页面不丢。
     *  每条格式：key + WSEP + 记录文本 */
    private static final java.util.ArrayDeque<String> WATCH_BUF = new java.util.ArrayDeque<>();
    /** key -> selector。一个 key 一路独立监听，同一个 WebView 里各挂各的 observer。 */
    private static final java.util.LinkedHashMap<String, String> WATCH_SEL =
        new java.util.LinkedHashMap<>();

    /** JS 侧的出口。只暴露 push(String)，页面再怎么调也只能塞字符串进来。 */
    public static final class WatchBridge {
        @android.webkit.JavascriptInterface
        public void push(String text) {
            if (text == null || text.isEmpty()) return;
            if (text.length() > 8000) text = text.substring(0, 8000);
            synchronized (WATCH_BUF) {
                WATCH_BUF.addLast(text);
                while (WATCH_BUF.size() > WATCH_CAP) WATCH_BUF.removeFirst();
                WATCH_BUF.notifyAll();
            }
        }
    }

    /** 队列里还有没有属于这个 key 的记录；k 传 null 表示任意。调用方需持有 WATCH_BUF 锁。 */
    private static boolean hasKeyLocked(String k) {
        if (k == null) return !WATCH_BUF.isEmpty();
        for (String chunk : WATCH_BUF) {
            int p = chunk.indexOf(WSEP);
            if (p >= 0 && chunk.substring(0, p).equals(k)) return true;
        }
        return false;
    }

    /** 只丢掉某个 key 的积压。调用方需持有 WATCH_BUF 锁。 */
    private static void dropKeyLocked(String k) {
        java.util.Iterator<String> it = WATCH_BUF.iterator();
        while (it.hasNext()) {
            String chunk = it.next();
            int p = chunk.indexOf(WSEP);
            if (p >= 0 && chunk.substring(0, p).equals(k)) it.remove();
        }
    }

    /** 往指定 WebView 注入这一路 observer。主线程调用。 */
    private static String injectWatch(android.webkit.WebView wv, String key, String sel) {
        if (wv == null) return "窗口没开";
        String code = "(function(){"
            + "window.__mcpWatch=window.__mcpWatch||{};"
            + "var K=" + Json.quote(key) + ";"
            + "try{if(window.__mcpWatch[K])window.__mcpWatch[K].disconnect();}catch(e){}"
            + "var root=document.querySelector(" + Json.quote(sel) + ")||document.body;"
            + "if(!root)return 'nf';"
            // 文本节点没有 tagName，往上一层找，否则 characterData 只能显示 ?
            + "var P=function(n){"
            + "if(!n)return '?';"
            + "if(n.nodeType===3||n.nodeType===8)n=n.parentNode;"
            + "if(!n||!n.tagName)return '?';"
            + "var s=n.tagName.toLowerCase();"
            + "if(n.id)s+='#'+n.id;"
            + "else if(typeof n.className==='string'&&n.className.trim())"
            + "s+='.'+n.className.trim().split(/\\s+/)[0];"
            + "return s;};"
            + "var clip=function(v,n){v=(v==null?'':String(v)).replace(/\\s+/g,' ').trim();"
            + "return v.length>n?v.slice(0,n)+'...':v;};"
            + "var fmt=function(m){"
            + "var name=P(m.target);"
            + "if(m.type==='characterData'){"
            + "return 'characterData '+name+' 新:'+clip(m.target.data,120)"
            + "+(m.oldValue?' 旧:'+clip(m.oldValue,40):'');}"
            + "if(m.type==='attributes'){"
            + "var nv='';try{nv=m.target.getAttribute(m.attributeName);}catch(e){}"
            + "return 'attributes '+name+'@'+m.attributeName+' 新:'+clip(nv,60)"
            + "+(m.oldValue?' 旧:'+clip(m.oldValue,40):'');}"
            + "var add=[];"
            + "for(var i=0;i<m.addedNodes.length&&add.length<3;i++){"
            + "var nd=m.addedNodes[i];var tx=clip(nd.textContent,60);"
            + "add.push(P(nd)+(tx?'('+tx+')':''));}"
            + "return 'childList '+name+' +'+m.addedNodes.length+'/-'+m.removedNodes.length"
            + "+(add.length?' 增:'+add.join(' | '):'');};"
            + "var mo=new MutationObserver(function(list){var out=[];"
            + "for(var i=0;i<list.length&&out.length<40;i++)out.push(fmt(list[i]));"
            + "if(!out.length)return;"
            + "try{window.__mcpWatchBridge.push(K+String.fromCharCode(1)+out.join('\\n'));}catch(e){}});"
            + "window.__mcpWatch[K]=mo;"
            + "mo.observe(root,{subtree:true,childList:true,attributes:true,"
            + "attributeOldValue:true,characterData:true,characterDataOldValue:true});"
            + "return 'ok';})()";
        final String[] out = new String[1];
        wv.evaluateJavascript(code, v -> out[0] = v);
        return out[0] == null ? "ok" : out[0];
    }

    /** 取走记录。all=true 时不按 key 过滤，并在每条前标注来自哪一路。 */
    private static String drainWatch(String k, boolean all, int cap, boolean waited) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        synchronized (WATCH_BUF) {
            java.util.Iterator<String> it = WATCH_BUF.iterator();
            while (it.hasNext() && n < cap) {
                String chunk = it.next();
                int p = chunk.indexOf(WSEP);
                String ck = p < 0 ? "" : chunk.substring(0, p);
                String body = p < 0 ? chunk : chunk.substring(p + 1);
                if (!all && !ck.equals(k)) continue;
                it.remove();
                if (sb.length() > 0) sb.append('\n');
                if (all) sb.append('[').append(ck).append("] ").append(body);
                else sb.append(body);
                n++;
            }
        }
        if (sb.length() == 0) return waited ? "等待超时，没有变化" : "没有变化";
        return sb.toString();
    }

    /** WATCH_SEL 的值统一存成「窗口 id + WSEP2 + 选择器」，重挂时才知道该挂到哪个窗口。 */
    private static String packSel(String winId, String sel) {
        return winId + WSEP2 + sel;
    }

    private static String selWin(String packed) {
        int p = packed.indexOf(WSEP2);
        return p < 0 ? "" : packed.substring(0, p);
    }

    private static String selText(String packed) {
        int p = packed.indexOf(WSEP2);
        return p < 0 ? packed : packed.substring(p + 1);
    }

    public static String watch(String action, String selector, int max, String key, int seconds,
                               String winId) {
        String act = action == null ? "" : action.trim().toLowerCase();
        if (act.isEmpty()) return "action 不能为空（start / poll / wait / stop / status）";
        boolean all = (key == null || key.trim().isEmpty());
        String k = all ? "main" : key.trim();
        // id 给的是窗口；不给就沿用当前窗口
        if (winId != null && !winId.trim().isEmpty()) {
            if (act.equals("start")) select(winId.trim());
        }
        if (act.equals("start")) {
            if (web == null) return "窗口没开";
            final String sel = (selector == null || selector.trim().isEmpty())
                ? "body" : selector.trim();
            final String owner = cur.id;
            synchronized (WATCH_SEL) { WATCH_SEL.put(k, packSel(owner, sel)); }
            synchronized (WATCH_BUF) { dropKeyLocked(k); }
            onUi(() -> injectWatch(web, k, sel));
            int active;
            synchronized (WATCH_SEL) { active = WATCH_SEL.size(); }
            return Json.obj("result", "已开始监听", "key", k, "window", owner,
                "selector", sel, "active", active,
                "hint", "不同 key 是彼此独立的 observer，且各自记住所属窗口；"
                    + "页面跳转只重挂本窗口那几路");
        }
        if (act.equals("poll") || act.equals("wait")) {
            int cap = Math.max(1, Math.min(300, max <= 0 ? 50 : max));
            boolean waited = act.equals("wait");
            if (waited) {
                int sec = Math.max(1, Math.min(50, seconds <= 0 ? 20 : seconds));
                long deadline = System.currentTimeMillis() + sec * 1000L;
                synchronized (WATCH_BUF) {
                    while (!hasKeyLocked(all ? null : k)) {
                        long left = deadline - System.currentTimeMillis();
                        if (left <= 0) break;
                        try {
                            WATCH_BUF.wait(Math.min(left, 800));
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
            return drainWatch(k, all, cap, waited);
        }
        if (act.equals("stop")) {
            java.util.List<String> ks = new java.util.ArrayList<>();
            synchronized (WATCH_SEL) {
                if (all) {
                    ks.addAll(WATCH_SEL.keySet());
                    WATCH_SEL.clear();
                } else if (WATCH_SEL.remove(k) != null) {
                    ks.add(k);
                }
            }
            synchronized (WATCH_BUF) {
                if (all) WATCH_BUF.clear();
                else dropKeyLocked(k);
            }
            if (web != null) {
                for (final String kk : ks) {
                    onUi(() -> {
                        try {
                            web.evaluateJavascript("(function(){try{var K=" + Json.quote(kk)
                                + ";if(window.__mcpWatch&&window.__mcpWatch[K]){"
                                + "window.__mcpWatch[K].disconnect();"
                                + "delete window.__mcpWatch[K];}}catch(e){}return 'ok';})()", null);
                        } catch (Throwable ignored) {
                        }
                        return "ok";
                    });
                }
            }
            if (ks.isEmpty()) return "没有在监听";
            return all ? "已停止全部监听（" + ks.size() + " 路）" : ("已停止监听 " + k);
        }
        if (act.equals("status")) {
            StringBuilder sb = new StringBuilder();
            synchronized (WATCH_SEL) {
                if (WATCH_SEL.isEmpty()) sb.append("未监听");
                else {
                    for (java.util.Map.Entry<String, String> en : WATCH_SEL.entrySet()) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(en.getKey())
                            .append(" · 窗口 ").append(selWin(en.getValue()))
                            .append(" · 范围 ").append(selText(en.getValue()));
                    }
                }
            }
            int q;
            synchronized (WATCH_BUF) { q = WATCH_BUF.size(); }
            sb.append("\n队列 ").append(q).append(" 块");
            return sb.toString();
        }
        return "未知 action: " + action + "（可选 start / poll / wait / stop / status）";
    }

    /** 去掉 evaluateJavascript 包在结果外面那层 JSON 字符串引号。 */
    private static String unquote(String r) {
        if (r == null) return "";
        String v = r.trim();
        if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) {
            v = v.substring(1, v.length() - 1);
        }
        return v.replace("\\n", "\n").replace("\\\"", "\"").replace("\\/", "/");
    }

    // ------------------------------------------------------------ 建 WebView

    /** 会把 web 建好并挂进 box；崩溃重建时也复用这一份。 */
    private static void mountWeb(final int radiusPx, final int barH) {
        barHeightPx = barH;
        web = new android.webkit.WebView(app);
        // 回调靠这个 tag 找回自己属于哪个窗口
        web.setTag(cur.id);
        // host 的 tag 用来从窗口壳里反查自己的 WebView（点回窗口恢复可输入时要用）
        if (host != null) host.setTag(web);
        // DOM 变化走这条桥推回 Java，不留在页面里，页面跳转也不会丢
        try {
            web.addJavascriptInterface(new WatchBridge(), "__mcpWatchBridge");
        } catch (Throwable ignored) {
        }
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
            // 换窗口时这份缓冲要跟着走，否则切回来日志就串了
            if (cur != null) {
                cur.console.clear();
                cur.console.addAll(CONSOLE);
            }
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
            putUrl(v, url);
            putProgress(v, 0);
            putError(v, "");
        }

        @Override
        public void onPageFinished(android.webkit.WebView v, String url) {
            putUrl(v, url);
            Win w = winOf(v);
            if (w != null && w.progress < 100) putProgress(v, 100);
            refreshNav(w, v);
            // 新文档里 observer 没了，只把**属于这个窗口**的那几路重挂上。
            // 以前无差别重挂，多开时会把这个窗口的 selector 挂到别的窗口去。
            Win self = winOf(v);
            String wid = self != null ? self.id : (cur != null ? cur.id : "");
            java.util.List<String> keys;
            synchronized (WATCH_SEL) {
                keys = new java.util.ArrayList<>(WATCH_SEL.keySet());
            }
            for (String kk : keys) {
                String packed;
                synchronized (WATCH_SEL) { packed = WATCH_SEL.get(kk); }
                if (packed == null) continue;
                if (!selWin(packed).equals(wid)) continue;
                String sel = selText(packed);
                if (!sel.isEmpty()) injectWatch(v, kk, sel);
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onReceivedError(android.webkit.WebView v, int code, String desc, String failingUrl) {
            String e = "[" + code + "] " + desc + " @ " + failingUrl;
            putError(v, e);
            note("error: " + e);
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
            putProgress(v, p);
        }

        @Override
        public void onReceivedTitle(android.webkit.WebView v, String title) {
            putTitle(v, title);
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
