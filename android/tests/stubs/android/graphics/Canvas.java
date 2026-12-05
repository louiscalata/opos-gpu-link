package android.graphics;

public class Canvas {
    public int save() { return 0; }
    public void translate(float x, float y) {}
    public void restoreToCount(int count) {}
    public int lineCount;
    public int rectCount;
    public float lastRectTop, lastRectBottom;
    public int lastLineColor, lastRectColor;
    public float lastLineWidth, lastLineX, lastLineY, lastLineEndX;
    public PathEffect lastLineEffect;
    public String text;
    public float textX, textY, textRight, textTop;
    public int textColor;
    public float textSize;
    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        rectCount++;
        lastRectTop = top;
        lastRectBottom = bottom;
        lastRectColor = paint.getColor();
    }
    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        lastRectColor = paint.getColor();
    }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx,
                              float ry, Paint paint) {
        drawRect(left, top, right, bottom, paint);
    }
    public void drawLine(float startX, float startY, float stopX, float stopY, Paint paint) {
        lineCount++;
        lastLineColor = paint.getColor();
        lastLineWidth = paint.getStrokeWidth();
        lastLineX = startX;
        lastLineY = startY;
        lastLineEndX = stopX;
        lastLineEffect = paint.getPathEffect();
    }
    public void drawText(String value, float x, float y, Paint paint) {
        text = value; textX = x; textY = y; textColor = paint.getColor(); textSize = paint.getTextSize();
        textRight = x + paint.getTextWidth(value); textTop = y - paint.getTextSize();
    }
}
