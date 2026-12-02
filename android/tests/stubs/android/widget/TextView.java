package android.widget;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.Typeface;
import android.view.View;
import java.util.HashMap;
import java.util.Map;

public class TextView extends View {
    private CharSequence text = "";
    private int textColor, left, top, right, bottom;
    private Drawable background;
    private CharSequence contentDescription;
    private int minHeight, minWidth;
    private final Map<Integer, Object> tags = new HashMap<>();

    public TextView() { super(); }
    public TextView(android.content.Context context) { super(context); }

    public CharSequence getText() { return text; }
    public void setText(CharSequence text) { this.text = text; }
    private float textSize, letterSpacing;
    private boolean singleLine;
    private android.text.TextUtils.TruncateAt ellipsize;

    public void setTextSize(float size) { textSize = size; }
    public float getTextSize() { return textSize; }
    public void setEllipsize(android.text.TextUtils.TruncateAt where) { ellipsize = where; }
    public android.text.TextUtils.TruncateAt getEllipsize() { return ellipsize; }
    public int getMaxLines() { return singleLine ? 1 : Integer.MAX_VALUE; }
    @Override public int getBaseline() { return Math.round(textSize); }
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = Math.round(text.length() * textSize * (0.6f + letterSpacing));
        setMeasuredDimension(resolveSize(width, widthSpec),
                resolveSize(Math.round(textSize * 1.25f), heightSpec));
    }
    public Typeface getTypeface() { return null; }
    public void setLetterSpacing(float value) { letterSpacing = value; }
    public void setAllCaps(boolean value) {}
    public void setLineHeight(int value) {}
    public void setBreakStrategy(int strategy) {}
    public void setHyphenationFrequency(int frequency) {}
    public void setFontFeatureSettings(String settings) {}
    public void setLineSpacing(float add, float mult) {}
    public void setTypeface(Typeface typeface) {}
    public void setGravity(int gravity) {}
    public void setIncludeFontPadding(boolean include) {}
    public void setSingleLine(boolean singleLine) { this.singleLine = singleLine; }
    public void setMaxLines(int lines) {}
    public void setContentDescription(CharSequence description) { contentDescription = description; }
    public CharSequence getContentDescription() { return contentDescription; }
    public void setMinHeight(int height) { minHeight = height; }
    public int getMinHeight() { return minHeight; }
    public void setMinimumWidth(int width) { minWidth = width; }
    public int getMinimumWidth() { return minWidth; }
    public void setFocusable(boolean focusable) {}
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
