package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** What a person can do to a note, and the memory correction; each action returns new values. */
final class NoteActions {
    static final int MAX_QUESTION_BYTES = 4096;
    static final String SUMMARY_PROMPT = "Summarize these notes in a few short lines:";

    private NoteActions() {}

    enum Edit { APPEND, TAG }

    record EditDraft(Edit action, String noteId, String text) {
        static EditDraft restore(String action, String noteId, String text, String activeNoteId) {
            if (action == null || noteId == null || !noteId.matches("[0-9]{1,19}")
                    || !Objects.equals(noteId, activeNoteId) || text == null) return null;
            try {
                return new EditDraft(Edit.valueOf(action), noteId, text);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
    }

    static NotebookStore.Note append(NotebookStore.Note note, String addition) {
        return append(note, note.title, note.text, addition);
    }

    static NotebookStore.Note append(NotebookStore.Note note, String title, String body,
                                     String addition) {
        if (note == null || addition == null || addition.trim().isEmpty()) return note;
        return new NotebookStore.Note(note.id, note.notebookId, note.createdAtMs, title.trim(),
                NotesDrop.append(body, addition), note.tags, note.linkIds);
    }

    /** Move needs a stored note and a second notebook. Otherwise the action cannot run. */
    static boolean canMove(boolean stored, int notebookCount) {
        return stored && notebookCount >= 2;
    }

    /** A tag is stored only when its UTF-8 size fits. The field limit is characters, not bytes. */
    static boolean tagFits(String tag) {
        String clean = tag == null ? "" : tag.trim();
        return NotebookMemory.bytes(clean) <= NotebookStore.MAX_TAG_BYTES;
    }

    /** Adding a tag the note already has, in any letter case, changes nothing. */
    static NotebookStore.Note tag(NotebookStore.Note note, String tag) {
        String clean = tag == null ? "" : tag.trim();
        if (clean.isEmpty()) return note;
        for (String existing : note.tags) {
            if (existing.equalsIgnoreCase(clean)) return note;
        }
        List<String> tags = new ArrayList<>(note.tags);
        tags.add(clean);
        return copy(note, note.text, tags, note.linkIds);
    }

    /** Links two notes to each other; returns both, in the order given. */
    static List<NotebookStore.Note> link(NotebookStore.Note first, NotebookStore.Note second) {
        if (first.id.equals(second.id)) return Arrays.asList(first, second);
        return Arrays.asList(withLink(first, second.id), withLink(second, first.id));
    }

    /** A note made from one saved answer, linked to the saved run it came from. */
    static NotebookStore.Note saveChat(String noteId, String notebookId, String issueId,
                         String model, String question,
                         String answer, String timestamp) {
        return new NotebookStore.Note(noteId, notebookId, System.currentTimeMillis(),
                NotebookMemory.prefixWithinBytes(NotesDrop.format(model, question, answer, timestamp),
                        NotebookStore.MAX_TEXT_BYTES),
                Collections.emptyList(), Collections.singletonList(issueId));
    }

    /**
     * The question to ask a model for a summary: whole notes, oldest first, as many as fit the
     * question limit. Empty when no note has text that fits.
     */
    static String summaryQuestion(List<? extends NotebookStore.Note> notes) {
        return summaryQuestion(notes, SUMMARY_PROMPT);
    }

    static String summaryQuestion(List<? extends NotebookStore.Note> notes, String prompt) {
        String question = prompt;
        for (NotebookStore.Note note : notes) {
            String text = note.text.trim();
            if (text.isEmpty()) continue;
            String next = question + "\n\n" + text;
            if (NotebookMemory.bytes(next) > MAX_QUESTION_BYTES) break;
            question = next;
        }
        return question.equals(prompt) ? "" : question;
    }

    /** Replaces every copy of the old wording; when it is not there, the new wording is added. */
    static String correct(String memory, String wrong, String right) {
        String current = memory == null ? "" : memory;
        String replacement = right == null ? "" : right.trim();
        String old = wrong == null ? "" : wrong.trim();
        if (!old.isEmpty() && current.contains(old)) return current.replace(old, replacement);
        return NotesDrop.append(current, replacement);
    }

    private static NotebookStore.Note withLink(NotebookStore.Note note, String otherId) {
        if (note.linkIds.contains(otherId)) return note;
        List<String> links = new ArrayList<>(note.linkIds);
        links.add(otherId);
        return copy(note, note.text, note.tags, links);
    }

    private static NotebookStore.Note copy(NotebookStore.Note note, String text, List<String> tags,
                            List<String> links) {
        return new NotebookStore.Note(note.id, note.notebookId, note.createdAtMs, note.title, text, tags, links);
    }
}
