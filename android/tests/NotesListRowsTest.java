package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

public final class NotesListRowsTest {
    public static void main(String[] args) {
        List<NotebookStore.Note> notes = new ArrayList<>();
        for (int count = 0; count <= 12; count++) {
            equal(count, NotesListRows.visible(notes, null).size());
            notes.add(note(Integer.toString(100 + count)));
            equal(count + 1, NotesListRows.visible(notes, null).size());
        }
        equal(12, NotesListRows.visible(notes, notes.get(4)).size());
        System.out.println("NotesListRowsTest: OK");
    }

    private static NotebookStore.Note note(String id) {
        return new NotebookStore.Note(id, "1", 1L, "text",
                java.util.Collections.emptyList(), java.util.Collections.emptyList());
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
