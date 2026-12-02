package android.graphics;

public class Paint {
    public void setTypeface(Typeface face) {}

    public static final int ANTI_ALIAS_FLAG = 1;
    public enum Style { STROKE, FILL }
    private int color;
    private float strokeWidth;
    private float textSize;
    private int alpha = 255;
    public Paint(int flags) {}
    public void setColor(int color) { this.color = color; }
    public void setAlpha(int value) { alpha = value; }
    public int getAlpha() { return alpha; }
    public int getColor() { return color; }
    public void setStrokeWidth(float width) { strokeWidth = width; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setTextSize(float size) { textSize = size; }
    public float getTextSize() { return textSize; }
    public float getTextWidth(String value) { return value.length() * textSize * 0.6f; }
    public void setStyle(Style style) {}
    private PathEffect pathEffect;
    public void setPathEffect(PathEffect effect) { pathEffect = effect; }
    public PathEffect getPathEffect() { return pathEffect; }
}
