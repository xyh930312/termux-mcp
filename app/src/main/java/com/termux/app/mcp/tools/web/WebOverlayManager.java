package com.termux.app.mcp.tools.web;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.web.client.WebClients;
import com.termux.app.mcp.tools.web.page.WebPages;
import com.termux.app.mcp.tools.web.page.WebWatcher;
import com.termux.app.mcp.tools.web.render.WebDisplay;
import com.termux.app.mcp.tools.web.render.WebGeometry;
import com.termux.app.mcp.tools.web.render.WebGestures;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;


/**
 * 网页窗：一个独立的 TYPE_APPLICATION_OVERLAY 窗口，主体是 WebView。
 * 圆角裁切、× 关闭、– 最小化成小胶囊、顶部隐形拖动区，全部不走 Activity。
 */
public final class WebOverlayManager {

    private final WebDisplay display = new WebDisplay(this);
    private final WebClients clients = new WebClients(this);
    private final WebPages pages = new WebPages(this);
    private final WebGestures gestures = new WebGestures(this);
    private final WebGeometry geometry = new WebGeometry(this);
    public final WebWatcher watcher = new WebWatcher(this);
    public final int WATCH_CAP = 400;
    public final char WSEP = (char) 1;
    public final char WSEP2 = (char) 2;
    public final java.util.ArrayDeque<String> WATCH_BUF = new java.util.ArrayDeque<>();
    public final java.util.LinkedHashMap<String, String> WATCH_SEL = new java.util.LinkedHashMap<>();

    public final Handler UI = new Handler(Looper.getMainLooper());
    /** 顶栏高度 dp：26 而不是 22，×/– 才有 21dp 的圆按钮空间。 */
    private final int BAR_DP = 26;
    public Context app;
    public WindowManager wm;

    /** 窗口根视图（常驻，最小化时只换尺寸与子视图可见性）。 */
    public FrameLayout host;
    /** 内容容器：WebView + 顶栏。 */
    public FrameLayout box;
    /** 最小化后的小胶囊。 */
    public LinearLayout pill;
    public android.webkit.WebView web;
    public WindowManager.LayoutParams params;

    public boolean minimized;
    public int sizeW;
    public int sizeH;
    /** 顶栏高度（px），崩溃重建 WebView 时要用。 */
    public int barHeightPx;
    /** 主题色：0 表示用设计稿默认深色，非 0 时顶栏/边框/胶囊/按钮全部跟着它走。 */
    public int accentColor;
    /** 自定义 UA；null 表示用 WebView 默认（带 "; wv)" 标记）。 */
    public String userAgent;

    // ------------------------------------------------------------ 多窗口
    //
    // 上面这一堆静态字段是「当前窗口」的镜像。每个窗口的完整状态存在 Win 里，
    // 切换时整体换进换出（capture/load）。这样 1500 行窗口逻辑一行都不用改，
    // 代价是同一时刻只有一份状态在静态字段上，所以必须独占访问——
    // MCP 是单连接串行处理，天然满足。

    /** 一个窗口的全部状态。 */
    public final class Win {
        public String id = "main";
        public FrameLayout host;
        public FrameLayout box;
        public LinearLayout pill;
        public android.webkit.WebView web;
        public WindowManager.LayoutParams params;
        public boolean minimized;
        public int sizeW, sizeH, barHeightPx, accentColor;
        public String userAgent;
        public final java.util.ArrayDeque<String> console = new java.util.ArrayDeque<>();
        public final java.util.ArrayList<String> downloads = new java.util.ArrayList<>();
        public int progress = 100;
        public String lastError = "", pageTitle = "", currentUrl = "";
        public View fullscreenView;
        public android.webkit.WebChromeClient.CustomViewCallback fullscreenCallback;
        public final long createdAt = android.os.SystemClock.uptimeMillis();
        /** 顶栏上的前进/后退按钮，没有历史时置灰。 */
        public TextView navBack, navFwd;
    }

    public final java.util.LinkedHashMap<String, Win> WINS = new java.util.LinkedHashMap<>();
    /** 当前被镜像到静态字段上的窗口，永不为 null。 */
    public Win cur = new Win();

