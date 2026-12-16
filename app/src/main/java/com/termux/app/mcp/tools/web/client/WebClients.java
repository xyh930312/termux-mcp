package com.termux.app.mcp.tools.web.client;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.ble.BleManager;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;
import android.os.Build;
import android.graphics.*;
import android.view.*;
import android.widget.FrameLayout;
import android.webkit.WebView;
import java.util.*;

/** WebClients：WebOverlayManager 拆出的职责模块，持有 owner 引用访问共享窗口状态。 */
public final class WebClients {
    private final WebOverlayManager owner;
    public WebClients(WebOverlayManager owner) { this.owner = owner; }

    public void mountWeb(final int radiusPx, final int barH) {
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
        owner.web.setWebViewClient(new Client());
        owner.web.setWebChromeClient(new Chrome());
        owner.web.setDownloadListener(new Downloader());
        owner.web.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        owner.clipRound(owner.web, radiusPx);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        wlp.topMargin = barH;
        owner.box.addView(owner.web, wlp);
    }

    /** 渲染进程被系统杀掉后，老 WebView 已经是死的，只能丢掉重建。 */
    private void rebuildAfterCrash() {
        try {
            BridgeLog.detail("渲染进程挂了，重建 WebView");
            note("error: 渲染进程崩溃，已重建");
            final String url = owner.currentUrl;
            if (owner.web != null) {
                try {
                    owner.box.removeView(owner.web);
                    owner.web.destroy();
                } catch (Throwable ignored) {
                }
                owner.web= null;
            }
            mountWeb(BridgeUi.dp(owner.app, 12), owner.barHeightPx);
            if (url != null && !url.isEmpty()) owner.web.loadUrl(url);
        } catch (Throwable t) {
            note("error: 重建失败 " + t);
        }
    }

    /** 往控制台环形缓冲里塞一条，供 web_console 读。 */
    public void note(String line) {
        if (line == null) return;
        synchronized (owner.CONSOLE) {
            owner.CONSOLE.addLast(line.length() > 400 ? line.substring(0, 400) : line);
            while (owner.CONSOLE.size() > owner.CONSOLE_MAX) owner.CONSOLE.removeFirst();
            // 换窗口时这份缓冲要跟着走，否则切回来日志就串了
            if (owner.cur != null) {
                owner.cur.console.clear();
                owner.cur.console.addAll(owner.CONSOLE);
            }
        }
    }

    // ------------------------------------------------------------ Client / Chrome

    private boolean hasPerm(String perm) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
            return owner.app.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private class Client extends android.webkit.WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(android.webkit.WebView v, String url) {
            return handOff(url) || super.shouldOverrideUrlLoading(v, url);
        }

        @Override
        public void onPageStarted(android.webkit.WebView v, String url, android.graphics.Bitmap fav) {
            owner.putUrl(v, url);
            owner.putProgress(v, 0);
            owner.putError(v, "");
        }

