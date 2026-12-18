package com.termux.app.mcp.tools.web.render;
import android.os.Build;
import java.util.Locale;
import java.io.ByteArrayOutputStream;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;
import android.os.Looper;
import android.view.*;
import android.webkit.WebView;
import com.termux.shared.mcp.Json;

/** 页面操作：UA/导航/JS/截图/点击输入/阅读/深色/透明度。 */
final class WebPageActions {
    private final WebOverlayManager owner;
    WebPageActions(WebOverlayManager owner) { this.owner = owner; }

    public String blePage(Context c, int wDp, int hDp) {
        Context ctx = c != null ? c : owner.app;
        if (ctx == null) return "App 还没初始化";
        return owner.show(ctx, "file:///android_asset/ble.html", wDp, hDp, -1, -1,
            true, 16, true, true, true, true, 0, false);
    }

    /** 改浏览器标识并重载；对之后新开的窗口也生效。null/空 = 回 WebView 默认。 */
    public String setUa(String spec) {
        return owner.onUi(() -> {
            String ua = resolveUa(spec);
            owner.userAgent= ua;
            if (owner.web != null) {
                try {
                    owner.web.getSettings().setUserAgentString(ua);
                    owner.web.reload();
                } catch (Throwable e) {
                    return "设 UA 失败: " + e;
                }
            }
            if (ua == null) return "UA 已恢复 WebView 默认（带 ; wv 标记）";
            return "UA 已切换并重载 · " + ua;
        });
    }

    /** 预设名 → UA 串；认不出来的当成用户直接给的一整条 UA。 */
    private String resolveUa(String spec) {
        String s = spec == null ? "" : spec.trim();
        String low = s.toLowerCase(Locale.ROOT);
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

    public String nav(String url) {
        return owner.onUi(() -> {
            if (owner.web== null) return "窗口没开";
            if (url == null || url.trim().isEmpty()) return "url 不能为空";
            owner.web.loadUrl(url.trim());
            return "已打开 " + url;
        });
    }

    public String js(String code) {
        final WebView wv = owner.web;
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
        else owner.UI.post(r);
        try {
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return out[0] == null ? "(无返回)" : out[0];
    }

    // ------------------------------------------------------------ 感知与操作

    /** 截当前网页（不是整屏）。走 View.draw，硬件加速内容可能缺失。 */
    public String shot(final String format, final int quality) {
        return owner.onUi(() -> {
            final WebView wv = owner.web;
            if (wv == null) return Json.obj("error", "窗口没开");
            int w = wv.getWidth(), h = wv.getHeight();
            if (w <= 0 || h <= 0) return Json.obj("error", "窗口还没完成布局");
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                w, h, android.graphics.Bitmap.Config.ARGB_8888);
            wv.draw(new android.graphics.Canvas(bmp));
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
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
    public String click(String selector) {
        final WebView wv = owner.web;
        if (wv == null) return "窗口没开";
        String probe = "(function(){var e=document.querySelector(" + Json.quote(selector) + ");"
            + "if(!e)return '-1,-1,1';e.scrollIntoView({block:'center',inline:'center'});"
            + "var r=e.getBoundingClientRect();"
            + "if(r.width<=0||r.height<=0)return '-2,-2,1';"
            + "var vv=window.visualViewport;"
            + "var scale=(window.devicePixelRatio||1)*(vv&&vv.scale>0?vv.scale:1);"
            + "var ox=vv&&vv.offsetLeft?vv.offsetLeft:0;"
            + "var oy=vv&&vv.offsetTop?vv.offsetTop:0;"
            + "return (r.left+r.width/2-ox)+','+(r.top+r.height/2-oy)+','+scale;})()";
        String at = js(probe);
        if (at == null) return "取坐标失败";
        at = at.replace("\"", "").trim();
        if (at.startsWith("-1")) return "找不到元素: " + selector;
        // 宽高为 0 的多半是隐藏节点，按 (0,0) 点下去等于点在左上角，会误报成功
        if (at.startsWith("-2")) return "元素不可见（宽高为 0）: " + selector
            + "；换更具体的选择器，或先让它显示出来";
        String[] xy = at.split(",");
        if (xy.length < 2) return "坐标解析失败: " + at;
        // CSS 像素 → View 物理像素：裸 devicePixelRatio 不够，WebView 把 980 布局视口缩到窗口时
        // 还要乘 visualViewport.scale；visualViewport 平移时先减去 offset。
        float scale = xy.length >= 3 ? Float.parseFloat(xy[2]) : 1f;
        if (scale <= 0f) scale = 1f;
        final float x = Float.parseFloat(xy[0]) * scale;
        final float y = Float.parseFloat(xy[1]) * scale;
        final String[] out = new String[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        owner.UI.post(() -> {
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
    public String type(String selector, String text, boolean submit) {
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
    public String read(String selector, String attr, int max) {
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
    public String setDark(final boolean on) {
        return owner.onUi(() -> {
            if (owner.web== null) return "窗口没开";
            android.webkit.WebSettings ws = owner.web.getSettings();
            if (Build.VERSION.SDK_INT >= 33) {
                ws.setAlgorithmicDarkeningAllowed(on);
            } else if (Build.VERSION.SDK_INT >= 29) {
                ws.setForceDark(on
                    ? android.webkit.WebSettings.FORCE_DARK_ON
                    : android.webkit.WebSettings.FORCE_DARK_OFF);
            } else {
                return "系统低于 Android 10，不支持强制深色";
            }
            owner.web.reload();
            return "深色" + (on ? "已开" : "已关") + "，页面已重载";
        });
    }

    /** 整窗透明度，0.2 以下太难点，钳到 20%。 */
    public String setOpacity(final float alpha) {
        return owner.onUi(() -> {
            if (owner.host== null) return "窗口没开";
            float v = Math.max(0.2f, Math.min(1f, alpha));
            owner.host.setAlpha(v);
            return Json.obj("result", "透明度 " + Math.round(v * 100) + "%", "alpha", v);
        });
    }

}
