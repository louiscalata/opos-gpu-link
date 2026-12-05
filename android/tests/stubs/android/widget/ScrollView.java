package android.widget;

import android.content.Context;
import android.view.ViewGroup;

public class ScrollView extends LinearLayout {
    public ScrollView(Context context) { super(context); }
    public void setFillViewport(boolean fill) {}
    public static class LayoutParams extends ViewGroup.LayoutParams {
        public LayoutParams(int width, int height) { super(width, height); }
    }
}
