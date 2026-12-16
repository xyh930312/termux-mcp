package com.termux.app.mcp.tools.web.client;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.webkit.WebView;
import android.widget.FrameLayout;
import java.util.*;

/** WebView 回调实现：页面导航、权限、窗口、下载。 */
final class WebViewClients {
    private WebViewClients() {}
    static class Client extends android.webkit.WebViewClient {
        private final WebOverlayManager owner;
        private final WebClients clients;
        Client(WebOverlayManager owner, WebClients clients) { this.owner = owner; this.clients = clients; }
        @Override
        public boolean shouldOverrideUrlLoading(android.webkit.WebView v, String url) {
            return clients.handOff(url) || super.shouldOverrideUrlLoading(v, url);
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
            clients.note("error: " + e);
        }

        @Override
        public boolean onRenderProcessGone(android.webkit.WebView v,
                                           android.webkit.RenderProcessGoneDetail detail) {
            owner.UI.post(clients::rebuildAfterCrash);
            return true;
        }
    }

    /** 把 tel:/mailto:/intent:// 之类交给系统，返回 true 表示我们自己消化了。 */

    static class Chrome extends android.webkit.WebChromeClient {
        private final WebOverlayManager owner;
        private final WebClients clients;
        Chrome(WebOverlayManager owner, WebClients clients) { this.owner = owner; this.clients = clients; }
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
            clients.note("console " + m.messageLevel() + ": " + m.message()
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
                        if (perm != null && clients.hasPerm(perm)) ok.add(res);
                    }
                    if (ok.isEmpty()) {
                        req.deny();
                        clients.note("warn: 摄像头/麦克风被拒（应用未授权，先 web_grant audio,camera）");
                    } else {
                        req.grant(ok.toArray(new String[0]));
                        clients.note("info: 已放行 " + ok);
                    }
                } catch (Throwable t) {
                    clients.note("error: 权限应答失败 " + t);
                }
            });
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin,
                                                       android.webkit.GeolocationPermissions.Callback cb) {
            boolean ok = clients.hasPerm(android.Manifest.permission.ACCESS_FINE_LOCATION)
                || clients.hasPerm(android.Manifest.permission.ACCESS_COARSE_LOCATION);
            cb.invoke(origin, ok, false);
            clients.note(ok ? "info: 定位放行 " + origin : "warn: 定位被拒（先 web_grant location）");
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
                    clients.note("info: 新窗口转为当前窗口 " + url);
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
                clients.note("error: 新窗口承接失败 " + t);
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
                clients.note("info: 进入自定义全屏");
            } catch (Throwable t) {
                clients.note("error: 全屏挂载失败 " + t);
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
            clients.note("info: 退出全屏");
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


    static class Downloader implements android.webkit.DownloadListener {
        private final WebOverlayManager owner;
        private final WebClients clients;
        Downloader(WebOverlayManager owner, WebClients clients) { this.owner = owner; this.clients = clients; }
        @Override
        public void onDownloadStart(String url, String ua, String contentDisposition, String mime, long len) {
            try {
                if (url == null) return;
                if (url.startsWith("blob:")) {
                    clients.note("warn: blob: 下载需要 JS 侧取内容，暂不支持");
                    return;
                }
                if (url.startsWith("data:")) {
                    clients.note("warn: data: 下载暂不支持，可用 web_js 取内容再 fs_write");
                    return;
                }
                android.app.DownloadManager dm =
                    (android.app.DownloadManager) owner.app.getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) {
                    clients.note("error: 系统没有 DownloadManager");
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
                clients.note("info: 已加入下载队列 #" + id + " " + name);
            } catch (Throwable t) {
                clients.note("error: 下载启动失败 " + t);
            }
        }
    }

}
