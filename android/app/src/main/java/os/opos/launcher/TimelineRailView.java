package os.opos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Date rail with a dedicated touch and accessibility target. */
final class TimelineRailView extends ViewGroup {
    interface OnJump {
        void onJump(int index);
    }

    private final Typography typography;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TimelineRail.Selection selection = new TimelineRail.Selection();
    private final RailTarget target;
    private final BroadcastReceiver timeZoneChanges = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateSelection();
        }
    };
    private int ink;
    private int paper;
    private int stroke;
    private float fingerY;
    private List<NotebookTimeline.Item> items = Collections.emptyList();
    private String bubble;
    private OnJump onJump;

    TimelineRailView(Context context, Typography typography, UiPalette palette) {
        super(context);
        this.typography = typography;
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        target = new RailTarget(context);
        addView(target, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        setItems(null);
        updatePalette(palette);
    }

    void updatePalette(UiPalette palette) {
        ink = UiPalette.argb(palette.ink());
        paper = UiPalette.argb(palette.paper());
        stroke = UiPalette.argb(palette.stroke());
        invalidateRail();
    }

    void setItems(List<NotebookTimeline.Item> items) {
        this.items = items == null ? Collections.emptyList() : new ArrayList<>(items);
        if (this.items.isEmpty()) stopDrag();
        selection.setCount(this.items.size());
        target.setVisibility(this.items.isEmpty() ? GONE : VISIBLE);
        updateSelection();
    }

    void setFirstVisible(int index) {
        int previous = selection.index();
        selection.setFirstVisible(index);
        if (selection.index() != previous) updateSelection();
    }

    void setOnJump(OnJump listener) {
        onJump = listener;
    }

    private void updateSelection() {
        Context context = getContext();
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        bubble = TimelineRail.bubbleText(items, selection.index(), ZoneId.systemDefault(),
                locale, context.getString(R.string.notes_rail_bubble),
                context.getString(R.string.notes_rail_notes),
                context.getString(R.string.notes_rail_chats),
                context.getString(R.string.notes_rail_not_measured));
        updateAccessibility();
        updateGestureExclusion();
        invalidateRail();
    }

    private void updateAccessibility() {
        Context context = getContext();
        if (Build.VERSION.SDK_INT >= 30) {
            target.setContentDescription(context.getString(R.string.notes_rail_description));
            if (!TextUtils.equals(bubble, target.getStateDescription())) {
                target.setStateDescription(bubble);
                return;
            }
        } else {
            String description = context.getString(R.string.notes_rail_accessibility,
                    context.getString(R.string.notes_rail_description), bubble);
            if (!TextUtils.equals(description, target.getContentDescription())) {
                target.setContentDescription(description);
                return;
            }
        }
        // Adjacent rows may have the same label but different available actions.
        if (target.isShown()) {
            target.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int hitWidth = (int) Math.ceil(dp(TimelineRail.MIN_HIT_DP));
        int width = resolveSize(hitWidth, widthSpec);
        int height = resolveSize(hitWidth, heightSpec);
        setMeasuredDimension(width, height);
        target.measure(MeasureSpec.makeMeasureSpec(Math.min(width, hitWidth), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        target.layout(getWidth() - target.getMeasuredWidth(), 0, getWidth(), getHeight());
        updateGestureExclusion();
    }

    private void updateGestureExclusion() {
        if (items.isEmpty() || !isEnabled() || !isShown() || target.getHeight() == 0) {
            target.setSystemGestureExclusionRects(Collections.emptyList());
            return;
        }
        // Android budgets 200 dp of vertical exclusion per edge. Keep the thumb in that region.
        int height = Math.min(target.getHeight(), (int) dp(200));
        int center = thumbTop() + thumbHeight() / 2;
        int top = Math.max(0, Math.min(center - height / 2, target.getHeight() - height));
        target.setSystemGestureExclusionRects(
                Collections.singletonList(new Rect(0, top, target.getWidth(), top + height)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (items.isEmpty()) return;
        float center = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? dp(8) : getWidth() - dp(8);
        paint.setColor(stroke);
        canvas.drawRect(center - dp(4) / 2, 0, center + dp(4) / 2, getHeight(), paint);
        int top = thumbTop();
        float radius = dp(4);
        paint.setColor(ink);
        canvas.drawRoundRect(center - radius, top, center + radius, top + thumbHeight(),
                radius, radius, paint);
    }

    private void invalidateRail() {
        invalidate();
        if (getParent() instanceof View) ((View) getParent()).invalidate();
    }

    void drawBubble(Canvas canvas, int viewportWidth) {
        if (getVisibility() != VISIBLE || !selection.dragging()) return;
        TypeConfig.Role role = typography.choice().subheader();
        textPaint.setTypeface(typography.face(role.face));
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                typography.labelSp(), getResources().getDisplayMetrics()));
        textPaint.setColor(paper);

        float padding = dp(8);
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int available = (int) (viewportWidth - getWidth() - 3 * padding);
        if (available <= 0) return;
        int width = Math.min(available, (int) Math.ceil(Layout.getDesiredWidth(bubble, textPaint)));
        StaticLayout label = StaticLayout.Builder.obtain(bubble, 0, bubble.length(), textPaint,
                Math.max(1, width)).build();
        float height = label.getHeight() + 2 * padding;
        float top = Math.max(0, Math.min(fingerY - height / 2, getHeight() - height));
        float left = rtl ? getRight() + padding : getLeft() - width - 3 * padding;
        float right = left + width + 2 * padding;
        paint.setColor(ink);
        canvas.drawRoundRect(left, top, right, top + height, dp(4), dp(4), paint);
        canvas.save();
        canvas.translate(left + padding, top + padding);
        label.draw(canvas);
        canvas.restore();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getContext().registerReceiver(timeZoneChanges, new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED));
        updateSelection();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopDrag();
        target.setSystemGestureExclusionRects(Collections.emptyList());
        getContext().unregisterReceiver(timeZoneChanges);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        updateSelection();
        requestLayout();
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        target.setEnabled(enabled);
        target.setFocusable(enabled);
        if (!enabled) stopDrag();
        updateGestureExclusion();
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible) stopDrag();
        updateGestureExclusion();
    }

    private void dispatchJump() {
        updateSelection();
        if (onJump != null) onJump.onJump(selection.index());
    }

    private boolean step(int direction) {
        if (!isEnabled() || !selection.step(direction)) return false;
        dispatchJump();
        return true;
    }

    private void stopDrag() {
        if (!selection.stopDrag()) return;
        requestDisallowInterceptTouchEvent(false);
        updateAccessibility();
        invalidateRail();
    }

    private int thumbTop() {
        return TimelineRail.thumbTop(selection.index(), getHeight(), thumbHeight(), items.size());
    }

    private int thumbHeight() {
        return Math.min(getHeight(), Math.round(dp(24)));
    }

    private float dp(int value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private final class RailTarget extends View {
        RailTarget(Context context) {
            super(context);
            setFocusable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!isEnabled() || !selection.startDrag(event.getPointerId(0))) return false;
                    requestDisallowInterceptTouchEvent(true);
                    moveDrag(event, 0, true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int pointer = event.findPointerIndex(selection.pointer());
                    if (pointer >= 0) moveDrag(event, pointer, false);
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (event.getPointerId(event.getActionIndex()) == selection.pointer()) stopDrag();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    stopDrag();
                    return true;
                default:
                    return true;
            }
        }

        private void moveDrag(MotionEvent event, int pointer, boolean starting) {
            fingerY = event.getY(pointer);
            boolean changed = selection.dragTo(fingerY, getHeight(), thumbHeight());
            if (changed || starting) dispatchJump();
            invalidateRail();
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setScrollable(isEnabled() && items.size() > 1);
            if (!isEnabled()) return;
            if (selection.canStep(1)) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if (selection.canStep(-1)) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }

        @Override
        public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return step(1);
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return step(-1);
            return super.performAccessibilityAction(action, arguments);
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent event) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && step(1)) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && step(-1)) return true;
            return super.onKeyDown(keyCode, event);
        }
    }
}
