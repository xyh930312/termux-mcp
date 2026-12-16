package com.termux.app.mcp.ui.overlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.termux.app.mcp.infra.ui.BridgeUi;

/** D3 四阶点阵热力图：圆角方块，深浅代表请求量。 */
public final class HeatGridView extends View {

    private int[] values = new int[0];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color = 0xFF3DDC84;
    private float cell, gap;

    public HeatGridView(Context context) { this(context, null); }

    public HeatGridView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        text.setColor(BridgeUi.TX3);
        text.setTextSize(BridgeUi.dp(context, 9f));
    }

    public void setData(int[] data, int color) {
        this.values = data == null ? new int[0] : data;
        this.color = color;
        requestLayout();
        invalidate();
    }

    private int cols() {
        int n = values.length;
        if (n <= 7) return Math.max(1, n);
        if (n <= 24) return 12;
        return 15;
    }

    private int rows() {
        int n = values.length;
        return Math.max(1, (n + cols() - 1) / cols());
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int width = MeasureSpec.getSize(wSpec);
        cell = BridgeUi.dp(getContext(), 15f);
        gap = BridgeUi.dp(getContext(), 4f);
        int h = Math.round(rows() * cell + (rows() - 1) * gap + BridgeUi.dp(getContext(), 24f));
        setMeasuredDimension(width, resolveSize(h, hSpec));
    }

    private static int blend(int bg, int fg, float t) {
        int r = (int) (((bg >> 16) & 0xff) + (((fg >> 16) & 0xff) - ((bg >> 16) & 0xff)) * t);
        int g = (int) (((bg >> 8) & 0xff) + (((fg >> 8) & 0xff) - ((bg >> 8) & 0xff)) * t);
        int b = (int) ((bg & 0xff) + ((fg & 0xff) - (bg & 0xff)) * t);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int n = values.length;
        if (n == 0) return;
        int cols = cols();
        int max = 1;
        for (int v : values) if (v > max) max = v;
        float radius = BridgeUi.dp(getContext(), 3f);
        for (int i = 0; i < n; i++) {
            int r = i / cols, c = i % cols;
            int v = values[i];
            float t = v <= 0 ? 0f : Math.max(0.28f, Math.min(1f, v / (float) max));
            int fill;
            if (v <= 0) fill = BridgeUi.SURFACE3;
            else if (t <= 0.40f) fill = blend(BridgeUi.SURFACE3, color, 0.30f);
            else if (t <= 0.72f) fill = blend(BridgeUi.SURFACE3, color, 0.62f);
            else fill = color;
            paint.setColor(fill);
            float x = c * (cell + gap);
            float y = r * (cell + gap);
            canvas.drawRoundRect(x, y, x + cell, y + cell, radius, radius, paint);
        }
        // 图例：少 ▪▪▪▪ 多
        float ly = rows() * cell + (rows() - 1) * gap + BridgeUi.dp(getContext(), 12f);
        float lx = 0f;
        float ls = BridgeUi.dp(getContext(), 8f);
        canvas.drawText("少", lx, ly + ls, text);
        lx += text.measureText("少") + BridgeUi.dp(getContext(), 5f);
        int[] legend = {
            BridgeUi.SURFACE3,
            blend(BridgeUi.SURFACE3, color, 0.30f),
            blend(BridgeUi.SURFACE3, color, 0.62f),
            color
        };
        for (int c : legend) {
            paint.setColor(c);
            canvas.drawRoundRect(lx, ly, lx + ls, ly + ls, BridgeUi.dp(getContext(), 2f),
                BridgeUi.dp(getContext(), 2f), paint);
            lx += ls + BridgeUi.dp(getContext(), 3f);
        }
        canvas.drawText("多", lx + BridgeUi.dp(getContext(), 2f), ly + ls, text);
    }
}
