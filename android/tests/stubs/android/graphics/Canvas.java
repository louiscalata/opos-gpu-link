package android.graphics;

public class Canvas {
    public int lineCount;
    public String text;
    public float textX, textY, textRight, textTop;
    public int textColor;
    public float textSize;
    public void drawRect(float left, float top, float right, float bottom, Paint paint) {}
    public void drawLine(float startX, float startY, float stopX, float stopY, Paint paint) { lineCount++; }
    public void drawText(String value, float x, float y, Paint paint) {
        text = value; textX = x; textY = y; textColor = paint.getColor(); textSize = paint.getTextSize();
        textRight = x + paint.getTextWidth(value); textTop = y - paint.getTextSize();
    }
}
