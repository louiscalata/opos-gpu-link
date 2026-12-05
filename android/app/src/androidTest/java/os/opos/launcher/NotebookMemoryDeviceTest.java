package os.opos.launcher;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.test.ActivityInstrumentationTestCase2;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

public final class NotebookMemoryDeviceTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public NotebookMemoryDeviceTest() {
        super(MainActivity.class);
    }

    public void testOpenDraftSurvivesRecreationForCancelAndSave() throws Throwable {
        MainActivity activity = getActivity();
        NotebookStore notebooks = (NotebookStore) field(activity, "notebookStore");
        NotebookMemory memory = (NotebookMemory) field(activity, "notebookMemory");
        long now = System.currentTimeMillis();
        String id = Long.toString(now);
        try {
            MainActivity initial = activity;
            runTestOnUiThread(() -> {
                notebooks.upsert(new NotebookStore.Notebook(id, now, "Memory recreation test"));
                memory.write(id, "Original");
                setField(initial, "activeNotebookId", id);
                setField(initial, "activeNoteId", "");
                openNotesPage(initial);
                LinearLayout tabs = (LinearLayout) field(initial, "notebookTabRow");
                tabs.getChildAt(NotebookTabs.Tab.MEMORY.ordinal()).performClick();
                enterDraft(initial, "Cancel this draft");
            });

            activity = recreate(activity);
            finishDraft(activity, id, "Cancel this draft", AlertDialog.BUTTON_NEGATIVE);
            assertEquals("Original", memory.read(id));

            MainActivity afterCancel = activity;
            runTestOnUiThread(() -> enterDraft(afterCancel, "Save this draft"));
            activity = recreate(activity);
            finishDraft(activity, id, "Save this draft", AlertDialog.BUTTON_POSITIVE);
            assertEquals("Save this draft", memory.read(id));
        } finally {
            MainActivity latest = activity;
            runTestOnUiThread(() -> {
                latest.finish();
                memory.write(id, "");
                notebooks.deleteNotebook(id);
            });
        }
    }

    private MainActivity recreate(MainActivity previous) {
        Instrumentation instrumentation = getInstrumentation();
        Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                MainActivity.class.getName(), null, false);
        try {
            instrumentation.runOnMainSync(previous::recreate);
            MainActivity recreated = (MainActivity) monitor.waitForActivityWithTimeout(10_000);
            assertNotNull(recreated);
            assertNotSame(previous, recreated);
            instrumentation.waitForIdleSync();
            return recreated;
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    private void finishDraft(MainActivity activity, String id, String draft, int button)
            throws Throwable {
        runTestOnUiThread(() -> {
            AlertDialog dialog = (AlertDialog) field(activity, "notebookMemoryDialog");
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            assertEquals(id, field(activity, "notebookMemoryEditorId"));
            EditText editor = (EditText) field(activity, "notebookMemoryEditor");
            assertEquals(draft, editor.getText().toString());
            dialog.getButton(button).performClick();
        });
        getInstrumentation().waitForIdleSync();
        assertNull(field(activity, "notebookMemoryDialog"));
    }

    private static void enterDraft(MainActivity activity, String draft) {
        LinearLayout rows = (LinearLayout) field(activity, "notebookList");
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            if (row instanceof Button edit
                    && activity.getString(R.string.notebook_edit_memory).contentEquals(edit.getText())) {
                assertTrue(edit.performClick());
                EditText editor = (EditText) field(activity, "notebookMemoryEditor");
                assertNotNull(editor);
                editor.setText(draft);
                return;
            }
        }
        fail("Edit memory button is missing");
    }

    private static void openNotesPage(MainActivity activity) {
        try {
            var method = MainActivity.class.getDeclaredMethod("openNotesPage");
            method.setAccessible(true);
            method.invoke(activity);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object field(MainActivity activity, String name) {
        try {
            var field = MainActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(activity);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void setField(MainActivity activity, String name, String value) {
        try {
            var field = MainActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(activity, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
