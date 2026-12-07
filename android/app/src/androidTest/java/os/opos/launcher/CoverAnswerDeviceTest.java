package os.opos.launcher;

import android.app.Dialog;
import android.test.ActivityInstrumentationTestCase2;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

public final class CoverAnswerDeviceTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public CoverAnswerDeviceTest() {
        super(MainActivity.class);
    }

    public void testShortAnswerRestAndFullAnswer() throws Throwable {
        MainActivity activity = getActivity();
        if (!Boolean.TRUE.equals(field(activity, "coverMode"))) {
            Log.w("CoverAnswerDeviceTest", "Skipped: fold the phone to run this on the cover");
            return;
        }
        ScrollView scroll = activity.findViewById(R.id.results_scroll);
        TextView question = activity.findViewById(R.id.question);
        List<?> shown = (List<?>) field(activity, "coverShown");
        assertFalse(shown.isEmpty());
        Object pane = ((Map<?, ?>) field(activity, "paneViews")).get(shown.get(0));
        TextView answer = (TextView) field(pane, "answer");
        TextView summary = (TextView) field(activity, "summaryHeading");
        View notes = (View) field(activity, "notesTab");
        View masthead = (View) field(activity, "mastheadBlock");

        activity.runOnUiThread(() -> {
            setField(activity, "visible", false);
            scroll.scrollTo(0, 0);
        });
        getInstrumentation().waitForIdleSync();
        assertTrue(masthead.isShown() && masthead.getHeight() > 0);

        activity.runOnUiThread(() -> {
            Object anchor = call(activity, "capturePageAnchor", new Class<?>[0]);
            call(activity, "setQuestionHeadline", new Class<?>[]{TextView.class, String.class},
                    question, activity.getString(R.string.you_asked, "What changed?"));
            question.setVisibility(View.VISIBLE);
            answer.setVisibility(View.VISIBLE);
            answer.setText("Short answer.");
            activity.findViewById(R.id.retry).setVisibility(View.GONE);
            call(activity, "restorePageAnchor", new Class<?>[]{anchor.getClass()}, anchor);
        });
        getInstrumentation().waitForIdleSync();

        int headlineTop = topInContent(question, scroll);
        int viewport = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
        assertTrue(scroll.getChildAt(0).getHeight() >= headlineTop + viewport);
        assertEquals(headlineTop, scroll.getScrollY());
        assertTrue(summary.getHeight() >= dp(activity, 48));
        assertTrue(summary.isShown() && summary.isClickable());
        assertTrue(notes.getHeight() >= dp(activity, 48));
        assertTrue(notes.isShown() && notes.isClickable());
        assertEquals(activity.getString(R.string.summary_open),
                summary.getContentDescription().toString());

        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 80; i++) words.append("A plain sentence for the full answer. ");
        String fullAnswer = words.toString().trim();
        activity.runOnUiThread(() -> {
            setField(pane, "rawAnswer", fullAnswer);
            answer.setText(fullAnswer);
        });
        getInstrumentation().waitForIdleSync();

        Layout layout = answer.getLayout();
        assertNotNull(layout);
        assertTrue(layout.getLineCount() >= 1);
        assertTrue(answer.getMaxLines() < Integer.MAX_VALUE);
        assertEquals(TextUtils.TruncateAt.END, answer.getEllipsize());
        assertFalse(answer.isTextSelectable());
        assertTrue(answer.isClickable());
        assertTrue(layout.getEllipsisCount(layout.getLineCount() - 1) > 0);
        LinearLayout answers = activity.findViewById(R.id.answers);
        int answerTop = topInContent(answer, scroll);
        int belowAnswer = topInContent(answers, scroll) + answers.getHeight()
                - answerTop - answer.getHeight();
        int room = CoverScreenPolicy.answerRoom(viewport, headlineTop, answerTop,
                belowAnswer, answer.getCompoundPaddingTop() + answer.getCompoundPaddingBottom());
        CharSequence rendered = answer.getText();
        int width = Math.max(1, answer.getWidth()
                - answer.getPaddingLeft() - answer.getPaddingRight());
        StaticLayout full = StaticLayout.Builder.obtain(rendered, 0, rendered.length(),
                        answer.getPaint(), width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(answer.getIncludeFontPadding())
                .setLineSpacing(answer.getLineSpacingExtra(), answer.getLineSpacingMultiplier())
                .setUseLineSpacingFromFallbacks(answer.isFallbackLineSpacing())
                .setBreakStrategy(answer.getBreakStrategy())
                .setHyphenationFrequency(answer.getHyphenationFrequency())
                .build();
        int lastFull = full.getLineCount() - 1;
        int expectedLines = CoverScreenPolicy.answerLines(room, full.getLineCount(),
                line -> full.getLineBottom(line)
                        + (line < lastFull ? full.getBottomPadding() : 0));
        assertEquals(expectedLines, answer.getMaxLines());
        int[] answerOnScreen = new int[2];
        int[] dockOnScreen = new int[2];
        answer.getLocationOnScreen(answerOnScreen);
        ((View) field(activity, "bottomDock")).getLocationOnScreen(dockOnScreen);
        int lastLineBottom = answerOnScreen[1] + answer.getCompoundPaddingTop()
                + layout.getLineBottom(layout.getLineCount() - 1);
        assertTrue(lastLineBottom <= dockOnScreen[1]);

        activity.runOnUiThread(answer::performClick);
        getInstrumentation().waitForIdleSync();
        Dialog dialog = (Dialog) field(activity, "articleDialog");
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        assertEquals(fullAnswer, ((TextView) ((ViewGroup) ((AnswerBlocksView)
                field(activity, "expandedBlocks")).view()).getChildAt(0)).getText().toString());
        activity.runOnUiThread(dialog::dismiss);
        getInstrumentation().waitForIdleSync();
        activity.runOnUiThread(summary::performClick);
        getInstrumentation().waitForIdleSync();
        Dialog summaryDialog = (Dialog) field(activity, "summaryDialog");
        assertNotNull(summaryDialog);
        assertTrue(summaryDialog.isShowing());
        activity.runOnUiThread(summaryDialog::dismiss);
    }

    private static int dp(MainActivity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static int topInContent(View view, ScrollView scroll) {
        int top = 0;
        for (View child = view; child != scroll; child = (View) child.getParent()) {
            top += child.getTop();
        }
        return top;
    }

    private static Object field(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void setField(Object owner, String name, Object value) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object call(Object owner, String name, Class<?>[] parameters, Object... values) {
        try {
            Method method = owner.getClass().getDeclaredMethod(name, parameters);
            method.setAccessible(true);
            return method.invoke(owner, values);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