    public void capture(Win w) {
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

    public void load(Win w) {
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
    public Win activate(String id) {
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
    public String select(String id) {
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
    public void checkpoint() {
        onUi(() -> {
            capture(cur);
            return "ok";
        });
    }

    /** WebView 回调里按 tag 找回自己的窗口，别串到别的窗口上去。 */
    public Win winOf(android.webkit.WebView v) {
        if (v != null) {
            Object t = v.getTag();
            if (t instanceof String) {
                Win w = WINS.get((String) t);
                if (w != null) return w;
            }
        }
        return cur;
    }

    public void putUrl(android.webkit.WebView v, String url) {
        Win w = winOf(v);
        if (w == null) return;
        w.currentUrl = url == null ? "" : url;
        if (w == cur) currentUrl = w.currentUrl;
    }

    public void putProgress(android.webkit.WebView v, int p) {
        Win w = winOf(v);
        if (w == null) return;
        w.progress = p;
        if (w == cur) progress = p;
    }

    public void putTitle(android.webkit.WebView v, String t) {
        Win w = winOf(v);
        if (w == null) return;
        w.pageTitle = t == null ? "" : t;
        if (w == cur) pageTitle = w.pageTitle;
    }

    public void putError(android.webkit.WebView v, String e) {
        Win w = winOf(v);
        if (w == null) return;
        w.lastError = e;
        if (w == cur) lastError = e;
    }

    /** 按历史可用性刷新顶栏的前进/后退按钮：没得退就置灰。 */
    public void refreshNav(Win w, android.webkit.WebView v) {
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
    public String listWins() {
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

    public float density() {
        return app == null ? 1f : app.getResources().getDisplayMetrics().density;
    }

    // —— 会话态：给 web_info / web_console / web_downloads 用
    public final java.util.ArrayDeque<String> CONSOLE = new java.util.ArrayDeque<>();
    public final int CONSOLE_MAX = 200;
    public final java.util.ArrayList<String> DOWNLOADS = new java.util.ArrayList<>();
    public volatile int progress = 100;
    public volatile String lastError = "";
    public volatile String pageTitle = "";
    public volatile String currentUrl = "";
    /** WebView 自定义视图（video 全屏）占位。 */
    public View fullscreenView;
    public android.webkit.WebChromeClient.CustomViewCallback fullscreenCallback;

    private WebOverlayManager() {
        WINS.put(cur.id, cur);
    }

    public String minimize() { return display.minimize(); }
    public String restore() { return display.restore(); }
    public String blur() { return display.blur(); }
    public String focus() { return display.focus(); }
    public String resizeTest(String id, int dx) { return display.resizeTest(id, dx); }
    public String hide() { return display.hide(); }
    public String blePage(Context c, int wDp, int hDp) { return display.blePage(c, wDp, hDp); }
    public String setUa(String spec) { return display.setUa(spec); }
    public String setSize(int wDp, int hDp) { return display.setSize(wDp, hDp); }
    public String nav(String url) { return display.nav(url); }
    public String js(String code) { return display.js(code); }
    public String shot(final String format, final int quality) { return display.shot(format, quality); }
    public String click(String selector) { return display.click(selector); }
    public String type(String selector, String text, boolean submit) { return display.type(selector, text, submit); }
    public String read(String selector, String attr, int max) { return display.read(selector, attr, max); }
    public String setDark(final boolean on) { return display.setDark(on); }
    public String setOpacity(final float alpha) { return display.setOpacity(alpha); }

    public TextView roundButton(String glyph, float size, int fill, int stroke, int ripple) { return geometry.roundButton(glyph, size, fill, stroke, ripple); }
    public android.graphics.Rect usablePx() { return geometry.usablePx(); }
    public int toDp(int px) { return geometry.toDp(px); }
    public void clampInto(android.graphics.Rect area, int[] xy, int w, int h) { geometry.clampInto(area, xy, w, h); }
    public void ensureDisplayWatch() { geometry.ensureDisplayWatch(); }
    public void reclamp() { geometry.reclamp(); }
    public int mix(int base, int over, float t) { return geometry.mix(base, over, t); }
    public int withAlpha(int color, float a) { return geometry.withAlpha(color, a); }
    public int lift(int color) { return geometry.lift(color); }
    public void rlog(String s) { geometry.rlog(s); }
    public void clipRound(android.widget.FrameLayout v, int r) { geometry.clipRound(v, r); }
    public void clipRound(android.webkit.WebView v, int r) { geometry.clipRound(v, r); }
    public int parseColor(String s) { return geometry.parseColor(s); }

    void attachResize(View handle, final FrameLayout wHost,
                                     final WindowManager.LayoutParams wParams, final boolean left) { gestures.attachResize(handle, wHost, wParams, left); }
    void attachPillDrag(final View pillView, final FrameLayout wHost,
                                       final WindowManager.LayoutParams wParams) { gestures.attachPillDrag(pillView, wHost, wParams); }
    public WebOverlayManager.Win winOfHost(View h) { return gestures.winOfHost(h); }
    public void invalidateOutlineDeep(View h) { gestures.invalidateOutlineDeep(h); }
    View.OnTouchListener dragListener(final FrameLayout wHost,
                                                     final WindowManager.LayoutParams wParams,
                                                     int[] down, boolean[] moved) { return gestures.dragListener(wHost, wParams, down, moved); }

    public String back() { return pages.back(); }
    public String forward() { return pages.forward(); }
    public String reload() { return pages.reload(); }
    public String info() { return pages.info(); }
    public String console(boolean clear) { return pages.console(clear); }
    public String downloads() { return pages.downloads(); }

    public void note(String s) { clients.note(s); }
    public void mountWeb(int radiusPx, int barH) { clients.mountWeb(radiusPx, barH); }

    private static final WebOverlayManager INSTANCE = new WebOverlayManager();

    /** 进程级单例访问器：悬浮窗是全局唯一资源。 */
    public static WebOverlayManager get() { return INSTANCE; }

    public boolean granted(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) return Settings.canDrawOverlays(c);
        return true;
    }

    public boolean isShowing() {
        return host != null;
    }

    public boolean isMinimized() {
        return minimized;
    }

    public String show(Context c, String url, int wDp, int hDp, int x, int y,
                              boolean withBar, int radiusDp, boolean closeButton, boolean minButton,
                              boolean resizeHandle, boolean focusable, int accent, boolean xyPx) {
        if (!granted(c)) return "没有悬浮窗权限，先 open_settings(overlay) 授权";
        if (url == null || url.trim().isEmpty()) return "url 不能为空";
        // detail 必须在 mcp-conn 线程写；onUi 会切主线程，那里 ThreadLocal 上下文收不到
        BridgeLog.detail("web_show " + wDp + "x" + hDp + (focusable ? " · 可输入" : "") + " · " + url.trim());
        return onUi(() -> showOnUi(c, url.trim(), wDp, hDp, x, y, withBar, radiusDp, closeButton, minButton,
            resizeHandle, focusable, accent, xyPx));
    }

    private String showOnUi(Context c, String url, int wDp, int hDp, int x, int y,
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
            if (minimized) display.restoreOnUi();
            return "窗口已在显示，已切换地址" + (focusable ? "（可输入）" : "")
                + (accent != 0 && accent != accentColor ? "；换色要先 web_hide 再 web_show" : "");
        }

        accentColor = accent;
        ensureDisplayWatch();
        int barH = withBar ? BridgeUi.dp(app, BAR_DP) : 0;
        final int radiusPx = BridgeUi.dp(app, Math.max(0, Math.min(36, radiusDp)));
        // 尺寸上限按真实可用区域算，不再写死 480x760
        android.graphics.Rect area = usablePx();
        int margin = BridgeUi.dp(app, 6);
        int maxW = Math.max(BridgeUi.dp(app, 140), area.width() - 2 * margin);
        int maxH = Math.max(BridgeUi.dp(app, 90), area.height() - barH - 2 * margin);
        sizeW = Math.min(Math.max(BridgeUi.dp(app, 140), BridgeUi.dp(app, wDp)), maxW);
        sizeH = Math.min(Math.max(BridgeUi.dp(app, 90), BridgeUi.dp(app, hDp)), maxH);
        // x/y 默认按 dp 解释（xy_unit=px 时按像素），负数表示自动落位
        int px = x < 0 ? BridgeUi.dp(app, 16) : (xyPx ? x : BridgeUi.dp(app, x));
        int py = y < 0 ? BridgeUi.dp(app, 120) : (xyPx ? y : BridgeUi.dp(app, y));
        int[] pos = {px, py};
        clampInto(area, pos, sizeW, sizeH + barH);
        x = pos[0];
        y = pos[1];

        final int AC = accentColor;
        final int barFill = AC == 0 ? 0xFF14161A : mix(0xFF14161A, AC, 0.30f);
        final int edge = AC == 0 ? 0x1AFFFFFF : withAlpha(AC, 0.55f);
        final int labelColor = AC == 0 ? BridgeUi.TX3 : withAlpha(lift(AC), 0.92f);
        // 默认主题也不再用「深底 + 55 alpha 描边」，那个在深色壁纸上等于看不见
        final int minFill = AC == 0 ? 0xFF20261F : withAlpha(AC, 0.20f);
        final int minStroke = AC == 0 ? 0x99FFFFFF : withAlpha(AC, 0.70f);
        // × 永远红底：换任何主题色都能一眼找到「关」
        final int closeFill = withAlpha(BridgeUi.RED, AC == 0 ? 0.22f : 0.24f);
        final int closeStroke = withAlpha(BridgeUi.RED, AC == 0 ? 0.80f : 0.85f);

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
        box.setBackground(BridgeUi.round(app, 0xE014161A, radiusDp, edge));   // #14161A @88%：既留桌面轮廓又不糊字
        clipRound(box, radiusPx);

        mountWeb(radiusPx, barH);

        LinearLayout bar = BridgeUi.horizontal(app);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(barFill);
        bar.setPadding(BridgeUi.dp(app, 8), 0, BridgeUi.dp(app, 5), 0);
        bar.addView(BridgeUi.monoText(app, "▶ WEB", 9f, labelColor));

        // 手势绑死在本窗口上：静态字段随时可能被切到别的窗口，闭包里绝不能直接读它
        final String myId = cur.id;
        final int navBtn = BridgeUi.dp(app, BAR_DP - 5);
        final LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(navBtn, navBtn);
        navLp.rightMargin = BridgeUi.dp(app, 2);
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
            int btn = BridgeUi.dp(app, BAR_DP - 5);
            LinearLayout.LayoutParams mlp1 = new LinearLayout.LayoutParams(btn, btn);
            mlp1.rightMargin = BridgeUi.dp(app, 4);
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
                    ViewGroup.LayoutParams.MATCH_PARENT, BridgeUi.dp(app, 2), Gravity.TOP);
                rlp2.topMargin = barH - BridgeUi.dp(app, 2);
                box.addView(rule, rlp2);
            }
        } else {
            // 无条模式：右上角浮两个按钮，盖在网页角上，不挡主要内容。
            int slot = 0;
            if (closeButton) {
                FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(
                    BridgeUi.dp(app, 24), BridgeUi.dp(app, 24), Gravity.TOP | Gravity.END);
                xlp.topMargin = BridgeUi.dp(app, 4);
                xlp.rightMargin = BridgeUi.dp(app, 4);
                box.addView(close, xlp);
                slot++;
            }
            if (minButton) {
                FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                    BridgeUi.dp(app, 24), BridgeUi.dp(app, 24), Gravity.TOP | Gravity.END);
                mlp.topMargin = BridgeUi.dp(app, 4);
                mlp.rightMargin = BridgeUi.dp(app, 4 + slot * 28);
                box.addView(min, mlp);
            }
        }

        host.addView(box, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 左下 / 右下两个缩放手柄：拖它改宽高，松手记住尺寸
        // 只画三道细斜线，不加底色块——之前那个小方块压在网页角上太显眼
        View resizerBR = gestures.cornerHandle(false, AC);
        View resizerBL = gestures.cornerHandle(true, AC);
        if (resizeHandle) {
            FrameLayout.LayoutParams brl = new FrameLayout.LayoutParams(
                BridgeUi.dp(app, 34), BridgeUi.dp(app, 34), Gravity.BOTTOM | Gravity.END);
            brl.bottomMargin = BridgeUi.dp(app, 2);
            brl.rightMargin = BridgeUi.dp(app, 2);
            host.addView(resizerBR, brl);

            FrameLayout.LayoutParams bll = new FrameLayout.LayoutParams(
                BridgeUi.dp(app, 34), BridgeUi.dp(app, 34), Gravity.BOTTOM | Gravity.START);
            bll.bottomMargin = BridgeUi.dp(app, 2);
            bll.leftMargin = BridgeUi.dp(app, 2);
            host.addView(resizerBL, bll);
        }

        // ---------------- 最小化胶囊
        pill = new LinearLayout(app);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER);
        pill.setBackground(BridgeUi.round(app, AC == 0 ? 0xE6151917 : mix(0xE6151917, AC, 0.25f), 20,
            AC == 0 ? BridgeUi.G_LINE : withAlpha(AC, 0.65f)));
        pill.addView(BridgeUi.monoText(app, "▶ WEB", 9f, AC == 0 ? BridgeUi.G2 : lift(AC)));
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
                ViewGroup.LayoutParams.MATCH_PARENT, BridgeUi.dp(app, 14), Gravity.TOP);
            glp.rightMargin = (closeButton || minButton) ? BridgeUi.dp(app, 50) : 0;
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
    public void applyFocusMode(boolean focusable) {
        applyFocusModeTo(host, params, web, focusable);
    }

