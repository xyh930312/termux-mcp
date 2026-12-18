package com.termux.app.mcp.ui.overlay;
import android.widget.LinearLayout;
import com.termux.app.mcp.infra.ui.BridgeUi;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * 线性图标：用 Canvas 画，不用矢量 XML。
 * 稿子的图标是 1.6 描边的线性形状，这里逐个照着画；顺带避开 VectorDrawable
 * 在部分机型上路径解析抛异常导致界面直接闪退的问题。
 */
public final class IconView extends View {

    public enum Kind {
        KEY, WIFI, REFRESH, TERMINAL, LIST, SEARCH, COPY, GLOBE,
        PAUSE, PLAY, CHEVRON, SLIDERS, PULSE,
        LAYERS, GRID, FOLDER, FILE, BOLT, TRASH, INFO, CHEVRON_LEFT, DOT, SIGNAL, MORE
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private Kind kind = Kind.LIST;

    public IconView(Context context) {
        super(context);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(0xFF98A29A);
    }

    public void set(Kind k, int color) {
        this.kind = k;
        paint.setColor(color);
        invalidate();
    }

    public void tint(int color) {
        paint.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float s = Math.min(w, h);
        float stroke = Math.max(1.1f, s * 0.072f);
        paint.setStrokeWidth(stroke);
        paint.setStyle(Paint.Style.STROKE);

        canvas.save();
        canvas.translate((w - s) / 2f, (h - s) / 2f);
        float u = s / 24f; // 以 24 格为准画
        canvas.scale(u, u);

        path.reset();
        switch (kind) {
            case KEY: {
                canvas.drawCircle(8f, 12f, 3.4f, paint);
                canvas.drawLine(11.4f, 12f, 21f, 12f, paint);
                canvas.drawLine(17.5f, 12f, 17.5f, 16f, paint);
                canvas.drawLine(20f, 12f, 20f, 15f, paint);
                break;
            }
            case WIFI: {
                RectF r1 = new RectF(2f, 2f, 22f, 18f);
                canvas.drawArc(r1, 215f, 110f, false, paint);
                RectF r2 = new RectF(6f, 7f, 18f, 16f);
                canvas.drawArc(r2, 215f, 110f, false, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 18.5f, 1.5f, paint);
                break;
            }
            case REFRESH: {
                RectF r = new RectF(4f, 4f, 20f, 20f);
                canvas.drawArc(r, 40f, 280f, false, paint);
                path.moveTo(20f, 4f);
                path.lineTo(20f, 9f);
                path.lineTo(15f, 9f);
                canvas.drawPath(path, paint);
                break;
            }
            case TERMINAL: {
                RectF r = new RectF(3f, 5f, 21f, 19f);
                canvas.drawRoundRect(r, 3f, 3f, paint);
                path.moveTo(7f, 10f);
                path.lineTo(10f, 12.5f);
                path.lineTo(7f, 15f);
                canvas.drawPath(path, paint);
                canvas.drawLine(12.5f, 15.5f, 17f, 15.5f, paint);
                break;
            }
            case LIST: {
                canvas.drawLine(4f, 7f, 20f, 7f, paint);
                canvas.drawLine(4f, 12f, 20f, 12f, paint);
                canvas.drawLine(4f, 17f, 20f, 17f, paint);
                break;
            }
            case SEARCH: {
                canvas.drawCircle(11f, 11f, 5.5f, paint);
                canvas.drawLine(15.2f, 15.2f, 20f, 20f, paint);
                break;
            }
            case COPY: {
                RectF a = new RectF(9f, 9f, 20f, 20f);
                canvas.drawRoundRect(a, 2f, 2f, paint);
                path.moveTo(15f, 9f);
                path.lineTo(15f, 6f);
                path.lineTo(6f, 6f);
                path.lineTo(6f, 15f);
                path.lineTo(9f, 15f);
                canvas.drawPath(path, paint);
                break;
            }
            case GLOBE: {
                canvas.drawCircle(12f, 12f, 8.5f, paint);
                RectF meridian = new RectF(7.5f, 3.5f, 16.5f, 20.5f);
                canvas.drawOval(meridian, paint);
                canvas.drawLine(3.5f, 12f, 20.5f, 12f, paint);
                break;
            }
            case PAUSE: {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(new RectF(7f, 5f, 10.5f, 19f), 1f, 1f, paint);
                canvas.drawRoundRect(new RectF(13.5f, 5f, 17f, 19f), 1f, 1f, paint);
                break;
            }
            case PLAY: {
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(8f, 5f);
                path.lineTo(19f, 12f);
                path.lineTo(8f, 19f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case CHEVRON: {
                path.moveTo(9.5f, 6f);
                path.lineTo(15f, 12f);
                path.lineTo(9.5f, 18f);
                canvas.drawPath(path, paint);
                break;
            }
            case SLIDERS: {
                canvas.drawLine(4f, 8f, 20f, 8f, paint);
                canvas.drawLine(4f, 16f, 20f, 16f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(9f, 8f, 2f, paint);
                canvas.drawCircle(15f, 16f, 2f, paint);
                break;
            }
            case SIGNAL: {
                RectF a1 = new RectF(4f, 6f, 20f, 22f);
                canvas.drawArc(a1, 200f, 140f, false, paint);
                RectF a2 = new RectF(8f, 11f, 16f, 19f);
                canvas.drawArc(a2, 205f, 130f, false, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 18.5f, 1.7f, paint);
                break;
            }
            case MORE: {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(6f, 12f, 1.7f, paint);
                canvas.drawCircle(12f, 12f, 1.7f, paint);
                canvas.drawCircle(18f, 12f, 1.7f, paint);
                break;
            }
            case LAYERS: {
                path.addRoundRect(new RectF(3f, 4f, 21f, 9.5f), 2f, 2f, Path.Direction.CW);
                canvas.drawPath(path, paint);
                path.reset();
                path.addRoundRect(new RectF(3f, 14.5f, 21f, 20f), 2f, 2f, Path.Direction.CW);
                canvas.drawPath(path, paint);
                break;
            }
            case GRID: {
                paint.setStyle(Paint.Style.FILL);
                float r = 2.2f;
                for (int gx = 0; gx < 2; gx++) {
                    for (int gy = 0; gy < 2; gy++) {
                        float cx = 7.5f + gx * 9f;
                        float cy = 7.5f + gy * 9f;
                        canvas.drawRoundRect(new RectF(cx - 3.4f, cy - 3.4f, cx + 3.4f, cy + 3.4f),
                            r, r, paint);
                    }
                }
                break;
            }
            case FOLDER: {
                path.moveTo(3.5f, 8f);
                path.lineTo(3.5f, 19f);
                path.lineTo(20.5f, 19f);
                path.lineTo(20.5f, 9.5f);
                path.lineTo(11f, 9.5f);
                path.lineTo(9f, 6f);
                path.lineTo(3.5f, 6f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case FILE: {
                path.moveTo(6f, 3.5f);
                path.lineTo(14f, 3.5f);
                path.lineTo(18.5f, 8f);
                path.lineTo(18.5f, 20.5f);
                path.lineTo(6f, 20.5f);
                path.close();
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(14f, 3.5f);
                path.lineTo(14f, 8f);
                path.lineTo(18.5f, 8f);
                canvas.drawPath(path, paint);
                break;
            }
            case BOLT: {
                path.moveTo(13.5f, 3f);
                path.lineTo(7f, 13.5f);
                path.lineTo(11.8f, 13.5f);
                path.lineTo(10.5f, 21f);
                path.lineTo(17f, 10.5f);
                path.lineTo(12.2f, 10.5f);
                path.close();
                canvas.drawPath(path, paint);
                break;
            }
            case TRASH: {
                canvas.drawLine(4.5f, 7f, 19.5f, 7f, paint);
                path.addRoundRect(new RectF(6.5f, 7f, 17.5f, 20.5f), 2f, 2f, Path.Direction.CW);
                canvas.drawPath(path, paint);
                canvas.drawLine(9.5f, 4f, 14.5f, 4f, paint);
                canvas.drawLine(10f, 10.5f, 10f, 17.5f, paint);
                canvas.drawLine(14f, 10.5f, 14f, 17.5f, paint);
                break;
            }
            case INFO: {
                canvas.drawCircle(12f, 12f, 8.6f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 8.2f, 1.15f, paint);
                canvas.drawRoundRect(new RectF(11.1f, 11f, 12.9f, 17f), 0.9f, 0.9f, paint);
                break;
            }
            case CHEVRON_LEFT: {
                path.moveTo(14.5f, 6f);
                path.lineTo(9f, 12f);
                path.lineTo(14.5f, 18f);
                canvas.drawPath(path, paint);
                break;
            }
            case DOT: {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12f, 12f, 3f, paint);
                break;
            }
            case PULSE: {
                path.moveTo(3f, 12f);
                path.lineTo(7f, 12f);
                path.lineTo(9.5f, 5f);
                path.lineTo(13.5f, 19f);
                path.lineTo(16f, 12f);
                path.lineTo(21f, 12f);
                canvas.drawPath(path, paint);
                break;
            }
        }
        canvas.restore();
    }

    public static IconView make(Context c, Kind kind, int sizeDp, int color) {
        IconView v = new IconView(c);
        v.set(kind, color);
        v.setLayoutParams(new LinearLayout.LayoutParams(
            BridgeUi.dp(c, sizeDp), BridgeUi.dp(c, sizeDp)));
        return v;
    }
}
