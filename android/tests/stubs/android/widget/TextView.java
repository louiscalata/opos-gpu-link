package android.widget;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import java.util.HashMap;
import java.util.Map;

public final class TextView {
    private CharSequence text = "";
    private int textColor, left, top, right, bottom;
    private Drawable background;
    private final Map<Integer, Object> tags = new HashMap<>();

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

    public Object getTag(int key) { return tags.get(key); }
    public void setTag(int key, Object value) {
        if (value == null) tags.remove(key);
        else tags.put(key, value);
    }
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
