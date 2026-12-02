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
    private final android.graphics.Paint paint = new android.graphics.Paint(0);
    public void setTextSize(float size) { paint.setTextSize(size); }
    public android.graphics.Paint getPaint() { return paint; }
    public int getBreakStrategy() { return 0; }
    public int getHyphenationFrequency() { return 0; }
    public void setEllipsize(android.text.TextUtils.TruncateAt ellipsis) {}
    public Typeface getTypeface() { return null; }
    public void setLetterSpacing(float value) {}
    public void setAllCaps(boolean value) {}
    public void setLineHeight(int value) {}
    public void setBreakStrategy(int strategy) {}
    public void setHyphenationFrequency(int frequency) {}
    public void setFontFeatureSettings(String settings) {}
    public void setLineSpacing(float add, float mult) {}
    public void setTypeface(Typeface typeface) {}
    public void setGravity(int gravity) {}
    public void setIncludeFontPadding(boolean include) {}
    public void setSingleLine(boolean singleLine) {}
    public static final int AUTO_SIZE_TEXT_TYPE_NONE = 0;
    public void setAutoSizeTextTypeWithDefaults(int type) {}
    public void setAutoSizeTextTypeUniformWithConfiguration(int min, int max, int step, int unit) {}
    private int maxLines = Integer.MAX_VALUE;
    public int getMaxLines() { return maxLines; }
    public void setMaxLines(int lines) { maxLines = lines; }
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
