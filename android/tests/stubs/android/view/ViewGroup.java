package android.view;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;

public class ViewGroup extends View {
    public static class LayoutParams {
        public static final int MATCH_PARENT = -1, WRAP_CONTENT = -2;
        public int width, height;
        public LayoutParams() {}
        public LayoutParams(int width, int height) {
            this.width = width;
            this.height = height;
        }
    }
    public static class MarginLayoutParams extends LayoutParams {
        public int leftMargin, topMargin, rightMargin, bottomMargin;
        public MarginLayoutParams(int width, int height) { super(width, height); }
    }
    protected void dispatchDraw(android.graphics.Canvas canvas) {}
    private final List<View> children = new ArrayList<>();
    public ViewGroup(Context context) { super(context); }
    public void addView(View child) { addView(child, null); }
    public void addView(View child, Object params) { addView(child, children.size(), params); }
    public void removeViewAt(int index) { children.remove(index).setParent(null); }
    public void removeAllViews() { removeViews(0, children.size()); }
    public void removeViews(int start, int count) {
        for (int i = 0; i < count; i++) removeViewAt(start);
    }
    public void removeView(View child) {
        int index = children.indexOf(child);
        if (index >= 0) removeViewAt(index);
    }
    public View getChildAt(int index) { return children.get(index); }
    public int getChildCount() { return children.size(); }
    public int indexOfChild(View child) { return children.indexOf(child); }
    public void addView(View child, int index) {
        if (child.getParent() != null) {
            throw new IllegalStateException("The specified child already has a parent.");
        }
        children.add(index, child);
        child.setParent(this);
    }
    public void addView(View child, int index, Object params) {
        addView(child, index);
        if (params instanceof LayoutParams) child.setLayoutParams((LayoutParams) params);
    }
    public View findViewById(int id) {
        if (getId() == id) return this;
        for (View child : children) {
            if (child.getId() == id) return child;
            if (child instanceof ViewGroup) {
                View found = ((ViewGroup) child).findViewById(id);
                if (found != null) return found;
            }
        }
        return null;
    }
}
