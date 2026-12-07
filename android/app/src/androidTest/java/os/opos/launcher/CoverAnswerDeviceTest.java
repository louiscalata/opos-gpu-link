package os.opos.launcher;

import android.app.Dialog;
import android.graphics.Rect;
import android.os.Bundle;
import android.test.ActivityInstrumentationTestCase2;
import android.test.TouchUtils;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CoverAnswerDeviceTest extends ActivityInstrumentationTestCase2<MainActivity> {
    private static final int RESULT_IGNORED = -3;

    public CoverAnswerDeviceTest() {
        super(MainActivity.class);
    }

    public void testCoverFullAnswerKeepsOneSelectableTextView() throws Throwable {
        MainActivity activity = getActivity();
        if (!Boolean.TRUE.equals(field(activity, "coverMode"))
                || !FormFactorLayoutPolicy.flipLedgerCover((DeviceProfile.Kind) field(activity, "panel"))) {
            skip("Requires the Flip Ledger cover posture");
            return;
        }
        StringBuilder words = new StringBuilder();
        for (int i = 1; i <= 80; i++) words.append("Sentence ").append(i).append(" adds detail. ");
        String fullAnswer = words.toString().trim();
        showAnswer(activity, fullAnswer);
        View panel = (View) field(activity, "flipCoverPanel");
        assertNotNull(panel);
        assertTrue(panel.isShown() && panel.isEnabled() && panel.isClickable());
        assertTrue(panel.getGlobalVisibleRect(new Rect()));
        assertTrue(panel.getContentDescription().toString().contains("Sentence 1 adds detail"));
        assertNull(field(activity, "articleDialog"));
        TouchUtils.clickView(this, panel);
        getInstrumentation().waitForIdleSync();

        Dialog dialog = openDialog(activity);
        ViewGroup parts = expandedContent(activity);
        assertEquals(1, parts.getChildCount());
        TextView text = (TextView) parts.getChildAt(0);
        assertEquals(fullAnswer, text.getText().toString());
        showAnswer(activity, "Before\n\n```java\n  run();\n```\n\nAfter");
        assertEquals(1, parts.getChildCount());
        assertSame(text, parts.getChildAt(0));
        assertTrue(text.isTextSelectable());
        assertEquals("Before\n\n  run();\n\nAfter", text.getText().toString());
        activity.runOnUiThread(dialog::dismiss);
    }

    public void testInnerFullAnswerShowsCopyAboveEachCodeBlock() throws Throwable {
        MainActivity activity = getActivity();
        if (Boolean.TRUE.equals(field(activity, "coverMode"))) {
            skip("Requires a non-cover posture");
            return;
        }
        showAnswer(activity, "Before\n```\n  first();\n```\n```\nsecond();\n```\nAfter");
        Object pane = ((Map<?, ?>) field(activity, "paneViews")).get("phone");
        View card = (View) field(pane, "card");
        assertTrue(card.isShown() && card.isEnabled() && card.isClickable());
        runTestOnUiThread(() -> assertTrue(card.performClick()));
        getInstrumentation().waitForIdleSync();

        Dialog dialog = openDialog(activity);
        ViewGroup parts = expandedContent(activity);
        assertEquals(6, parts.getChildCount());
        String[] code = {"  first();", "second();"};
        for (int i = 0; i < code.length; i++) {
            Button copy = (Button) parts.getChildAt(1 + 2 * i);
            assertTrue(copy.isShown() && copy.getHeight() >= dp(activity, 48));
            assertEquals(activity.getString(R.string.code_copy), copy.getText().toString());
            assertEquals(activity.getString(R.string.code_copy_nth_description,
                    i + 1, code.length, code[i].trim()), copy.getContentDescription().toString());
            TextView body = (TextView) parts.getChildAt(2 + 2 * i);
            assertEquals(code[i], body.getText().toString());
            assertTrue(body.isTextSelectable());
        }
        activity.runOnUiThread(dialog::dismiss);
    }

    private void showAnswer(MainActivity activity, String text) throws Throwable {
        JSONObject answer = new JSONObject().put("id", "reader-test").put("state", "done")
                .put("question", "What changed?").put("text", text);
        JSONObject snapshot = new JSONObject()
                .put("phone", new JSONObject().put("ready", true).put("answer", answer))
                .put("gpu", new JSONObject());
        runTestOnUiThread(() -> {
            setField(activity, "visible", false);
            setField(activity, "reachable", true);
            ((Set<?>) field(activity, "latestRequestedPanes")).clear();
            setField(activity, "lastSubmittedQuestion", "");
            setField(activity, "displayPinned", true);
            @SuppressWarnings("unchecked")
            List<String> displayed = (List<String>) field(activity, "displayedPanes");
            displayed.clear();
            displayed.add("phone");
            call(activity, "showSnapshot", new Class<?>[]{JSONObject.class}, snapshot);
        });
        getInstrumentation().waitForIdleSync();
    }

    private void skip(String reason) {
        Bundle result = new Bundle();
        result.putString("class", getClass().getName());
        result.putString("test", getName());
        result.putString("stream", "\nSKIPPED " + getName() + " (" + reason + ")\n");
        getInstrumentation().sendStatus(RESULT_IGNORED, result);
        Log.w("CoverAnswerDeviceTest", result.getString("stream").trim());
    }

    private static Dialog openDialog(MainActivity activity) {
        Dialog dialog = (Dialog) field(activity, "articleDialog");
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private static ViewGroup expandedContent(MainActivity activity) {
        return (ViewGroup) ((ScrollView) field(activity, "expandedScroll")).getChildAt(0);
    }

    private static int dp(MainActivity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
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
