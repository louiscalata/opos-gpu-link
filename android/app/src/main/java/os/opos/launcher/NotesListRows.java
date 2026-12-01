package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

/** Selects the notes that the list renderer should build rows for. */
final class NotesListRows {
    private NotesListRows() {}

    static List<NotebookStore.Note> visible(List<NotebookStore.Note> notes,
                                             NotebookStore.Note pendingDelete) {
        List<NotebookStore.Note> rows = new ArrayList<>();
        for (NotebookStore.Note note : notes) {
            if (pendingDelete == null || !pendingDelete.id.equals(note.id)) rows.add(note);
        }
        return rows;
    }
}
