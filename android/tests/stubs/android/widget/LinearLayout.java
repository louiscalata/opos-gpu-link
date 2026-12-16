package android.widget;

import android.content.Context;
import android.view.ViewGroup;
import android.view.View;

public class LinearLayout extends ViewGroup {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;
    public LinearLayout(Context context) { super(context); }
    private int orientation = VERTICAL;
    public void setOrientation(int orientation) { this.orientation = orientation; }
    public int getOrientation() { return orientation; }
    public void setGravity(int gravity) {}
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = android.view.View.MeasureSpec.getSize(widthSpec);
        int innerWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        int height = getPaddingTop() + getPaddingBottom();
        int maxHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            android.view.View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int horizontalMargins = child.getLayoutParams() instanceof LayoutParams params
                    ? params.leftMargin + params.rightMargin : 0;
            child.measure(android.view.View.MeasureSpec.makeMeasureSpec(
                            Math.max(0, innerWidth - horizontalMargins),
                            android.view.View.MeasureSpec.AT_MOST),
                    android.view.View.MeasureSpec.makeMeasureSpec(0,
                            android.view.View.MeasureSpec.UNSPECIFIED));
            int margin = child.getLayoutParams() instanceof LayoutParams
                    ? ((LayoutParams) child.getLayoutParams()).topMargin : 0;
            if (orientation == VERTICAL) height += margin + child.getMeasuredHeight();
            else maxHeight = Math.max(maxHeight, margin + child.getMeasuredHeight());
        }
        if (orientation == HORIZONTAL) height += maxHeight;
        setMeasuredDimension(width, Math.max(getMinimumHeight(), height));
    }
    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int position = orientation == HORIZONTAL ? getPaddingLeft() : getPaddingTop();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            LayoutParams params = child.getLayoutParams() instanceof LayoutParams
                    ? (LayoutParams) child.getLayoutParams() : new LayoutParams(-2, -2);
            int x = orientation == HORIZONTAL ? position + params.leftMargin
                    : getPaddingLeft() + params.leftMargin;
            int y = orientation == HORIZONTAL ? getPaddingTop() + params.topMargin
                    : position + params.topMargin;
            child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
            position += orientation == HORIZONTAL
                    ? child.getMeasuredWidth() + params.leftMargin + params.rightMargin
                    : child.getMeasuredHeight() + params.topMargin + params.bottomMargin;
        }
    }
    public static class LayoutParams extends ViewGroup.MarginLayoutParams {
        public final int width;
        public final float weight;
        public int gravity;
        private int marginStart;
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public LayoutParams(int width, int height) { this(width, height, 0f); }
        public LayoutParams(int width, int height, float weight) {
            super(width, height);
            this.width = width;
            this.weight = weight;
        }
        public void setMarginStart(int margin) { marginStart = margin; }
        public int getMarginStart() { return marginStart; }
    }
}
