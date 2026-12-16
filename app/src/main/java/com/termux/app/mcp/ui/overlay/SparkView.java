package com.termux.app.mcp.ui.overlay;
import com.termux.app.mcp.infra.ui.BridgeUi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * 顶部那条绿色小柱：不是装饰，代表最近 40 秒的请求节拍。
 * 有请求就抬一格，空闲就是矮虚线。
 */
public final class SparkView extends View {

    private static final int BARS = 28;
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
        for (int i = 0; i < BARS; i++) levels[i] = 0.26f;
    }

    /** 由界面每秒调一次：请求数变了就推一格满高。 */
    public void push(int requests) {
        if (lastRequests >= 0 && requests != lastRequests) {
            levels[tick % BARS] = 1f;
        } else {
            levels[tick % BARS] = 0.26f;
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

        // 稿子是一排密集的 3px 柱子：柱宽固定，间距固定，从左往右铺，右边空着就画弱柱
        float gap = Math.max(1f, h * 0.06f);
        float barW = Math.max(2.5f, BridgeUi.dp(getContext(), 2.6f));
        int max = Math.max(1, (int) ((w + gap) / (barW + gap)));
        int count = Math.min(BARS, max);
        for (int i = 0; i < count; i++) {
            int idx = (tick + i - (count - 1) + BARS * 2) % BARS;
            float level = levels[idx];
            float barH = Math.max(h * 0.30f, h * level);
            paint.setAlpha((int) (70 + 185 * Math.min(1f, level)));
            float x = i * (barW + gap);
            canvas.drawRoundRect(x, h - barH, x + barW, h, barW / 2f, barW / 2f, paint);
        }
    }
}
