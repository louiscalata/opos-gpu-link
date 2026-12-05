package android.widget;

import android.content.Context;
import android.view.ViewGroup;

public class LinearLayout extends ViewGroup {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;
    private int orientation = HORIZONTAL;
    public LinearLayout(Context context) { super(context); }
    public void setOrientation(int orientation) { this.orientation = orientation; }
    public int getOrientation() { return orientation; }
    public void setGravity(int gravity) {}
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
