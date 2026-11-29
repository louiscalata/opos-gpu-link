package os.opos.launcher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Layout;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class TimingCardLayoutTest extends Instrumentation {
    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle state) {
        super.callActivityOnCreate(activity, state);
        if (activity instanceof MainActivity) write(activity, "polling", true);
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            MainActivity activity = (MainActivity) startActivitySync(
                    new Intent(getTargetContext(), MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try {
                checkDigitBoundary(activity);
            } finally {
                runOnMainSync(activity::finish);
            }
            result.putString("stream", "\nTimingCardLayoutTest: OK\n");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError failure) {
            result.putString("stream", "\n" + Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    @SuppressWarnings("unchecked")
    private void checkDigitBoundary(MainActivity activity) throws InterruptedException {
        check(activity.getResources().getConfiguration().fontScale == 1.5f, "Set font scale to 1.5");
        check(!(boolean) read(activity, "reduceMotionEnabled"), "Enable system animations");
        LinearLayout card = (LinearLayout) read(activity, "timingCard");
        LinearLayout rows = (LinearLayout) read(activity, "timingRows");
        TextView total = (TextView) read(activity, "timingCount");
        List<String> panes = (List<String>) read(activity, "paneOrder");
        Set<String> requested = (Set<String>) read(activity, "latestRequestedPanes");
        runOnMainSync(() -> {
            check(card.isAttachedToWindow(), "Use the inner display");
            invoke(activity, "applySmoothGrowth");
            write(activity, "snapshot", null);
            write(activity, "questionStartedAtMs", 1L);
            write(activity, "latestRequestAtElapsedMs", 0L);
            ((Map<?, ?>) read(activity, "latestRequestIds")).clear();
            requested.clear();
            requested.add("gpu");
            panes.clear();
            panes.add("gpu");
        });
        refreshAndCheck(activity, card, rows, total, 9_900L, "9.9 s", null);
        AtomicReference<View> firstRow = new AtomicReference<>();
        runOnMainSync(() -> {
            firstRow.set(rows.getChildAt(0));
            panes.add("phone");
        });
        refreshAndCheck(activity, card, rows, total, 10_000L, "10.0 s", firstRow.get());
    }

    private void refreshAndCheck(MainActivity activity, LinearLayout card, LinearLayout rows,
                                 TextView total, long elapsedMs, String expected, View oldRow)
            throws InterruptedException {
        CountDownLatch drawn = new CountDownLatch(1);
        AtomicReference<AssertionError> failure = new AtomicReference<>();
        runOnMainSync(() -> {
            write(activity, "overallElapsedMs", elapsedMs);
            invoke(activity, "updateSummary");
            ViewTreeObserver observer = card.getViewTreeObserver();
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                private int frames = 4;

                @Override
                public boolean onPreDraw() {
                    try {
                        if (oldRow == null && frames == 4) {
                            total.requestRectangleOnScreen(
                                    new Rect(0, 0, total.getWidth(), total.getHeight()), true);
                        }
                        assertLayout(card, rows, total, expected, oldRow);
                    } catch (AssertionError error) {
                        failure.set(error);
                    }
                    if (--frames == 0 || failure.get() != null) {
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
        if (failure.get() != null) throw failure.get();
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
        int visibleRows = 0;
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            if (row.getVisibility() != View.VISIBLE) continue;
            visibleRows++;
            check(row.getHeight() > 0 && row.getBottom() <= rows.getHeight(),
                    "Timing row was not laid out");
        }
        check(visibleRows == (oldRow == null ? 1 : 2), "Unexpected timing rows");
        check(card.getLayoutTransition() == null, "Timing card has a layout transition");
        for (ViewParent parent = card.getParent(); parent instanceof ViewGroup;
             parent = parent.getParent()) {
            check(((ViewGroup) parent).getLayoutTransition() == null,
                    "Timing card ancestor has a layout transition");
        }
    }

    private static Object read(Activity activity, String name) {
        try {
            return field(name).get(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void write(Activity activity, String name, Object value) {
        try {
            field(name).set(activity, value);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static Field field(String name) throws NoSuchFieldException {
        Field field = MainActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void invoke(Activity activity, String name) {
        try {
            Method method = MainActivity.class.getDeclaredMethod(name);
            method.setAccessible(true);
            method.invoke(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