        @Override
        public void onPageFinished(android.webkit.WebView v, String url) {
            owner.putUrl(v, url);
            WebOverlayManager.Win w = owner.winOf(v);
            if (w != null && w.progress < 100) owner.putProgress(v, 100);
            owner.refreshNav(w, v);
            // 新文档里 observer 没了，只把**属于这个窗口**的那几路重挂上。
            // 以前无差别重挂，多开时会把这个窗口的 selector 挂到别的窗口去。
            WebOverlayManager.Win self = owner.winOf(v);
            String wid = self != null ? self.id : (owner.cur != null ? owner.cur.id : "");
            java.util.List<String> keys;
            synchronized (owner.WATCH_SEL) {
                keys = new java.util.ArrayList<>(owner.WATCH_SEL.keySet());
            }
            for (String kk : keys) {
                String packed;
                synchronized (owner.WATCH_SEL) { packed = owner.WATCH_SEL.get(kk); }
                if (packed == null) continue;
                if (!owner.watcher.selWin(packed).equals(wid)) continue;
                String sel = owner.watcher.selText(packed);
                if (!sel.isEmpty()) owner.watcher.injectWatch(v, kk, sel);
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onReceivedError(android.webkit.WebView v, int code, String desc, String failingUrl) {
            String e = "[" + code + "] " + desc + " @ " + failingUrl;
            owner.putError(v, e);
            note("error: " + e);
        }

        @Override
        public boolean onRenderProcessGone(android.webkit.WebView v,
                                           android.webkit.RenderProcessGoneDetail detail) {
            owner.UI.post(WebClients.this::rebuildAfterCrash);
            return true;
        }
    }

    /** 把 tel:/mailto:/intent:// 之类交给系统，返回 true 表示我们自己消化了。 */
    private boolean handOff(String url) {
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
            owner.app.startActivity(it);
            note("info: 外链已交给系统 " + url);
        } catch (Throwable t) {
            note("error: 外链打不开 " + url + " · " + t);
        }
        return true;
    }

    private class Chrome extends android.webkit.WebChromeClient {
        @Override
        public void onProgressChanged(android.webkit.WebView v, int p) {
            owner.putProgress(v, p);
        }

        @Override
        public void onReceivedTitle(android.webkit.WebView v, String title) {
            owner.putTitle(v, title);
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
            return owner.openChooser(cb, params);
        }

        @Override
        public void onPermissionRequest(final android.webkit.PermissionRequest req) {
            owner.UI.post(() -> {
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
            final android.webkit.WebView tmp = new android.webkit.WebView(owner.app);
            tmp.setWebViewClient(new android.webkit.WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(android.webkit.WebView vv, String url) {
                    if (owner.web != null) owner.web.loadUrl(url);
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
            if (owner.fullscreenView != null) {
                cb.onCustomViewHidden();
                return;
            }
            owner.fullscreenView= view;
            owner.fullscreenCallback= cb;
            try {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                owner.host.addView(view, lp);
                note("info: 进入自定义全屏");
            } catch (Throwable t) {
                note("error: 全屏挂载失败 " + t);
            }
        }

        @Override
        public void onHideCustomView() {
            if (owner.fullscreenView== null) return;
            try {
                owner.host.removeView(owner.fullscreenView);
            } catch (Throwable ignored) {
            }
            owner.fullscreenView= null;
            if (owner.fullscreenCallback != null) {
                try {
                    owner.fullscreenCallback.onCustomViewHidden();
                } catch (Throwable ignored) {
                }
                owner.fullscreenCallback= null;
            }
            note("info: 退出全屏");
        }

        @Override
        public boolean onJsAlert(android.webkit.WebView v, String url, String msg,
                                 final android.webkit.JsResult r) {
            owner.dialog(null, msg, "确定", null, r::confirm, r::cancel);
            return true;
        }

        @Override
        public boolean onJsConfirm(android.webkit.WebView v, String url, String msg,
                                   final android.webkit.JsResult r) {
            owner.dialog(null, msg, "确定", "取消", r::confirm, r::cancel);
            return true;
        }

        @Override
        public boolean onJsPrompt(android.webkit.WebView v, String url, String msg, String def,
                                  final android.webkit.JsPromptResult r) {
            owner.promptDialog(msg, def, r::confirm, r::cancel);
            return true;
        }
    }

    private class Downloader implements android.webkit.DownloadListener {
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
                    (android.app.DownloadManager) owner.app.getSystemService(Context.DOWNLOAD_SERVICE);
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
                synchronized (owner.DOWNLOADS) {
                    owner.DOWNLOADS.add(id + " · " + name + " · " + url);
                    while (owner.DOWNLOADS.size() > 50) owner.DOWNLOADS.remove(0);
                }
                note("info: 已加入下载队列 #" + id + " " + name);
            } catch (Throwable t) {
                note("error: 下载启动失败 " + t);
            }
        }
    }

}
