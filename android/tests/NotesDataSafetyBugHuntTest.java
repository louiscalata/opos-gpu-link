package os.opos.launcher;

/** Minimal behavior repros for the Notes data-safety hunt. */
public final class NotesDataSafetyBugHuntTest {
    public static void main(String[] args) {
        acceptRewriteMustNotOverwriteInterveningEdit();
        acceptRewriteMustStayOnRewrittenNote();
        acceptRewriteMustStayInRewrittenNotebook();
        RewritePreview.Saved preview = RewritePreview.Saved.restore("proposed", "SHORTEN", "STRUCTURED");
        check(preview != null && preview.mode() == RewriteRequest.Mode.SHORTEN
                && preview.shape() == RewriteRequest.Shape.STRUCTURED);
        check("original".equals(RewritePreview.resolvedText("original", preview.result(), false)));
        check(RewritePreview.Saved.restore(null, "TIDY", "PROSE") == null);
        check(RewritePreview.Saved.restore("proposed", "UNKNOWN", "PROSE") == null);
        check(RewritePreview.Saved.restore("é".repeat(10_001), "TIDY", "PROSE") == null);
    }

    private static void acceptRewriteMustNotOverwriteInterveningEdit() {
        String source = "original";
        String preview = "rewritten original";
        String edited = "new user edit";
        String[] saved = {edited};
        if (RewritePreview.canAccept("note-1", "book-1", source, 1,
                "note-1", "book-1", edited, 2)) {
            RewritePreview.apply(source, preview, true, value -> saved[0] = value);
        }
        check(edited.equals(saved[0]));
    }

    private static void acceptRewriteMustStayOnRewrittenNote() {
        check(!RewritePreview.canAccept("note-1", "book-1", "original", 1,
                "note-2", "book-1", "other note", 1));
    }

    private static void acceptRewriteMustStayInRewrittenNotebook() {
        check(!RewritePreview.canAccept("note-1", "book-1", "original", 1,
                "note-1", "book-2", "original", 1));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Notes data safety regression");
    }
}
