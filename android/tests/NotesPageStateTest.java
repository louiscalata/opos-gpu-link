package os.opos.launcher;

public final class NotesPageStateTest {
    public static void main(String[] args) {
        if (NotesPageState.open() != NotesPageState.View.LIST) throw new AssertionError();
        if (NotesPageState.back(NotesPageState.View.EDITOR) != NotesPageState.View.LIST) {
            throw new AssertionError();
        }
        if (!NotesPageState.persist("x") || NotesPageState.persist("")) throw new AssertionError();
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
