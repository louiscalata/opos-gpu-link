package android.widget;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

public final class TextView {
    private CharSequence text = "";
    private int textColor, left, top, right, bottom;
    private Drawable background;
    private Object tag;

    public CharSequence getText() { return text; }
    public void setText(CharSequence text) { this.text = text; }
    public int getCurrentTextColor() { return textColor; }
    public void setTextColor(int color) { textColor = color; }
    public Drawable getBackground() { return background; }
    public void setBackground(Drawable drawable) { background = drawable; }

    public void setBackgroundColor(int color) {
        if (background instanceof ColorDrawable) {
            ((ColorDrawable) background).setColor(color);
        } else {
            setBackground(new ColorDrawable(color));
        }
    }

    public Object getTag(int key) { return tag; }
    public void setTag(int key, Object value) { tag = value; }
    public int getPaddingLeft() { return left; }
    public int getPaddingTop() { return top; }
    public int getPaddingRight() { return right; }
    public int getPaddingBottom() { return bottom; }

    public void setPadding(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }
}
