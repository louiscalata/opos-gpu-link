package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class NoteActionsTest {
    public static void main(String[] args) throws Exception {
        NotebookStore.Note note = new NotebookStore.Note("1", "1", 1, "Title", "First line",
                List.of(), List.of());

        equal("First line\n\nSecond line", NoteActions.append(note, "Second line").text);
        equal("Title", NoteActions.append(note, "Second line").title);
        check(NoteActions.append(note, "  ") == note);
        appendAndRestore(note);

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
        String prefix = "x".repeat(NotebookStore.MAX_TEXT_BYTES - 5);
        NotebookStore.Note largeChat = NoteActions.saveChat("3", "1", "42", "", null,
                prefix + "😀😀", "");
        equal(prefix + "😀", largeChat.text);
        equal(NotebookStore.MAX_TEXT_BYTES - 1, NotebookMemory.bytes(largeChat.text));
        NotebookStore.Note exactChat = NoteActions.saveChat("3", "1", "42", "", "",
                "x" + prefix + "😀", "");
        equal(NotebookStore.MAX_TEXT_BYTES, NotebookMemory.bytes(exactChat.text));
        equal("", NoteActions.saveChat("3", "1", "42", null, null, null, null).text);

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

        String prompt = "Make a short list";
        String atLimit = "é".repeat(100) + "x".repeat(
                NoteActions.MAX_QUESTION_BYTES - NotebookMemory.bytes(prompt) - 202);
        equal(prompt + "\n\n" + atLimit, NoteActions.summaryQuestion(
                List.of(note("1", " "), note("2", atLimit), other), prompt));
        equal("", NoteActions.summaryQuestion(List.of(note("2", atLimit + "x"), other), prompt));
        equal("", NoteActions.summaryQuestion(List.of(note("1", " ")), prompt));

        refused(() -> note("note", "x"));
        moveAndTagLimits();
        System.out.println("NoteActionsTest: OK");
    }

    private static void moveAndTagLimits() throws Exception {
        check(!NoteActions.canMove(false, 3));
        check(!NoteActions.canMove(true, 1));
        check(!NoteActions.canMove(true, 0));
        check(NoteActions.canMove(true, 2));
        String ascii = "x".repeat(NotebookStore.MAX_TAG_BYTES);
        check(NoteActions.tagFits(ascii));
        check(!NoteActions.tagFits(ascii + "x"));
        check(!NoteActions.tagFits("é".repeat(33)));
        check(!NoteActions.tagFits("字".repeat(22)));
        NotebookStore.Note note = new NotebookStore.Note("1", "1", 1, "Title", "Body",
                List.of(), List.of());
        refused(() -> NoteActions.tag(note, ascii + "x"));
        check(note.tags.isEmpty());
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        int menu = source.indexOf("private void showNoteMenu()");
        int edit = source.indexOf("private void editNoteAction(");
        if (menu < 0 || edit < menu) throw new AssertionError("Missing note menu");
        String menuBody = source.substring(menu, edit);
        if (!menuBody.contains("NoteActions.canMove(savedNote, books == null ? 0 : books.size())")
                || !menuBody.contains("which -> which == 0 ? canMove : savedNote || which < 2 || which > 4")) {
            throw new AssertionError("Move must stay disabled until the note is stored and another notebook exists");
        }
        int link = source.indexOf("private void linkNotebookNote()", edit);
        String editor = source.substring(edit, link);
        if (!editor.contains("LengthFilter(NotebookStore.MAX_TEXT_BYTES)")
                || !editor.contains("NoteActions.tagFits(value)")
                || !editor.contains("R.string.notes_tag_too_long")
                || editor.contains("NotebookStore.MAX_TAG_BYTES")) {
            throw new AssertionError("The tag field must not shorten a paste before its length error");
        }
    }

    private static void appendAndRestore(NotebookStore.Note original) {
        Map<String, String> data = new HashMap<>();
        NotebookStore store = new NotebookStore(new HistoryStore.Store() {
            @Override public String get(String key) { return data.get(key); }

            @Override public void update(Map<String, String> writes, List<String> removals) {
                removals.forEach(data::remove);
                data.putAll(writes);
            }
        });
        store.upsert(new NotebookStore.Notebook("1", 1, "Notebook"));
        store.upsert(original);

        var draft = new NoteActions.EditDraft(NoteActions.Edit.APPEND, original.id, "  Addition  ");
        var restored = NoteActions.EditDraft.restore(draft.action().name(), draft.noteId(),
                draft.text(), original.id);
        equal(draft, restored);
        equal(original.text, store.notes("1").get(0).text);
        NotebookStore.Note editorUpdate = NoteActions.append(store.notes("1").get(0),
                "Edited title", "Unsaved editor body", restored.text());
        store.upsert(editorUpdate);
        NotebookStore.Note saved = store.notes("1").get(0);
        equal("Unsaved editor body\n\nAddition", editorUpdate.text);
        equal(editorUpdate.text, saved.text);
        equal("Edited title", saved.title);

        equal(null, NoteActions.append(null, "New title", "Unsaved note", restored.text()));
        refused(() -> NoteActions.append(saved, saved.title, "x".repeat(NotebookStore.MAX_TEXT_BYTES),
                restored.text()));
        equal(editorUpdate.text, store.notes("1").get(0).text);

        equal(new NoteActions.EditDraft(NoteActions.Edit.TAG, "1", "GPU "),
                NoteActions.EditDraft.restore("TAG", "1", "GPU ", "1"));
        equal(null, NoteActions.EditDraft.restore("TAG", "1", "GPU", "2"));
        equal(null, NoteActions.EditDraft.restore("LINK", "1", "", "1"));
        equal(null, NoteActions.EditDraft.restore("APPEND", "", "Addition", ""));
        equal(null, NoteActions.EditDraft.restore("APPEND", "1", null, "1"));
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
