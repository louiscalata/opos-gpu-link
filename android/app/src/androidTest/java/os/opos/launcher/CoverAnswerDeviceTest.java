package os.opos.launcher;

import android.app.Dialog;
import android.test.ActivityInstrumentationTestCase2;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

public final class CoverAnswerDeviceTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public CoverAnswerDeviceTest() {
        super(MainActivity.class);
    }

    public void testCoverFullAnswerKeepsOneSelectableTextView() throws Throwable {
        MainActivity activity = getActivity();
        if (!Boolean.TRUE.equals(field(activity, "coverMode"))) {
            Log.w("CoverAnswerDeviceTest", "Skipped: fold the phone to run this on the cover");
            return;
        }
        Object pane = ((Map<?, ?>) field(activity, "paneViews")).get("phone");
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 80; i++) words.append("A plain sentence for the full answer. ");
        String fullAnswer = words.toString().trim();
        activity.runOnUiThread(() -> {
            setField(activity, "visible", false);
            setField(pane, "rawAnswer", fullAnswer);
            call(activity, "expandArticle", new Class<?>[]{String.class}, "phone");
        });
        getInstrumentation().waitForIdleSync();

        Dialog dialog = (Dialog) field(activity, "articleDialog");
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        ViewGroup parts = expandedContent(activity);
        TextView text = (TextView) parts.getChildAt(0);
        assertEquals(fullAnswer, text.getText().toString());
        activity.runOnUiThread(() -> {
            setField(pane, "rawAnswer", "Before\n\n```java\n  run();\n```\n\nAfter");
            call(activity, "updateExpanded", new Class<?>[]{pane.getClass()}, pane);
        });
        getInstrumentation().waitForIdleSync();
        assertEquals(1, parts.getChildCount());
        assertSame(text, parts.getChildAt(0));
        assertTrue(text.isTextSelectable());
        assertEquals("Before\n\n  run();\n\nAfter", text.getText().toString());
        activity.runOnUiThread(dialog::dismiss);
    }

    public void testInnerFullAnswerShowsCopyAboveEachCodeBlock() throws Throwable {
        MainActivity activity = getActivity();
        if (Boolean.TRUE.equals(field(activity, "coverMode"))) {
            Log.w("CoverAnswerDeviceTest", "Skipped: open the phone to run the inner reader test");
            return;
        }
        Object pane = ((Map<?, ?>) field(activity, "paneViews")).get("phone");
        activity.runOnUiThread(() -> {
            setField(activity, "visible", false);
            setField(pane, "rawAnswer", "Before\n```\n  first();\n```\n```\nsecond();\n```\nAfter");
            call(activity, "expandArticle", new Class<?>[]{String.class}, "phone");
        });
        getInstrumentation().waitForIdleSync();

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
        Dialog dialog = (Dialog) field(activity, "articleDialog");
        activity.runOnUiThread(dialog::dismiss);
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
