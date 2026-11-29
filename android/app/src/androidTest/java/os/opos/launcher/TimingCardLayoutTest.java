package os.opos.launcher;

import android.content.Intent;
import android.graphics.Rect;
import android.test.InstrumentationTestCase;
import android.text.Layout;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class TimingCardLayoutTest extends InstrumentationTestCase {
    public void testLiveDigitBoundary() throws InterruptedException {
        MainActivity activity = (MainActivity) getInstrumentation().startActivitySync(
                new Intent(getInstrumentation().getTargetContext(), MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            Map<TextView, Float> originalSizes = new IdentityHashMap<>();
            for (float fontScale : new float[]{1f, 1.5f}) {
                checkDigitBoundary(activity, fontScale, originalSizes);
            }
        } finally {
            onMain(activity::finish);
        }
    }

    private void checkDigitBoundary(MainActivity activity, float fontScale,
                                    Map<TextView, Float> originalSizes)
            throws InterruptedException {
        LinearLayout card = activity.timingCard;
        LinearLayout rows = activity.timingRows;
        TextView total = activity.timingCount;
        onMain(() -> check(card.getParent() != null && card.isAttachedToWindow(),
                "Timing card is not mounted"));
        float scale = fontScale / activity.getResources().getConfiguration().fontScale;
        onMain(() -> {
            activity.showTimingTestState(9_900L, false, "First streamed answer");
            scaleText(card, scale, originalSizes);
            total.requestRectangleOnScreen(new Rect(0, 0, total.getWidth(), total.getHeight()), true);
        });
        CountDownLatch settled = new CountDownLatch(1);
        onMain(() -> card.postDelayed(settled::countDown, LaneCardLayout.GROW_MS + 100));
        check(settled.await(5, TimeUnit.SECONDS), "Initial timing layout did not settle");
        awaitFrames(card, rows, total, "9.9 s", null, 1);
        AtomicReference<View> firstRow = new AtomicReference<>();
        onMain(() -> firstRow.set(rows.getChildAt(0)));
        onMain(() -> {
            activity.showTimingTestState(10_000L, true,
                    "First streamed answer continues across a line and grows the lane card");
            scaleText(card, scale, originalSizes);
            total.requestRectangleOnScreen(new Rect(0, 0, total.getWidth(), total.getHeight()), true);
        });
        awaitFrames(card, rows, total, "10.0 s", firstRow.get(), 4);
    }

    private void awaitFrames(LinearLayout card, LinearLayout rows, TextView total,
                             String expected, View oldRow, int frames) throws InterruptedException {
        CountDownLatch drawn = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        onMain(() -> {
            ViewTreeObserver observer = card.getViewTreeObserver();
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                private int remaining = frames;

                @Override
                public boolean onPreDraw() {
                    try {
                        assertLayout(card, rows, total, expected, oldRow);
                    } catch (Throwable error) {
                        failure.set(error);
                    }
                    if (--remaining == 0 || failure.get() != null) {
                        observer.removeOnPreDrawListener(this);
                        drawn.countDown();
                    } else {
                        card.postInvalidateOnAnimation();
                    }
                    return true;
                }
            });
            card.invalidate();
        });
        check(drawn.await(5, TimeUnit.SECONDS), "No frame drawn after timing refresh");
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private void onMain(Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        getInstrumentation().runOnMainSync(() -> {
            try {
                action.run();
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static void scaleText(View view, float factor, Map<TextView, Float> originalSizes) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            float original = originalSizes.computeIfAbsent(text, TextView::getTextSize);
            text.setTextSize(TypedValue.COMPLEX_UNIT_PX, original * factor);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                scaleText(group.getChildAt(i), factor, originalSizes);
            }
        }
    }

    private static void assertLayout(LinearLayout card, LinearLayout rows, TextView total,
                                     String expected, View oldRow) {
        check(expected.contentEquals(total.getText()), "Unexpected total");
        Layout text = total.getLayout();
        check(text != null && text.getLineCount() == 1
                        && text.getEllipsisCount(0) == 0
                        && text.getLineEnd(0) == expected.length()
                        && text.getLineLeft(0) >= 0
                        && text.getLineRight(0) <= total.getWidth()
                                - total.getCompoundPaddingLeft() - total.getCompoundPaddingRight()
                        && text.getHeight() <= total.getHeight()
                                - total.getCompoundPaddingTop() - total.getCompoundPaddingBottom(),
                "Total clipped: " + expected);
        int left = total.getCompoundPaddingLeft();
        int top = total.getTotalPaddingTop();
        Rect visible = new Rect();
        check(total.getLocalVisibleRect(visible)
                        && visible.contains(left + (int) Math.floor(text.getLineLeft(0)), top,
                                left + (int) Math.ceil(text.getLineRight(0)),
                                top + text.getHeight()),
                "Total is outside the visible area");
        check(total.getRight() <= card.getWidth()
                        && total.getBottom() <= rows.getTop()
                        && rows.getBottom() <= card.getHeight(),
                "Timing card has stale child bounds");
        check(rows.getChildAt(0) != oldRow, "Timing rows did not rebuild");
        int lineRows = 0;
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            if (row instanceof LinearLayout) lineRows++;
            if (row.getVisibility() == View.VISIBLE) {
                check(row.getHeight() > 0 && row.getBottom() <= rows.getHeight(),
                        "Timing row was not laid out");
            }
        }
        check(lineRows == (oldRow == null ? 1 : 2), "Unexpected timing rows");
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
