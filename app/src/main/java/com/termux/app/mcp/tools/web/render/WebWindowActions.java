package com.termux.app.mcp.tools.web.render;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;
import android.os.Looper;
import android.view.*;
import android.webkit.WebView;
import com.termux.shared.mcp.Json;

/** 悬浮窗生命周期与窗口控制：最小化/还原、焦点、缩放与关闭。 */
final class WebWindowActions {
    private final WebOverlayManager owner;
    WebWindowActions(WebOverlayManager owner) { this.owner = owner; }

    public String minimize() {
        forceBlurOnHide();
        return owner.onUi(() -> {
            if (owner.host== null) return "窗口没开";
            if (owner.box== null || owner.pill== null) return "窗口状态异常，先 web_hide 再 web_show";
            if (owner.minimized) return "已经是最小化";
            owner.minimized= true;
            owner.box.setVisibility(View.GONE);
            owner.pill.setVisibility(View.VISIBLE);
            owner.params.width = BridgeUi.dp(owner.app, 140);
            owner.params.height = BridgeUi.dp(owner.app, 28);
            try {
                owner.wm.updateViewLayout(owner.host, owner.params);
            } catch (Throwable ignored) {
            }
            return "已最小化，点击小胶囊还原";
        });
    }

    public String restore() {
        return owner.onUi(() -> {
            if (owner.host== null) return "窗口没开";
            if (owner.box== null || owner.pill== null) return "窗口状态异常，先 web_hide 再 web_show";
            if (!owner.minimized) return "没有最小化";
            restoreOnUi();
            return "已还原";
        });
    }

    public void restoreOnUi() {
        owner.minimized= false;
        owner.pill.setVisibility(View.GONE);
        owner.box.setVisibility(View.VISIBLE);
        owner.params.width = owner.sizeW;
        owner.params.height = owner.sizeH + owner.barHeightPx;
        try {
            owner.wm.updateViewLayout(owner.host, owner.params);
        } catch (Throwable ignored) {
        }
    }

    public String blur() {
        return owner.onUi(() -> {
            if (owner.host== null) return "窗口没开";
            owner.applyFocusMode(false);
            return "已交还输入焦点";
        });
    }

    public String focus() {
        return owner.onUi(() -> {
            if (owner.host== null) return "窗口没开";
            owner.applyFocusMode(true);
            return "窗口已接管输入焦点";
        });
    }

    private void forceBlurOnHide() {
        try {
            if (owner.host != null) owner.applyFocusMode(false);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 自测：不经过触摸事件，直接按「左手柄拖动 dx」的效果改宽度，再回读真实 view 宽。
     * 用来区分「窗口管理器不认新 width」和「触摸没打到手柄」。
     */
    public String resizeTest(String id, int dx) {
        owner.select(id);
        return owner.onUi(() -> {
            if (owner.host== null || owner.params== null) return "窗口没开";
            final View h = owner.host;
            final int right = owner.params.x + owner.params.width;
            int w = Math.max(BridgeUi.dp(owner.app, 140), owner.params.width - dx);
            if (right - w < 0) w = right;
            final int nx = right - w;
            owner.rlog("test 改宽 w=" + owner.params.width + " x=" + owner.params.x
                + " → w=" + w + " x=" + nx + " dx=" + dx
                + " view前=" + h.getWidth() + "x" + h.getHeight());
            owner.params.width = w;
            owner.params.x = nx;
            try {
                owner.wm.updateViewLayout(h, owner.params);
            } catch (Throwable t) {
                owner.rlog("test updateViewLayout 失败: " + t);
                return "updateViewLayout 失败: " + t;
            }
            h.postDelayed(() -> owner.rlog("test 400ms 回读 view=" + h.getWidth() + "x" + h.getHeight()
                + " params=" + owner.params.width + "x" + owner.params.height + " @" + owner.params.x + "," + owner.params.y
                + (h.getWidth() == owner.params.width ? " 一致" : " 未生效")), 400);
            return "已改宽 w=" + w + " x=" + nx + "，400ms 后读 .mcp/resize.log 看回读";
        });
    }

    public String hide() {
        return owner.onUi(() -> {
            owner.releaseAudioFocus();
            if (owner.host != null) {
                try {
                    owner.wm.removeView(owner.host);
                } catch (Throwable ignored) {
                }
                owner.host= null;
                owner.box= null;
                owner.pill= null;
                owner.minimized= false;
            }
            if (owner.web != null) {
                try {
                    owner.web.loadUrl("about:blank");
                    owner.web.destroy();
                } catch (Throwable ignored) {
                }
                owner.web= null;
            }
            return "窗口已关闭";
        });
    }

    /** 打开内置的 BLE 调试台（owner.app assets 里的 ble.html）。 */

    public String setSize(int wDp, int hDp) {
        return owner.onUi(() -> {
            if (owner.host== null) return "窗口没开";
            if (owner.box== null || owner.pill== null) return "窗口状态异常，先 web_hide 再 web_show";
            if (owner.minimized) restoreOnUi();
            int barH = Math.max(0, owner.params.height - owner.sizeH);
            android.graphics.Rect area = owner.usablePx();
            int margin = BridgeUi.dp(owner.app, 6);
            int maxW = Math.max(BridgeUi.dp(owner.app, 140), area.width() - 2 * margin);
            int maxH = Math.max(BridgeUi.dp(owner.app, 90), area.height() - barH - 2 * margin);
            owner.sizeW= Math.min(Math.max(BridgeUi.dp(owner.app, 140), BridgeUi.dp(owner.app, wDp)), maxW);
            owner.sizeH= Math.min(Math.max(BridgeUi.dp(owner.app, 90), BridgeUi.dp(owner.app, hDp)), maxH);
            int[] pos = {owner.params.x, owner.params.y};
            owner.clampInto(area, pos, owner.sizeW, owner.sizeH + barH);
            owner.params.width = owner.sizeW;
            owner.params.height = owner.sizeH + barH;
            owner.params.x = pos[0];
            owner.params.y = pos[1];
            try {
                owner.wm.updateViewLayout(owner.host, owner.params);
            } catch (Throwable ignored) {
            }
            owner.invalidateOutlineDeep(owner.box);
            return "尺寸已改为 " + owner.toDp(owner.sizeW) + "x" + owner.toDp(owner.sizeH) + " dp"
                + (owner.toDp(owner.sizeW) != wDp || owner.toDp(owner.sizeH) != hDp ? "（请求 " + wDp + "x" + hDp + "，已按屏幕钳制）" : "");
        });
    }

}
