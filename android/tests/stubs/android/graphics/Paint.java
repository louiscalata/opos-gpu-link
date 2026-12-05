package android.graphics;

public class Paint {
    private Typeface face;
    private float letterSpacing;

    public void setTypeface(Typeface face) { this.face = face; }
    public Typeface getTypeface() { return face; }
    public void setLetterSpacing(float spacing) { letterSpacing = spacing; }
    public float getLetterSpacing() { return letterSpacing; }
    public int getFontMetricsInt(Object metrics) { return Math.round(textSize * 1.25f); }

    public static final int ANTI_ALIAS_FLAG = 1;
    public enum Style { STROKE, FILL }
    public enum Cap { BUTT, ROUND, SQUARE }
    private Cap cap = Cap.BUTT;
    public Cap getStrokeCap() { return cap; }
    public void setStrokeCap(Cap value) { cap = value; }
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
    public float measureText(String value) { return getTextWidth(value); }
    public float getTextWidth(String value) { return value.length() * textSize * (0.6f + letterSpacing); }
    public void setStyle(Style style) {}
    private PathEffect pathEffect;
    public void setPathEffect(PathEffect effect) { pathEffect = effect; }
    public PathEffect getPathEffect() { return pathEffect; }
}
