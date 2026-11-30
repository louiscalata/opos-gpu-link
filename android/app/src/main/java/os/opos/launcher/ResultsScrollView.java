package os.opos.launcher;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/** Reports the actual change made by layout before any deferred scroll listener runs. */
public final class ResultsScrollView extends ScrollView {
    interface LayoutScroll { void changed(int oldY, int newY); }
    private LayoutScroll layoutScroll;

    public ResultsScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void onLayoutScroll(LayoutScroll listener) { layoutScroll = listener; }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int oldY = getScrollY();
        super.onLayout(changed, left, top, right, bottom);
        int newY = getScrollY();
        if (newY != oldY && layoutScroll != null) layoutScroll.changed(oldY, newY);
    }
}
