package android.widget;

import android.content.Context;
import android.view.ViewGroup;
import android.view.View;

public class LinearLayout extends ViewGroup {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;
    private int orientation = HORIZONTAL;
    public LinearLayout(Context context) { super(context); }
    public void setOrientation(int orientation) { this.orientation = orientation; }
    public int getOrientation() { return orientation; }
    public void setGravity(int gravity) {}

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int availableWidth = Math.max(0, View.MeasureSpec.getSize(widthSpec)
                - getPaddingLeft() - getPaddingRight());
        int usedWidth = 0;
        int usedHeight = 0;
        float totalWeight = 0;
        int horizontalMargins = 0;
        if (orientation == HORIZONTAL) {
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getLayoutParams() instanceof LayoutParams params) {
                    totalWeight += params.weight;
                    horizontalMargins += params.leftMargin;
                }
            }
        }
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            LayoutParams params = child.getLayoutParams() instanceof LayoutParams
                    ? (LayoutParams) child.getLayoutParams() : new LayoutParams(-2, -2);
            int margin = params.leftMargin;
            int childWidth = orientation == HORIZONTAL && params.weight > 0 && totalWeight > 0
                    ? Math.max(0, (int) ((availableWidth - horizontalMargins)
                            * params.weight / totalWeight))
                    : params.width >= 0 ? params.width : availableWidth - margin;
            int widthMode = params.width == -2 && orientation == HORIZONTAL
                    ? View.MeasureSpec.AT_MOST : View.MeasureSpec.EXACTLY;
            int heightMode = params.height >= 0 ? View.MeasureSpec.EXACTLY
                    : View.MeasureSpec.UNSPECIFIED;
            child.measure(View.MeasureSpec.makeMeasureSpec(Math.max(0, childWidth), widthMode),
                    View.MeasureSpec.makeMeasureSpec(Math.max(0, params.height), heightMode));
            if (orientation == HORIZONTAL) {
                usedWidth += child.getMeasuredWidth() + margin;
                usedHeight = Math.max(usedHeight, child.getMeasuredHeight() + params.topMargin
                        + params.bottomMargin);
            } else {
                usedWidth = Math.max(usedWidth, child.getMeasuredWidth() + margin);
                usedHeight += child.getMeasuredHeight() + params.topMargin + params.bottomMargin;
            }
        }
        setMeasuredDimension(View.resolveSize(usedWidth + getPaddingLeft() + getPaddingRight(), widthSpec),
                View.resolveSize(usedHeight + getPaddingTop() + getPaddingBottom(), heightSpec));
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
            position += (orientation == HORIZONTAL ? child.getMeasuredWidth() + params.leftMargin
                    : child.getMeasuredHeight() + params.topMargin + params.bottomMargin);
        }
    }
    public static class LayoutParams extends ViewGroup.LayoutParams {
        public final int width, height;
        public final float weight;
        public int leftMargin;
        public int topMargin, bottomMargin;
        private int marginStart;
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public LayoutParams(int width, int height) { this(width, height, 0); }
        public LayoutParams(int width, int height, float weight) {
            this.width = width;
            this.height = height;
            this.weight = weight;
        }
        public void setMarginStart(int margin) { marginStart = margin; }
        public int getMarginStart() { return marginStart; }
    }
}
