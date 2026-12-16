package android.graphics.drawable;

public class GradientDrawable extends Drawable {
    private int fillColor;
    private float cornerRadius;
    public void setColor(int color) { fillColor = color; }
    public int getFillColor() { return fillColor; }
    public void setCornerRadius(float radius) { cornerRadius = radius; }
    public float getCornerRadius() { return cornerRadius; }
    public void setStroke(int width, int color) {}
}
