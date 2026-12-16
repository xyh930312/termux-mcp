package com.termux.app.mcp.tools.web.render;
import com.termux.app.mcp.infra.log.BridgeLog;
import com.termux.app.mcp.infra.ui.BridgeUi;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.annotation.SuppressLint;
import android.graphics.*;
import android.view.*;
import android.widget.FrameLayout;
import java.util.*;

/** WebGestures：WebOverlayManager 拆出的职责模块，持有 owner 引用访问共享窗口状态。 */
public final class WebGestures {
    private final WebOverlayManager owner;
    public WebGestures(WebOverlayManager owner) { this.owner = owner; }

    public void attachResize(View handle, final FrameLayout wHost,
                                     final WindowManager.LayoutParams wParams, final boolean left) {
        final int[] start = new int[6];
        final int[] minW = {BridgeUi.dp(owner.app, 140)};
        final int[] minH = {BridgeUi.dp(owner.app, 90)};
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
                    owner.rlog(tag + " down x=" + start[4] + " y=" + start[5]
                        + " vw=" + start[2] + " vh=" + start[3]
                        + " rx=" + start[0] + " ry=" + start[1]);
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    android.graphics.Rect area = owner.usablePx();
                    int edge = BridgeUi.dp(owner.app, 4);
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
                        owner.rlog(tag + " move dxRaw=" + dxRaw + " dyRaw=" + dyRaw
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
                        owner.wm.updateViewLayout(wHost, wParams);
                    } catch (Throwable t) {
                        owner.rlog(tag + " 落 frame 失败: " + t);
                    }
                    owner.rlog(tag + " up w=" + wNew + " x=" + wParams.x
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
                        owner.rlog(tag + " 300ms 回读 view=" + vw + "x" + vh
                            + " expect=" + expectW + "x" + expectH
                            + " @" + wParams.x + "," + wParams.y
                            + (ok ? " 一致" : " 未生效"));
                    }, 300);
                    // 尺寸记到这份窗口对象上，别写静态（可能是别的窗口）
                    WebOverlayManager.Win win = winOfHost(wHost);
                    if (win != null) {
                        win.sizeW = wNew;
                        int barPx = win.barHeightPx > 0 ? win.barHeightPx : owner.barHeightPx;
                        // owner.sizeH 统一存“内容高”（不含顶栏），和 show 时 owner.sizeH + barH 保持一致
                        win.sizeH = Math.max(BridgeUi.dp(owner.app, 90), hNew - barPx);
                        win.params = wParams;
                        if (win == owner.cur) {
                            owner.sizeW= win.sizeW;
                            owner.sizeH= win.sizeH;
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
    public void attachPillDrag(final View pillView, final FrameLayout wHost,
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
                    if (Math.abs(dx) > BridgeUi.dp(owner.app, 5) || Math.abs(dy) > BridgeUi.dp(owner.app, 5)) moved[0] = true;
                    if (moved[0]) {
                        int[] pos = {start[2] + dx, start[3] + dy};
                        owner.clampInto(owner.usablePx(), pos, wParams.width, wParams.height);
                        wParams.x = pos[0];
                        wParams.y = pos[1];
                        try {
                            owner.wm.updateViewLayout(wHost, wParams);
                        } catch (Throwable ignored) {
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (!moved[0]) {
                        // 没挪动就是一次点击：还原成完整窗口
                        WebOverlayManager.Win w = winOfHost(wHost);
                        if (w != null) owner.activate(w.id);
                        owner.restore();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
                default:
                    return false;
            }
        });
    }

    /** 角上的三道细斜线手柄，left=true 画左下角那组（镜像）。 */    public View cornerHandle(final boolean left, final int AC) {
        return new View(owner.app) {
            @Override
            protected void onDraw(Canvas cv) {
                Paint pt = new Paint();
                pt.setAntiAlias(true);
                pt.setColor(AC == 0 ? 0x77E8EEE9 : owner.withAlpha(owner.lift(AC), 0.70f));
                pt.setStrokeWidth(BridgeUi.dp(owner.app, 1.1f));
                int w = getWidth();
                int h = getHeight();
                for (int i = 1; i <= 3; i++) {
                    int o = BridgeUi.dp(owner.app, i * 4f);
                    if (left) cv.drawLine(o, h - 1, 1, h - o, pt);
                    else cv.drawLine(w - o, h - 1, w - 1, h - o, pt);
                }
            }
        };
    }

    /** 按 owner.host 找回它所属的窗口。 */
    public WebOverlayManager.Win winOfHost(View h) {
        if (h == null) return null;
        for (WebOverlayManager.Win w : owner.WINS.values()) {
            if (w.host == h) return w;
        }
        return owner.cur;
    }

    /** 尺寸变了要让圆角 outline 重新算一遍，否则裁切框停在旧尺寸。 */
    public void invalidateOutlineDeep(View h) {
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
    public View.OnTouchListener dragListener(final FrameLayout wHost,
                                                     final WindowManager.LayoutParams wParams,
                                                     int[] down, boolean[] moved) {
        return (v, e) -> {
            // 认准「这块 owner.host 属于谁」，不要相信静态字段：它随时可能被切到别的窗口
            final WebOverlayManager.Win w = winOfHost(wHost);
            final WindowManager.LayoutParams p =
                (w != null && w.params != null) ? w.params : wParams;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (w != null) owner.activate(w.id);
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
                    if (Math.abs(dx) > BridgeUi.dp(owner.app, 4) || Math.abs(dy) > BridgeUi.dp(owner.app, 4)) moved[0] = true;
                    if (moved[0] && wHost != null) {
                        int[] pos = {down[2] + dx, down[3] + dy};
                        owner.clampInto(owner.usablePx(), pos, p.width, p.height);
                        p.x = pos[0];
                        p.y = pos[1];
                        try {
                            owner.wm.updateViewLayout(wHost, p);
                        } catch (Throwable ignored) {
                        }
                        if (w != null && w == owner.cur) {
                            owner.params.x = p.x;
                            owner.params.y = p.y;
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
    // ------------------------------------------------------------ DOM 监听
    //
}
