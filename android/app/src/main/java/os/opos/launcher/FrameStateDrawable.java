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
    static final int GREEN = 0xff39b54a;
    static final int RED = 0xffd32f2f;
    static final int DIM_GRAY = 0xff666666;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private FrameStatePolicy.Frame frame = FrameStatePolicy.resolve(
            FrameStatePolicy.State.QUEUED, false, false, 0, 0);
    private final float density;
    private int left, top, right, bottom;
    private int green = GREEN, red = RED, gray = DIM_GRAY, neutral = WHITE;
    private float textSize = 16f;

    FrameStateDrawable() { this(1f); }

    FrameStateDrawable(float density) {
        this.density = density;
    }

    void setPalette(int success, int error, int waiting, int connected) {
        green = success;
        red = error;
        gray = waiting;
        neutral = connected;
    }

    void setTextSize(float value) { textSize = Math.max(1f, value); }

    void setFrame(FrameStatePolicy.Frame value) {
        if (value != null) frame = value;
    }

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
        float size = Math.max(strokeWidth * 2.5f, textSize * 0.55f);
        float inset = strokeWidth + size * 0.18f;
        return new Mark(value.mark, right - inset - size, top + inset,
                right - inset, top + inset + size, WHITE);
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
        float widthDp = frame.style == FrameStatePolicy.Style.SPLIT ? LaneFrameStroke.ACTIVE_WIDTH_DP
                : frame.style == FrameStatePolicy.Style.DIM_GRAY ? LaneFrameStroke.WAITING_WIDTH_DP
                : LaneFrameStroke.RESULT_WIDTH_DP;
        float strokeWidth = Math.max(1f, widthDp * density);
        float inset = strokeWidth / 2f;
        left += inset;
        right -= inset;
        top += inset;
        bottom -= inset;
        if (right <= left || bottom <= top) return;
        paint.setPathEffect(frame.style == FrameStatePolicy.Style.DASHED || "‖".equals(frame.mark)
                ? new DashPathEffect(new float[] {6f * density, 4f * density}, 0) : null);
        if (frame.style == FrameStatePolicy.Style.SPLIT) {
            drawSegment(canvas, left, top, right, bottom, strokeWidth,
                    frame.phaseDegrees, frame.whiteShare, neutral);
            drawSegment(canvas, left, top, right, bottom, strokeWidth,
                    frame.phaseDegrees + frame.whiteShare * 360f,
                    1f - frame.whiteShare, green);
        } else {
            int color = color(frame.style);
            paint.setColor(color);
            paint.setStrokeWidth(strokeWidth);
            canvas.drawLine(left, top, right, top, paint);
            canvas.drawLine(right, top, right, bottom, paint);
            canvas.drawLine(right, bottom, left, bottom, paint);
            canvas.drawLine(left, bottom, left, top, paint);
        }
        paint.setPathEffect(null);
        Mark mark = markBounds(left, top, right, bottom, strokeWidth, frame);
        if (mark != null) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff333333);
            canvas.drawRect(mark.left - 1f, mark.top - 1f, mark.right + 1f, mark.bottom + 1f, paint);
            paint.setColor(mark.color);
            paint.setTextSize(mark.height());
            canvas.drawText(mark.text, mark.left, mark.bottom, paint);
            paint.setStyle(Paint.Style.STROKE);
        }
    }

    private void drawSegment(Canvas canvas, float left, float top, float right, float bottom,
                            float width, float startDegrees, float share, int color) {
        paint.setColor(color);
        paint.setStrokeWidth(width);
        float perimeter = 2f * ((right - left) + (bottom - top));
        float start = (startDegrees / 360f) * perimeter;
        float length = share * perimeter;
        float end = start + length;
        float cursor = start;
        while (cursor < end) {
            float offset = cursor % perimeter;
            float x1, y1, x2, y2;
            float topLength = right - left;
            float sideLength = bottom - top;
            if (offset < topLength) {
                float edgeLength = topLength - offset;
                x1 = left + offset; y1 = top; x2 = x1 + Math.min(edgeLength, end - cursor); y2 = top;
                cursor += Math.max(Math.min(edgeLength, end - cursor), 0.01f);
            } else if (offset < topLength + sideLength) {
                float sideOffset = offset - topLength;
                float edgeLength = sideLength - sideOffset;
                x1 = right; y1 = top + sideOffset; x2 = right; y2 = y1 + Math.min(edgeLength, end - cursor);
                cursor += Math.max(Math.min(edgeLength, end - cursor), 0.01f);
            } else if (offset < topLength * 2f + sideLength) {
                float bottomOffset = offset - topLength - sideLength;
                float edgeLength = topLength - bottomOffset;
                x1 = right - bottomOffset; y1 = bottom; x2 = x1 - Math.min(edgeLength, end - cursor); y2 = bottom;
                cursor += Math.max(Math.min(edgeLength, end - cursor), 0.01f);
            } else {
                float leftOffset = offset - topLength * 2f - sideLength;
                float edgeLength = sideLength - leftOffset;
                x1 = left; y1 = bottom - leftOffset; x2 = left; y2 = y1 - Math.min(edgeLength, end - cursor);
                cursor += Math.max(Math.min(edgeLength, end - cursor), 0.01f);
            }
            canvas.drawLine(x1, y1, x2, y2, paint);
        }
    }

    private int color(FrameStatePolicy.Style style) {
        switch (style) {
            case DIM_GRAY: return gray;
            case DASHED: return gray;
            case GREEN: return green;
            case RED: return red;
            case WHITE:
            case SPLIT:
            default: return neutral;
        }
    }
}
