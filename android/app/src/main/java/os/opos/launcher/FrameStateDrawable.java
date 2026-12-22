package os.opos.launcher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Draws a frame stroke from FrameStatePolicy without depending on lane UI classes. */
final class FrameStateDrawable extends Drawable {
    static final int WHITE = 0xffffffff;
    static final int GREEN = UiPalette.argb(UiPalette.OK_DARK);
    static final int DONE_FILL = UiPalette.argb(UiPalette.OK_LIGHT);
    static final int RED = UiPalette.argb(UiPalette.ERROR_DARK);
    static final int DIM_GRAY = 0xff5c5c5c;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private FrameStatePolicy.Frame frame = FrameStatePolicy.resolve(
            FrameStatePolicy.State.QUEUED, false, false, 0, 0);
    private final float density;
    private int left, top, right, bottom;
    private boolean retried;
    private boolean showQueuedEdge = true;
    private int currentAlpha = 255;
    private int green = GREEN, red = RED, gray = DIM_GRAY, neutral = WHITE;
    private float textSize = 16f;
    private boolean readerMarks;
    private final DashPathEffect pausedDash;

    FrameStateDrawable() { this(1f); }

    FrameStateDrawable(float density) {
        this.density = density;
        pausedDash = new DashPathEffect(new float[] {6f * density, 4f * density}, 0);
    }

    void setPalette(int success, int error, int waiting, int connected) {
        green = success;
        red = error;
        gray = waiting;
        neutral = connected;
    }

    void setReaderMarks(boolean enabled) { readerMarks = enabled; }

    void setTextSize(float value) { textSize = Math.max(1f, value); }

    void setFrame(FrameStatePolicy.Frame value) {
        if (value != null) { frame = value; currentAlpha = value.alpha; }
    }

    void setAnimatedAlpha(int alpha) { currentAlpha = alpha; }

    void setRetried(boolean value) { retried = value; }

    void setShowQueuedEdge(boolean value) { showQueuedEdge = value; }

    boolean isAnimated() { return frame.animated; }

    static final class Mark {
        final String text;
        final float left, top, right, bottom;
        final int color;
        Mark(String text, float left, float top, float right, float bottom, int color) {
            this.text = text; this.left = left; this.top = top;
            this.right = right; this.bottom = bottom; this.color = color;
        }
        float width() { return right - left; }
        float height() { return bottom - top; }
    }

    Mark markBounds(float left, float top, float right, float bottom, float strokeWidth,
                    FrameStatePolicy.Frame value) {
        if (value == null || value.mark.isEmpty()) return null;
        float size = markSize(strokeWidth);
        float inset = strokeWidth + size * 0.18f;
        return new Mark(value.mark, right - inset - size, top + inset,
                right - inset, top + inset + size, WHITE);
    }

    int markSpace() {
        float stroke = LaneFrameStroke.RESULT_WIDTH_DP * density;
        return (int) Math.ceil(stroke * 1.5f + markSize(stroke) * 1.18f + density);
    }

    private float markSize(float strokeWidth) {
        return Math.max(strokeWidth * 2.5f, textSize * 0.55f);
    }

    public void setBounds(int left, int top, int right, int bottom) {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom;
    }

    public void draw(Canvas canvas) {
        draw(canvas, left, top, right, bottom, frame);
    }

    public void setAlpha(int alpha) {}

    public void setColorFilter(ColorFilter colorFilter) {}