    /**
     * 对**指定**窗口切「能不能打字」。
     * 多窗口下必须把 host/params/web 显式传进来：静态字段只指向当前窗口，
     * 拿它去处理别的窗口的 OUTSIDE 事件，会把对方打成不可获焦（w2 打不了字就是这个）。
     */
    void applyFocusModeTo(View h, WindowManager.LayoutParams p, View wv,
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

    /** 委托到 WebWatcher（监听模块）。 */
    public String watch(String action, String selector, int max, String key, int seconds,
                               String winId) {
        return watcher.watch(action, selector, max, key, seconds, winId);
    }

    // ------------------------------------------------------------ 建 WebView

    /** 会把 web 建好并挂进 box；崩溃重建时也复用这一份。 */
    // ------------------------------------------------------------ 桥接

    public boolean openChooser(android.webkit.ValueCallback<android.net.Uri[]> cb,
                                       android.webkit.WebChromeClient.FileChooserParams params) {
        try {
            BridgeActivity.setFileCallback(cb);
            android.content.Intent it = new android.content.Intent(app, BridgeActivity.class);
            it.setAction(BridgeActivity.ACTION_FILE);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("multiple",
                params != null && params.getMode() == android.webkit.WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE);
            String[] accept = params == null ? null : params.getAcceptTypes();
            if (accept != null) it.putExtra("accept", accept);
            app.startActivity(it);
            note("info: 已拉起文件选择器");
            return true;
        } catch (Throwable t) {
            BridgeActivity.setFileCallback(null);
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
    private void attach(Context c) {
        if (c == null) return;
        try {
            if (app == null) app = c.getApplicationContext();
            if (wm == null && app != null) wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        } catch (Throwable ignored) {
        }
    }

    public String grant(Context c, String[] perms) {
        if (perms == null || perms.length == 0) return "没有要申请的权限";
        attach(c);
        if (app == null) return "权限申请弹不出来：应用上下文未就绪，先调一次 web_show 或重试";
        try {
            android.content.Intent it = new android.content.Intent(app, BridgeActivity.class);
            it.setAction(BridgeActivity.ACTION_PERM);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("permissions", perms);
            app.startActivity(it);
            return "已弹出权限申请，请在系统弹窗上确认；结果用 web_info 看 permissions 字段";
        } catch (Throwable t) {
            return "权限申请弹不出来（可能被系统限制后台弹窗）: " + t;
        }
    }

    public String permissionState() {
        return BridgeActivity.lastPermissionResult;
    }

    // ------------------------------------------------------------ 对话框

    public interface StrCb {
        void run(String v);
    }

    public void dialog(String title, String msg, String ok, String cancel,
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

    public void promptDialog(String msg, String def, final StrCb onOk, final Runnable onCancel) {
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

    /** MCP 调用线程没有 Looper，所有 View 操作切主线程再回结果。 */
    public String onUi(java.util.concurrent.Callable<String> task) {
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
