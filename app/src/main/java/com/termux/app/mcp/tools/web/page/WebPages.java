package com.termux.app.mcp.tools.web.page;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.graphics.*;
import android.view.*;
import java.util.*;

/** WebPages：WebOverlayManager 拆出的职责模块，持有 owner 引用访问共享窗口状态。 */
public final class WebPages {
    private final WebOverlayManager owner;
    public WebPages(WebOverlayManager owner) { this.owner = owner; }

    public String back() {
        return owner.onUi(() -> {
            if (owner.web== null) return "窗口没开";
            if (!owner.web.canGoBack()) return "没有上一页";
            owner.web.goBack();
            return "已后退";
        });
    }

    public String forward() {
        return owner.onUi(() -> {
            if (owner.web== null) return "窗口没开";
            if (!owner.web.canGoForward()) return "没有下一页";
            owner.web.goForward();
            return "已前进";
        });
    }

    public String reload() {
        return owner.onUi(() -> {
            if (owner.web== null) return "窗口没开";
            owner.lastError= "";
            owner.progress= 0;
            owner.web.reload();
            return "已刷新";
        });
    }

    public String info() {
        // WebView 的所有 getter 都必须在主线程，这里必须切过去
        return owner.onUi(() -> {
            String url = owner.currentUrl;
            String title = owner.pageTitle;
            boolean canBack = false, canForward = false;
            if (owner.web != null) {
                try {
                    canBack = owner.web.canGoBack();
                    canForward = owner.web.canGoForward();
                    if (url == null || url.isEmpty()) url = owner.web.getUrl();
                    if (title == null || title.isEmpty()) title = owner.web.getTitle();
                } catch (Throwable ignored) {
                }
            }
            return "url: " + (url == null ? "" : url)
                + "\ntitle: " + (title == null ? "" : title)
                + "\nprogress: " + owner.progress
                + "\ncanBack: " + canBack + "  canForward: " + canForward
                + "\nshowing: " + (owner.host != null) + "  minimized: " + owner.minimized
                + "\naccent: " + (owner.accentColor == 0 ? "default"
                    : String.format(java.util.Locale.ROOT, "#%06X", owner.accentColor & 0xFFFFFF))
                + "\nlastError: " + (owner.lastError== null || owner.lastError.isEmpty() ? "(无)" : owner.lastError)
                + "\npermissions: " + owner.permissionState()
                + "\nconsoleLines: " + owner.CONSOLE.size();
        });
    }

    public String console(boolean clear) {
        StringBuilder sb = new StringBuilder();
        synchronized (owner.CONSOLE) {
            for (String l : owner.CONSOLE) sb.append(l).append('\n');
            if (clear) owner.CONSOLE.clear();
        }
        return sb.length() == 0 ? "(控制台是空的)" : sb.toString();
    }

    public String downloads() {
        StringBuilder sb = new StringBuilder();
        synchronized (owner.DOWNLOADS) {
            for (String d : owner.DOWNLOADS) sb.append(d).append('\n');
        }
        return sb.length() == 0 ? "(还没有下载)" : sb.toString();
    }

}
