package com.termux.app.mcp.ui.overlay;
import com.termux.app.mcp.infra.ui.BridgeUi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * 稿子里的开关：31×18 的胶囊，开=绿轨+深色钮靠右，关=灰轨+浅灰钮靠左。
 * 用系统 Switch 的 tint 做不出这个形状（不同 ROM 还会裁边），所以自己画。
 */
public final class ToggleView extends View {

    public interface OnChange {
        void onChange(boolean checked);
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean checked;
    private OnChange listener;

    public ToggleView(Context c) {
        super(c);
        setClickable(true);
        setFocusable(false);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    public void setChecked(boolean v) {
        checked = v;
        invalidate();
    }

    public void setOnChange(OnChange l) {
        listener = l;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = resolveSize(BridgeUi.dp(getContext(), 31), widthSpec);
        int h = resolveSize(BridgeUi.dp(getContext(), 18), heightSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float r = h / 2f;

        p.setStyle(Paint.Style.FILL);
        p.setColor(checked ? BridgeUi.G : 0xFF2A322C);
        canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, p);

        float knobR = h * 0.36f;
        float cx = checked ? w - knobR - h * 0.14f : knobR + h * 0.14f;
        p.setColor(checked ? 0xFF0B0E0C : 0xFF8B958D);
        canvas.drawCircle(cx, r, knobR, p);
    }

    @Override
    public boolean performClick() {
        checked = !checked;
        invalidate();
        if (listener != null) listener.onChange(checked);
        return super.performClick();
    }
}
