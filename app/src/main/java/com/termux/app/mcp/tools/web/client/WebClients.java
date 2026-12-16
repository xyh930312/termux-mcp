package com.termux.app.mcp.tools.web.client;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;
import android.os.Build;

/** WebClients：WebView 构建、崩溃重建、控制台记录、外链与权限辅助。 */
public final class WebClients {
    private final WebOverlayManager owner;
    public WebClients(WebOverlayManager owner) { this.owner = owner; }

    public void mountWeb(final int radiusPx, final int barH) {
        WebViewFactory.mount(owner, this, radiusPx, barH);
    }

    void rebuildAfterCrash() {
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

    boolean hasPerm(String perm) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
            return owner.app.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    boolean handOff(String url) {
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

}
