package os.opos.launcher;

public final class SavedDraftTest {
    public static void main(String[] args) {
        String title = "é".repeat(NotebookStore.MAX_TITLE_BYTES / 2);
        check(SavedDraft.fits(title, NotebookStore.MAX_TITLE_BYTES));
        check(!SavedDraft.fits(title + "x", NotebookStore.MAX_TITLE_BYTES));
        String body = "😀".repeat(NotebookStore.MAX_TEXT_BYTES / 4);
        check(SavedDraft.fits(body, NotebookStore.MAX_TEXT_BYTES));
        check(!SavedDraft.fits(body + "😀", NotebookStore.MAX_TEXT_BYTES));
        check(!SavedDraft.fits("x".repeat(4097), 4096));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
