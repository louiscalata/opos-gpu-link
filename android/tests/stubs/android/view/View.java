package android.view;

import android.content.Context;
import android.content.res.Resources;

public class View implements ViewParent {
    public static final int NO_ID = -1;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_YES = 1;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_NO = 2;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS = 4;
    public static final int ACCESSIBILITY_LIVE_REGION_POLITE = 1;
    public static final int ACCESSIBILITY_LIVE_REGION_NONE = 0;
    public static final int VISIBLE = 0;
    public static final int INVISIBLE = 4;
    public static final int GONE = 8;
    private int visibility = VISIBLE;
    private int importantForAccessibility;
    private boolean filterTouchesWhenObscured;
    private OnClickListener clickListener;
    private boolean clickable, focusable, selected;
    private final Context context;
    private Resources resources;
    private CharSequence contentDescription;
    private int id;
    private ViewGroup parent;
    private ViewGroup.LayoutParams layoutParams;
    public ViewGroup.LayoutParams getLayoutParams() { return layoutParams; }
    public void setLayoutParams(ViewGroup.LayoutParams params) { layoutParams = params; }
    private int left, top, right, bottom, measuredWidth, measuredHeight;
    private int paddingLeft, paddingTop, paddingRight, paddingBottom, minimumHeight;
    public int getTop() { return top; }
    public int getLeft() { return left; }
    public int getRight() { return right; }
    public int getBottom() { return bottom; }
    public int getBaseline() { return -1; }
    public int getMeasuredWidth() { return measuredWidth; }
    public int getMeasuredHeight() { return measuredHeight; }
    public void measure(int widthSpec, int heightSpec) { onMeasure(widthSpec, heightSpec); }
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(resolveSize(0, widthSpec), resolveSize(minimumHeight, heightSpec));
    }
    protected void setMeasuredDimension(int width, int height) {
        measuredWidth = width;
        measuredHeight = height;
    }
    public void layout(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        onLayout(true, left, top, right, bottom);
    }
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {}
    public static int resolveSize(int desired, int spec) {
        return switch (MeasureSpec.getMode(spec)) {
            case MeasureSpec.EXACTLY -> MeasureSpec.getSize(spec);
            case MeasureSpec.AT_MOST -> Math.min(desired, MeasureSpec.getSize(spec));
            default -> desired;
        };
    }
    public static final class MeasureSpec {
        public static final int UNSPECIFIED = 0;
        public static final int EXACTLY = 1 << 30;
        public static final int AT_MOST = 2 << 30;
        public static int makeMeasureSpec(int size, int mode) { return size | mode; }
        public static int getMode(int spec) { return spec & (3 << 30); }
        public static int getSize(int spec) { return spec & ~(3 << 30); }
    }
    public static final int TEXT_ALIGNMENT_GRAVITY = 1, TEXT_ALIGNMENT_CENTER = 4;
    private int textAlignment = TEXT_ALIGNMENT_GRAVITY;
    private boolean enabled = true, heading;
    private final ViewTreeObserver observer = new ViewTreeObserver();
    private final java.util.Map<Integer, Object> tags = new java.util.HashMap<>();
    public Object getTag(int key) { return tags.get(key); }
    public void setTag(int key, Object value) { tags.put(key, value); }
    public ViewTreeObserver getViewTreeObserver() { return observer; }
    public int getTextAlignment() { return textAlignment; }
    public void setTextAlignment(int alignment) { textAlignment = alignment; }
    public boolean isAccessibilityHeading() { return heading; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public void setWillNotDraw(boolean value) {}
    protected int getSuggestedMinimumWidth() { return 0; }
    public int getPaddingTop() { return paddingTop; }
    public int getPaddingBottom() { return paddingBottom; }
    public int getPaddingRight() { return paddingRight; }
    protected void onAttachedToWindow() {}
    protected void onVisibilityChanged(View changedView, int visibility) {}
    protected void onWindowVisibilityChanged(int visibility) {}
    public int getWindowVisibility() { return VISIBLE; }
    public void cancelPendingInputEvents() {}
    private Runnable animationCallback;
    public boolean hasAnimationCallback() { return animationCallback != null; }
    public boolean removeCallbacks(Runnable action) {
        if (animationCallback == action) animationCallback = null;
        return true;
    }
    public int getPaddingLeft() { return paddingLeft; }

    private int layoutRequestCount;
    public void requestLayout() { layoutRequestCount++; }
    public int getLayoutRequestCount() { return layoutRequestCount; }
    public void requestApplyInsets() {}
    public interface OnApplyWindowInsetsListener {
        WindowInsets onApplyWindowInsets(View view, WindowInsets insets);
    }
    public void setOnApplyWindowInsetsListener(OnApplyWindowInsetsListener listener) {}

    public View() { this(new Context()); }
    public View(Context context) { this.context = context == null ? new Context() : context; }
    public Context getContext() { return context; }
    public Resources getResources() { return resources == null ? context.getResources() : resources; }
    public void setResources(Resources resources) { this.resources = resources; }
    public void setImportantForAccessibility(int mode) { importantForAccessibility = mode; }
    public int getImportantForAccessibility() { return importantForAccessibility; }
    public CharSequence getAccessibilityClassName() { return View.class.getName(); }
    public void setAccessibilityLiveRegion(int mode) {}
    public void setContentDescription(CharSequence value) { contentDescription = value; }
    public CharSequence getContentDescription() { return contentDescription; }
    public void setId(int id) { this.id = id; }
    public int getId() { return id; }
    public ViewParent getParent() { return parent; }
    void setParent(ViewGroup parent) { this.parent = parent; }
    private android.graphics.drawable.Drawable background;
    public void setBackground(android.graphics.drawable.Drawable drawable) { background = drawable; }
    public android.graphics.drawable.Drawable getBackground() { return background; }
    public void setBackgroundColor(int color) {}
    public void setMinimumHeight(int height) { minimumHeight = height; }
    public int getMinimumHeight() { return minimumHeight; }
    private float elevation, translationZ;
    private Object stateListAnimator = new Object();
    public void setElevation(float elevation) { this.elevation = elevation; }
    public float getElevation() { return elevation; }
    public void setTranslationZ(float translationZ) { this.translationZ = translationZ; }
    public float getTranslationZ() { return translationZ; }
    public void setStateListAnimator(Object animator) { stateListAnimator = animator; }
    public Object getStateListAnimator() { return stateListAnimator; }
    public void setSelected(boolean selected) { this.selected = selected; }
    public boolean isSelected() { return selected; }
    public void setAccessibilityDelegate(AccessibilityDelegate delegate) {}
    public void setMinHeight(int height) {}
    public void setAccessibilityHeading(boolean heading) { this.heading = heading; }
    public void setScreenReaderFocusable(boolean focusable) {}
    public boolean requestFocus() { return true; }
    public void post(Runnable action) { action.run(); }
    public void setAccessibilityPaneTitle(CharSequence title) {}
    public boolean performAccessibilityAction(int action, Object args) { return true; }
    public void setOnClickListener(OnClickListener listener) {
        clickListener = listener;
        clickable = listener != null;
    }
    public boolean performClick() {
        if (clickListener == null || !clickable) return false;
        clickListener.onClick(this);
        return true;
    }
    public void setVisibility(int visibility) { this.visibility = visibility; }
    public int getVisibility() { return visibility; }
    public void setFocusable(boolean focusable) { this.focusable = focusable; }
    public boolean isFocusable() { return focusable; }
    public void setFilterTouchesWhenObscured(boolean filter) { filterTouchesWhenObscured = filter; }
    public boolean getFilterTouchesWhenObscured() { return filterTouchesWhenObscured; }
    public void setClickable(boolean clickable) { this.clickable = clickable; }
    public boolean isClickable() { return clickable; }
    public void setPadding(int left, int top, int right, int bottom) {
        paddingLeft = left;
        paddingTop = top;
        paddingRight = right;
        paddingBottom = bottom;
    }
    public void invalidate() {}
    public void invalidate(int left, int top, int right, int bottom) {}
    public boolean isAttachedToWindow() { return true; }
    public boolean isShown() { return visibility == VISIBLE; }
    public boolean postOnAnimation(Runnable action) { animationCallback = action; return true; }
    protected void onDetachedFromWindow() {}
    public interface OnClickListener { void onClick(View view); }
    public static class AccessibilityDelegate {
        public void onInitializeAccessibilityNodeInfo(View host,
                android.view.accessibility.AccessibilityNodeInfo info) {}
    }
    protected void onDraw(android.graphics.Canvas canvas) {}
    public int getHeight() { return bottom - top; }
    public int getWidth() { return right - left; }
}
