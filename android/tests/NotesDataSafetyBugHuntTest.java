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
        check(RewritePreview.Saved.restore(null, "TIDY", "PROSE") == null);
        check(RewritePreview.Saved.restore("proposed", "UNKNOWN", "PROSE") == null);
        check(RewritePreview.Saved.restore("é".repeat(10_001), "TIDY", "PROSE") == null);
    }

    private static void acceptRewriteMustNotOverwriteInterveningEdit() {
        check(!RewritePreview.canAccept("note-1", "book-1", "original", 1,
                "note-1", "book-1", "new user edit", 2));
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
