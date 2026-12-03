package os.opos.launcher;

public final class NotesPageStateTest {
    public static void main(String[] args) {
        if (NotesPageState.open() != NotesPageState.View.LIST) throw new AssertionError();
        if (NotesPageState.back(NotesPageState.View.EDITOR) != NotesPageState.View.LIST) {
            throw new AssertionError();
        }
        if (!NotesPageState.persist("x") || NotesPageState.persist("")) throw new AssertionError();
        if (NotesPageState.inlineIndex(true, 2) != 3
                || NotesPageState.inlineIndex(true, 0) != 1
                || NotesPageState.inlineIndex(true, -1) != -1
                || NotesPageState.inlineIndex(false, 2) != -1) {
            throw new AssertionError("Cover Notes should follow the scoreboard in the results");
        }
        NotebookStore.Note note = new NotebookStore.Note("3", "2", 0, "title", "body",
                java.util.List.of("tag"), java.util.List.of("4"));
        if (NotesPageState.canRestoreInline("1", note)
                || NotesPageState.canRestoreInline("2", null)
                || !NotesPageState.canRestoreInline("2", note)) {
            throw new AssertionError("Restore only the selected notebook's existing note");
        }
        NoteIdGenerator ids = new NoteIdGenerator();
        if (ids.next(100L).equals(ids.next(100L))) throw new AssertionError("duplicate ids");
        NoteUndoQueue<String> queue = new NoteUndoQueue<>();
        queue.enqueue("note");
        if (!"note".equals(queue.undo()) || queue.pending()) throw new AssertionError();
        if (RewritePanelState.result(true) != RewritePanelState.State.PREVIEW
                || RewritePanelState.result(false) != RewritePanelState.State.OPTIONS) {
            throw new AssertionError();
        }
        System.out.println("NotesPageStateTest: OK");
    }
}