    public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    void draw(Canvas canvas, float left, float top, float right, float bottom,
              FrameStatePolicy.Frame frame) {
        float widthDp = frame.style == FrameStatePolicy.Style.ACTIVE
                ? LaneFrameStroke.ACTIVE_WIDTH_DP
                : frame.style == FrameStatePolicy.Style.DIM_GRAY ? LaneFrameStroke.WAITING_WIDTH_DP
                : LaneFrameStroke.RESULT_WIDTH_DP;
        float strokeWidth = widthDp * density;
        float inset = strokeWidth / 2f;
        left += inset;
        right -= inset;
        top += inset;
        bottom -= inset;
        if (right <= left || bottom <= top) return;
        DesignTokens look = DesignTokens.active;
        if (look != null) {
            drawDesigned(canvas, look, left, top, right, bottom, strokeWidth, frame);
            return;
        }
        if (frame.style == FrameStatePolicy.Style.GREEN) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(DONE_FILL);
            canvas.drawRect(left, top, right, bottom, paint);
        }
        paint.setPathEffect(frame.style == FrameStatePolicy.Style.DASHED ? pausedDash : null);
        paint.setColor(color(frame.style));
        paint.setAlpha(frame.animated ? currentAlpha : frame.alpha);
        paint.setStrokeWidth(strokeWidth);
        canvas.drawLine(left, top, right, top, paint);
        canvas.drawLine(right, top, right, bottom, paint);
        canvas.drawLine(right, bottom, left, bottom, paint);
        canvas.drawLine(left, bottom, left, top, paint);
        FrameStatePolicy.Style edge = showQueuedEdge ? FrameStatePolicy.queuedEdge(frame, retried) : null;
        if (edge != null) {
            float leadingWidth = 3f * density;
            paint.setColor(color(edge));
            paint.setStrokeWidth(leadingWidth);
            float x = left - inset + leadingWidth / 2f;
            canvas.drawLine(x, top - inset, x, bottom + inset, paint);
        }
        paint.setAlpha(255);
        paint.setPathEffect(null);
        Mark mark = markBounds(left, top, right, bottom, strokeWidth, frame);
        if (mark != null) {
            paint.setStyle(Paint.Style.FILL);
            if (frame.style != FrameStatePolicy.Style.GREEN) {
                paint.setColor(0xff333333);
                canvas.drawRect(mark.left - 1f, mark.top - 1f, mark.right + 1f, mark.bottom + 1f, paint);
            }
            paint.setColor(mark.color);
            if (readerMarks) {
                drawMark(canvas, paint, mark.text, mark.left, mark.top, mark.width());
            } else {
                paint.setTextSize(mark.height());
                canvas.drawText(mark.text, mark.left, mark.bottom, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
        }
    }

    /** A redesign card: a tonal fill, a quiet edge, and colour only on the state mark. */
    private void drawDesigned(Canvas canvas, DesignTokens look, float left, float top, float right,
                              float bottom, float strokeWidth, FrameStatePolicy.Frame frame) {
        float radius = look.radiusDp * density;
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(UiPalette.argb(look.surface));
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setPathEffect(frame.style == FrameStatePolicy.Style.DASHED ? pausedDash : null);
        int edge = frame.style == FrameStatePolicy.Style.RED ? red
                : frame.style == FrameStatePolicy.Style.GREEN
                || frame.style == FrameStatePolicy.Style.DIM_GRAY ? UiPalette.argb(look.hairline)
                : UiPalette.argb(look.ink);
        paint.setColor(edge);
        paint.setAlpha(frame.animated ? currentAlpha : frame.alpha);
        paint.setStrokeWidth(Math.min(strokeWidth, density * 1.5f));
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
        paint.setAlpha(255);
        paint.setPathEffect(null);
        Mark mark = markBounds(left, top, right, bottom, strokeWidth, frame);
        if (mark != null) {
            float size = mark.width();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(frame.style == FrameStatePolicy.Style.GREEN ? UiPalette.argb(look.ok)
                    : frame.style == FrameStatePolicy.Style.RED ? red : UiPalette.argb(look.ink));
            canvas.drawCircle(mark.left + size / 2f, mark.top + size / 2f, size / 2f, paint);
            paint.setColor(UiPalette.argb(look.surface));
            paint.setStyle(Paint.Style.STROKE);
            drawMark(canvas, paint, mark.text, mark.left + size * 0.1f, mark.top + size * 0.1f,
                    size * 0.8f);
        }
    }

    static void drawMark(Canvas canvas, Paint paint, String mark, float left, float top, float size) {
        float x1 = left + size * 0.25f;
        float x2 = left + size * 0.75f;
        float y1 = top + size * 0.25f;
        float y2 = top + size * 0.75f;
        float strokeWidth = paint.getStrokeWidth();
        float textSize = paint.getTextSize();
        android.graphics.PathEffect pathEffect = paint.getPathEffect();
        Paint.Cap cap = paint.getStrokeCap();
        paint.setStrokeWidth(size * 0.14f);
        paint.setPathEffect(null);
        paint.setStrokeCap(Paint.Cap.ROUND);
        switch (mark) {
            case "✓":
                float mid = left + size * 0.45f;
                canvas.drawLine(x1, top + size * 0.52f, mid, y2, paint);
                canvas.drawLine(mid, y2, x2, y1, paint);
                break;
            case "✕":
                canvas.drawLine(x1, y1, x2, y2, paint);
                canvas.drawLine(x1, y2, x2, y1, paint);
                break;
            case "‖":
                canvas.drawLine(x1, y1, x1, y2, paint);
                canvas.drawLine(x2, y1, x2, y2, paint);
                break;
            default:
                paint.setTextSize(size);
                canvas.drawText(mark, left, top + size, paint);
                paint.setTextSize(textSize);
                break;
        }
        paint.setStrokeWidth(strokeWidth);
        paint.setPathEffect(pathEffect);
        paint.setStrokeCap(cap);
    }

    private int color(FrameStatePolicy.Style style) {
        switch (style) {
            case DIM_GRAY: return gray;
            case GREEN: return green;
            case RED: return red;
            default: return neutral;
        }
    }
}
