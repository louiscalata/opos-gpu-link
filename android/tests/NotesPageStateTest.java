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
        NotesPageState.InlineSelection selected = NotesPageState.selectNote(note);
        if (!"2".equals(selected.notebookId()) || !"3".equals(selected.noteId())
                || !"body".equals(selected.editorText())) {
            throw new AssertionError("Selecting a note must synchronize editor text with the target");
        }
        if (NotesPageState.shouldSaveInline(selected.notebookId(), note, selected.editorText())) {
            throw new AssertionError("Unmodified target text must not trigger an inline overwrite");
        }
        if (!NotesPageState.shouldSaveInline(selected.notebookId(), note, "edited body")
                || NotesPageState.shouldSaveInline("1", note, "edited body")
                || NotesPageState.shouldSaveInline("2", null, "edited body")
                || NotesPageState.shouldSaveInline("2", note, "")) {
            throw new AssertionError("Inline save guard mismatch");
        }
        NotebookStore.Note untitledEmpty = new NotebookStore.Note("4", "2", 0, "Title only", "",
                java.util.List.of(), java.util.List.of());
        NotesPageState.InlineSelection emptySelected = NotesPageState.selectNote(untitledEmpty);
        if (!"".equals(emptySelected.editorText())
                || NotesPageState.shouldSaveInline("2", untitledEmpty, emptySelected.editorText())) {
            throw new AssertionError("Empty-body note selection must clear editor text");
        }
        NotesPageState.InlineSelection cleared = NotesPageState.selectNote(null);
        if (!cleared.notebookId().isEmpty() || !cleared.noteId().isEmpty()
                || !cleared.editorText().isEmpty()) {
            throw new AssertionError("Null selection must clear inline state");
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
