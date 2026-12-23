package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class SavedDraftTest {
    public static void main(String[] args) throws Exception {
        String title = "é".repeat(NotebookStore.MAX_TITLE_BYTES / 2);
        check(SavedDraft.fits(title, NotebookStore.MAX_TITLE_BYTES));
        check(!SavedDraft.fits(title + "x", NotebookStore.MAX_TITLE_BYTES));
        String body = "😀".repeat(NotebookStore.MAX_TEXT_BYTES / 4);
        check(SavedDraft.fits(body, NotebookStore.MAX_TEXT_BYTES));
        check(!SavedDraft.fits(body + "😀", NotebookStore.MAX_TEXT_BYTES));
        check(!SavedDraft.fits("x".repeat(4097), 4096));
        String unsaved = "x".repeat(NotebookStore.MAX_TEXT_BYTES + 1);
        check(SavedDraft.fits(unsaved, SavedDraft.MAX_NOTE_BYTES));
        check(!SavedDraft.fits("x".repeat(SavedDraft.MAX_NOTE_BYTES + 1), SavedDraft.MAX_NOTE_BYTES));
        String source = Files.readString(Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        int save = source.indexOf("protected void onSaveInstanceState(Bundle state)");
        int keep = source.indexOf("saveNoteDraftState(state);", save);
        check(save >= 0 && keep >= 0);
        String guard = source.substring(source.lastIndexOf("if (notesPageEditor", keep), keep);
        check(guard.contains("SavedDraft.fits(notes.getText(), SavedDraft.MAX_NOTE_BYTES)"));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
