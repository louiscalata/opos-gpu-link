package os.opos.launcher;

import java.util.List;

public final class NoteSaveQueueTest {
    public static void main(String[] args) {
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
        System.out.println("NoteSaveQueueTest: OK");
    }

    private static NotebookStore.Note note(String id, String body) {
        return new NotebookStore.Note(id, "1", 0, body, List.of(), List.of());
    }
}
