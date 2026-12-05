package os.opos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Overlay the list at full width so the right-edge rail can draw its date to the left. */
final class TimelineRailView extends View {
    interface OnJump {
        void onJump(int index);
    }

    private final Typography typography;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final int hitWidth;
    private int ink;
    private int paper;
    private int stroke;
    private int count;
    private int firstVisible;
    private int activePointer = -1;
    private float fingerX;
    private float fingerY;
    private List<NotebookTimeline.Item> items = Collections.emptyList();
    private String bubble;
    private OnJump onJump;

    TimelineRailView(Context context, Typography typography, UiPalette palette) {
        super(context);
        this.typography = typography;
        hitWidth = (int) Math.ceil(dp(TimelineRail.MIN_HIT_DP));
        setMinimumWidth(hitWidth);
        setMinimumHeight(hitWidth);
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(context.getString(R.string.notes_rail_description));
        updatePalette(palette);
        updateSelection();
    }

    void updatePalette(UiPalette palette) {
        ink = UiPalette.argb(palette.ink());
        paper = UiPalette.argb(palette.paper());
        stroke = UiPalette.argb(palette.stroke());
        invalidate();
    }

    void setItems(List<NotebookTimeline.Item> items) {
        this.items = new ArrayList<>(items);
        setCount(items.size());
    }

    void setCount(int count) {
        this.count = Math.max(0, count);
        if (this.count == 0) stopDrag();
        setFirstVisible(firstVisible);
    }

    void setFirstVisible(int index) {
        firstVisible = TimelineRail.clampIndex(index, count);
        updateSelection();
    }

    void setOnJump(OnJump listener) {
        onJump = listener;
    }

    private void updateSelection() {
        Context context = getContext();
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        bubble = TimelineRail.bubbleText(count == 0 ? Collections.emptyList() : items, firstVisible,
                ZoneId.systemDefault(), locale, context.getString(R.string.notes_rail_bubble),
                context.getString(R.string.reader_notes_label),
                context.getString(R.string.notes_rail_chats),
                context.getString(R.string.notes_rail_not_measured));
        if (Build.VERSION.SDK_INT >= 30) setStateDescription(bubble);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (count == 0) return;
        float center = getWidth() - dp(8);
        paint.setColor(stroke);
        canvas.drawRect(center - dp(4) / 2, 0, center + dp(4) / 2, getHeight(), paint);
        int thumb = thumbHeight();
        int top = TimelineRail.thumbTop(firstVisible, getHeight(), thumb, count);
        float radius = dp(4);
        paint.setColor(ink);
        canvas.drawRoundRect(center - radius, top, center + radius, top + thumb,
                radius, radius, paint);
        if (activePointer != -1) drawBubble(canvas);
    }

    private void drawBubble(Canvas canvas) {
        TypeConfig.Role role = typography.choice().subheader();
        textPaint.setTypeface(typography.face(role.face));
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                typography.labelSp(), getResources().getDisplayMetrics()));
        textPaint.setColor(paper);

        float padding = dp(8);
        float right = Math.min(fingerX, getWidth() - hitWidth) - padding;
        float available = right - 2 * padding;
        if (available <= 0) return;
        String label = TextUtils.ellipsize(bubble, textPaint, available,
                TextUtils.TruncateAt.END).toString();
        Paint.FontMetrics metrics = textPaint.getFontMetrics();
        float height = metrics.descent - metrics.ascent + 2 * padding;
        float top = Math.max(0, Math.min(fingerY - height / 2, getHeight() - height));
        float left = right - textPaint.measureText(label) - 2 * padding;
        paint.setColor(ink);
        canvas.drawRoundRect(left, top, right, top + height, dp(4), dp(4), paint);
        canvas.drawText(label, left + padding, top + padding - metrics.ascent, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (!isEnabled() || count == 0 || event.getX() < getWidth() - hitWidth) return false;
            activePointer = event.getPointerId(0);
            ViewParent parent = getParent();
            if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
        }
        if (activePointer == -1) return false;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                int pointer = event.findPointerIndex(activePointer);
                if (pointer >= 0) {
                    fingerX = event.getX(pointer);
                    fingerY = event.getY(pointer);
                    jumpTo(TimelineRail.indexAt(fingerY, getHeight(), thumbHeight(), count));
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerId(event.getActionIndex()) == activePointer) stopDrag();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                stopDrag();
                break;
            default:
                break;
        }
        return true;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (Build.VERSION.SDK_INT < 30) {
            info.getExtras().putCharSequence(
                    "androidx.view.accessibility.AccessibilityNodeInfoCompat.STATE_DESCRIPTION_KEY",
                    bubble);
        }
        info.setScrollable(isEnabled() && count > 1);
        if (!isEnabled()) return;
        if (firstVisible < count - 1) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        if (firstVisible > 0) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (isEnabled() && action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                && firstVisible < count - 1) {
            jumpTo(firstVisible + 1);
            return true;
        }
        if (isEnabled() && action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                && firstVisible > 0) {
            jumpTo(firstVisible - 1);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    private void jumpTo(int index) {
        setFirstVisible(index);
        if (onJump != null) onJump.onJump(index);
    }

    private void stopDrag() {
        if (activePointer == -1) return;
        activePointer = -1;
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
        invalidate();
    }

    private int thumbHeight() {
        return Math.min(getHeight(), Math.round(dp(24)));
    }

    private float dp(int value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
