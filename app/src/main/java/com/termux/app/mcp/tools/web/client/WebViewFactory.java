package com.termux.app.mcp.tools.web.client;
import com.termux.app.mcp.tools.ble.BleManager;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.view.*;
import android.webkit.WebView;
import android.widget.FrameLayout;

/** WebView 构建与初始设置。 */
final class WebViewFactory {
    private WebViewFactory() {}

    static void mount(WebOverlayManager owner, WebClients clients, final int radiusPx, final int barH) {
        owner.barHeightPx= barH;
        owner.web= new android.webkit.WebView(owner.app);
        // 回调靠这个 tag 找回自己属于哪个窗口
        owner.web.setTag(owner.cur.id);
        // owner.host 的 tag 用来从窗口壳里反查自己的 WebView（点回窗口恢复可输入时要用）
        if (owner.host != null) owner.host.setTag(owner.web);
        // DOM 变化走这条桥推回 Java，不留在页面里，页面跳转也不会丢
        try {
            owner.web.addJavascriptInterface(owner.watcher.new WatchBridge(), "__mcpWatchBridge");
        } catch (Throwable ignored) {
        }
        owner.web.setBackgroundColor(0x00000000);   // 让网页自己决定底色，窗口可透出桌面
        try {
            android.webkit.WebView.setWebContentsDebuggingEnabled(true);
        } catch (Throwable ignored) {
        }
        android.webkit.WebSettings ws = owner.web.getSettings();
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
            if (owner.userAgent != null) ws.setUserAgentString(owner.userAgent);
        } catch (Throwable ignored) {
        }
        try {
            // 跟系统字体大小
            ws.setTextZoom((int) (100 * owner.app.getResources().getConfiguration().fontScale));
        } catch (Throwable ignored) {
        }
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(owner.web, true);
        } catch (Throwable ignored) {
        }
        try {
            // WebView 没有 Web Bluetooth，这里把自己的原生 BLE 暴露成 window.ble
            owner.web.addJavascriptInterface(BleManager.get().bridge.new Js(), "ble");
        } catch (Throwable ignored) {
        }
        owner.web.setWebViewClient(new WebViewClients.Client(owner, clients));
        owner.web.setWebChromeClient(new WebViewClients.Chrome(owner, clients));
        owner.web.setDownloadListener(new WebViewClients.Downloader(owner, clients));
        owner.web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        owner.clipRound(owner.web, radiusPx);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        wlp.topMargin = barH;
        owner.box.addView(owner.web, wlp);
    }

    /** 渲染进程被系统杀掉后，老 WebView 已经是死的，只能丢掉重建。 */
}
