package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class NoteSaveQueueTest {
    public static void main(String[] args) throws Exception {
        NoteSaveQueue<NotebookStore.Note> queue = new NoteSaveQueue<>();
        queue.enqueue(note("1", "first edit"));
        queue.enqueue(note("1", "final edit"));
        NotebookStore.Note first = queue.take();
        queue.enqueue(note("2", "second note"));
        NotebookStore.Note second = queue.take();
        if (!first.id.equals("1") || !first.text.equals("final edit")
                || !second.id.equals("2") || !second.text.equals("second note")
                || queue.take() != null) {
            throw new AssertionError("Flushing and switching notes lost a pending edit");
        }
        String source = Files.readString(Path.of("app/src/main/java/os/opos/launcher/MainActivity.java"));
        int save = source.indexOf("private void saveActiveNote(String text, boolean immediate)");
        String body = source.substring(save, source.indexOf("private void updateNoteRow(", save));
        if (!body.contains("notes.setError(getString(R.string.notes_note_too_long))")
                || !body.contains("notes.setError(null)") || body.contains("error.setText(")) {
            throw new AssertionError("The too-long warning must sit on the note, not the polled status line");
        }
        System.out.println("NoteSaveQueueTest: OK");
    }

    private static NotebookStore.Note note(String id, String body) {
        return new NotebookStore.Note(id, "1", 0, body, List.of(), List.of());
    }
}
