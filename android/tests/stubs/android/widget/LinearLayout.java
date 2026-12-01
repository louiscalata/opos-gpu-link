package android.widget;

import android.content.Context;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

public class LinearLayout extends View {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;
    private final List<View> children = new ArrayList<>();
    public LinearLayout(Context context) { super(context); }
    public void setOrientation(int orientation) {}
    public void setGravity(int gravity) {}
    public void addView(View child, LayoutParams params) { children.add(child); }
    public void removeViewAt(int index) { children.remove(index); }
    public View getChildAt(int index) { return children.get(index); }
    public static class LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int WRAP_CONTENT = -2;
        public LayoutParams(int width, int height) {}
        public LayoutParams(int width, int height, float weight) {}
    }
}
