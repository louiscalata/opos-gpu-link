package android.view;

import android.content.Context;
import android.content.res.Resources;

public class View {
    public static final int IMPORTANT_FOR_ACCESSIBILITY_YES = 1;
    public static final int IMPORTANT_FOR_ACCESSIBILITY_NO = 2;
    public static final int ACCESSIBILITY_LIVE_REGION_POLITE = 1;
    private final Context context;
    private Resources resources;
    private CharSequence contentDescription;

    public View() { this(new Context()); }
    public View(Context context) { this.context = context == null ? new Context() : context; }
    public Context getContext() { return context; }
    public Resources getResources() { return resources == null ? context.getResources() : resources; }
    public void setResources(Resources resources) { this.resources = resources; }
    public void setImportantForAccessibility(int mode) {}
    public void setAccessibilityLiveRegion(int mode) {}
    public void setContentDescription(CharSequence value) { contentDescription = value; }
    public CharSequence getContentDescription() { return contentDescription; }
    public void setBackgroundColor(int color) {}
    public void setMinimumHeight(int height) {}
    public void setSelected(boolean selected) {}
    public void setOnClickListener(OnClickListener listener) {}
    public void setFocusable(boolean focusable) {}
    public void setClickable(boolean clickable) {}
    public void setPadding(int left, int top, int right, int bottom) {}
    public void invalidate() {}
    public interface OnClickListener { void onClick(View view); }
    protected void onDraw(android.graphics.Canvas canvas) {}
    public int getHeight() { return 0; }
    public int getWidth() { return 0; }
}
