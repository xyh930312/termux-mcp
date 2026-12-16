package com.termux.app.mcp.ui.overlay;
import com.termux.app.mcp.infra.ui.BridgeUi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * 顶部那组绿色点阵（D1 圆点二值）：不是装饰，代表最近 42 秒的请求节拍。
 * 有请求就亮一格，空闲是暗点。
 */
public final class SparkView extends View {

    private static final int BARS = 42;
    private static final int COLS = 14;
    private static final int ROWS = 3;
    private final float[] levels = new float[BARS];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public void setColor(int color) {
        paint.setColor(color);
        invalidate();
    }
    private int lastRequests = -1;
    private int tick;

    public SparkView(Context context) {
        this(context, null);
    }

    public SparkView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        paint.setColor(0xFF3BE08C);
        for (int i = 0; i < BARS; i++) levels[i] = 0f;
    }

    /** 由界面每秒调一次：请求数变了就推一格满高。 */
    public void push(int requests) {
        if (lastRequests >= 0 && requests != lastRequests) {
            levels[tick % BARS] = 1f;
        } else {
            levels[tick % BARS] = 0f;
        }
        lastRequests = requests;
        tick++;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        float pad = BridgeUi.dp(getContext(), 1f);
        float gapX = (w - pad * 2) / (COLS - 1);
        float radio = Math.min(gapX * 0.34f, h / (ROWS * 2.6f));
        float cy0 = h * 0.5f - gapX * (ROWS - 1) * 0.5f;
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                int pos = r * COLS + c;
                int idx = (tick - (BARS - 1 - pos) + BARS * 4) % BARS;
                float level = levels[idx];
                paint.setAlpha(level >= 0.5f ? 255 : 46);
                float cx = pad + c * gapX;
                float cy = cy0 + r * gapX;
                canvas.drawCircle(cx, cy, radio, paint);
            }
        }
    }
}
