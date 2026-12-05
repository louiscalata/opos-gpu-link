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
    private int minHeight, minimumWidth, minWidth;
    private boolean useBoundsForWidth;
    private final Map<Integer, Object> tags = new HashMap<>();

    public TextView() { super(); }
    public TextView(android.content.Context context) { super(context); }

    public CharSequence getText() { return text; }
    public void setText(CharSequence text) { this.text = text; }
    private final android.graphics.Paint paint = new android.graphics.Paint(0);
    public void setTextSize(float size) { paint.setTextSize(size * getResources().getDisplayMetrics().scaledDensity); }
    public android.graphics.Paint getPaint() { return paint; }
    public int getBreakStrategy() { return 0; }
    public int getHyphenationFrequency() { return 0; }
    private float letterSpacing;
    private Typeface typeface;
    private android.text.TextUtils.TruncateAt ellipsize;

    public float getTextSize() { return paint.getTextSize(); }
    public void setEllipsize(android.text.TextUtils.TruncateAt where) { ellipsize = where; }
    public android.text.TextUtils.TruncateAt getEllipsize() { return ellipsize; }
    @Override public int getBaseline() { return Math.round(getTextSize()); }
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float advance = paint.measureText(text.toString());
        // Model a descender with horizontal overhang without changing the advance.
        float overhang = useBoundsForWidth && text.toString().endsWith("g") ? 3f : 0f;
        int width = (int) Math.ceil(advance + overhang) + left + right;
        width = Math.max(width, Math.max(minWidth, minimumWidth));
        setMeasuredDimension(resolveSize(width, widthSpec),
                resolveSize(Math.round(getTextSize() * 1.25f), heightSpec));
    }
    public Typeface getTypeface() { return typeface; }
    public void setLetterSpacing(float value) { letterSpacing = value; paint.setLetterSpacing(value); }
    public float getLetterSpacing() { return letterSpacing; }
    private boolean allCaps;
    private int gravity, justification;
    private float spacingExtra, spacingMultiplier = 1f;

    public void setAllCaps(boolean value) { allCaps = value; }
    public boolean isAllCaps() { return allCaps; }
    public int getGravity() { return gravity; }
    public int getJustificationMode() { return justification; }
    public void setJustificationMode(int mode) { justification = mode; }
    public float getLineSpacingExtra() { return spacingExtra; }
    public float getLineSpacingMultiplier() { return spacingMultiplier; }
    public void setLineHeight(int value) {}
    public void setBreakStrategy(int strategy) {}
    public void setHyphenationFrequency(int frequency) {}
    public void setFontFeatureSettings(String settings) {}
    public void setLineSpacing(float add, float mult) { spacingExtra = add; spacingMultiplier = mult; }
    public void setTypeface(Typeface typeface) { this.typeface = typeface; }
    public void setGravity(int gravity) { this.gravity = gravity; }
    public void setIncludeFontPadding(boolean include) {}
    public void setSingleLine(boolean singleLine) { maxLines = singleLine ? 1 : Integer.MAX_VALUE; }
    public static final int AUTO_SIZE_TEXT_TYPE_NONE = 0;
    private int autoSizeTextType;
    public int getAutoSizeTextType() { return autoSizeTextType; }
    public void setAutoSizeTextTypeWithDefaults(int type) { autoSizeTextType = type; }
    public void setAutoSizeTextTypeUniformWithConfiguration(int min, int max, int step, int unit) {
        autoSizeTextType = 1;
    }
    private int maxLines = Integer.MAX_VALUE;
    public int getMaxLines() { return maxLines; }
    public void setMaxLines(int lines) { maxLines = lines; }
    public void setContentDescription(CharSequence description) { contentDescription = description; }
    public CharSequence getContentDescription() { return contentDescription; }
    public void setMinHeight(int height) { minHeight = height; }
    public int getMinHeight() { return minHeight; }
    public void setMinimumWidth(int width) { minimumWidth = width; }
    public int getMinimumWidth() { return minimumWidth; }
    public void setMinWidth(int width) { minWidth = width; }
    public void setUseBoundsForWidth(boolean value) { useBoundsForWidth = value; }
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
