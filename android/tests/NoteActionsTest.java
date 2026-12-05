package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class NoteActionsTest {
    public static void main(String[] args) {
        NotebookStore.Note note = new NotebookStore.Note("1", "1", 1, "Title", "First line",
                List.of(), List.of());

        equal("First line\n\nSecond line", NoteActions.append(note, "Second line").text);
        equal("Title", NoteActions.append(note, "Second line").title);
        check(NoteActions.append(note, "  ") == note);

        NotebookStore.Note tagged = NoteActions.tag(note, " GPU ");
        equal(Collections.singletonList("GPU"), tagged.tags);
        equal("Title", tagged.title);
        check(NoteActions.tag(tagged, "GPU") == tagged);
        check(NoteActions.tag(tagged, "gpu") == tagged);
        check(NoteActions.tag(tagged, "  ") == tagged);
        equal(Arrays.asList("GPU", "travel"), NoteActions.tag(tagged, "travel").tags);
        check(note.tags.isEmpty());

        NotebookStore.Note other = note("2", "Other");
        List<NotebookStore.Note> linked = NoteActions.link(note, other);
        equal(Collections.singletonList("2"), linked.get(0).linkIds);
        equal("Title", linked.get(0).title);
        equal(Collections.singletonList("1"), linked.get(1).linkIds);
        List<NotebookStore.Note> again = NoteActions.link(linked.get(0), linked.get(1));
        equal(Collections.singletonList("2"), again.get(0).linkIds);
        equal(Collections.singletonList("1"), again.get(1).linkIds);
        List<NotebookStore.Note> self = NoteActions.link(note, note);
        check(self.get(0).linkIds.isEmpty());

        NotebookStore.Note chat = NoteActions.saveChat("3", "1", "42", "Qwen2.5 1.5B",
                "Why do GPUs help with AI?", "A graphics processor.", "Wednesday, November 25, 2026, 6:40 PM");
        equal(NotesDrop.format("Qwen2.5 1.5B", "Why do GPUs help with AI?",
                "A graphics processor.", "Wednesday, November 25, 2026, 6:40 PM"), chat.text);
        equal(Collections.singletonList("42"), chat.linkIds);
        check(chat.tags.isEmpty());

        String memory = "- Lives in Lisbon\n- Uses a Mac";
        equal("- Lives in Porto\n- Uses a Mac", NoteActions.correct(memory, "Lives in Lisbon", "Lives in Porto"));
        equal("- Lives in Porto\n- Lives in Porto", NoteActions.correct(
                "- Lives in Lisbon\n- Lives in Lisbon", "Lives in Lisbon", "Lives in Porto"));
        equal(memory + "\n\nPrefers metric", NoteActions.correct(memory, "Prefers imperial", "Prefers metric"));
        equal(memory + "\n\nPrefers metric", NoteActions.correct(memory, null, "Prefers metric"));
        equal("Prefers metric", NoteActions.correct(null, "", "Prefers metric"));

        equal("", NoteActions.summaryQuestion(Collections.emptyList()));
        equal("", NoteActions.summaryQuestion(Collections.singletonList(note("4", "  "))));
        equal(NoteActions.SUMMARY_PROMPT + "\n\nFirst line\n\nOther",
                NoteActions.summaryQuestion(Arrays.asList(note, note("5", " "), other)));
        List<NotebookStore.Note> many = new ArrayList<>();
        for (int i = 0; i < 10; i++) many.add(note(String.valueOf(10 + i), "n" + i + " " + "x".repeat(600)));
        String question = NoteActions.summaryQuestion(many);
        check(NotebookMemory.bytes(question) <= NoteActions.MAX_QUESTION_BYTES);
        check(question.contains("n5 "));
        check(!question.contains("n6 "));
        check(question.endsWith("x"));

        refused(() -> note("note", "x"));
        System.out.println("NoteActionsTest: OK");
    }

    private static NotebookStore.Note note(String id, String text) {
        return new NotebookStore.Note(id, "1", Long.parseLong(id), text,
                Collections.emptyList(), Collections.emptyList());
    }

    private static void refused(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("expected a refusal");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
