package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What a person can do to a note, and the memory correction; each action returns new values. */
final class NoteActions {
    static final int MAX_QUESTION_BYTES = 4096;
    static final String SUMMARY_PROMPT = "Summarize these notes in a few short lines:";

    static final class Note {
        final String id, text;
        final List<String> tags, linkIds;

        Note(String id, String text, List<String> tags, List<String> linkIds) {
            if (id == null || !id.matches("[0-9]{1,19}")) {
                throw new IllegalArgumentException("Invalid note ID");
            }
            this.id = id;
            this.text = text == null ? "" : text;
            this.tags = Collections.unmodifiableList(new ArrayList<>(tags));
            this.linkIds = Collections.unmodifiableList(new ArrayList<>(linkIds));
        }
    }

    private NoteActions() {}

    static Note append(Note note, String addition) {
        return new Note(note.id, NotesDrop.append(note.text, addition), note.tags, note.linkIds);
    }

    /** Adding a tag the note already has, in any letter case, changes nothing. */
    static Note tag(Note note, String tag) {
        String clean = tag == null ? "" : tag.trim();
        if (clean.isEmpty()) return note;
        for (String existing : note.tags) {
            if (existing.equalsIgnoreCase(clean)) return note;
        }
        List<String> tags = new ArrayList<>(note.tags);
        tags.add(clean);
        return new Note(note.id, note.text, tags, note.linkIds);
    }

    /** Links two notes to each other; returns both, in the order given. */
    static List<Note> link(Note first, Note second) {
        if (first.id.equals(second.id)) return Arrays.asList(first, second);
        return Arrays.asList(withLink(first, second.id), withLink(second, first.id));
    }

    /** A note made from one saved answer, linked to the saved run it came from. */
    static Note saveChat(String noteId, String issueId, String model, String question,
                         String answer, String timestamp) {
        return new Note(noteId, NotesDrop.format(model, question, answer, timestamp),
                Collections.emptyList(), Collections.singletonList(issueId));
    }

    /**
     * The question to ask a model for a summary: whole notes, oldest first, as many as fit the
     * question limit. Empty when no note has text that fits.
     */
    static String summaryQuestion(List<Note> notes) {
        String question = SUMMARY_PROMPT;
        for (Note note : notes) {
            String text = note.text.trim();
            if (text.isEmpty()) continue;
            String next = question + "\n\n" + text;
            if (NotebookMemory.bytes(next) > MAX_QUESTION_BYTES) break;
            question = next;
        }
        return question.equals(SUMMARY_PROMPT) ? "" : question;
    }

    /** Replaces every copy of the old wording; when it is not there, the new wording is added. */
    static String correct(String memory, String wrong, String right) {
        String current = memory == null ? "" : memory;
        String replacement = right == null ? "" : right.trim();
        String old = wrong == null ? "" : wrong.trim();
        if (!old.isEmpty() && current.contains(old)) return current.replace(old, replacement);
        return NotesDrop.append(current, replacement);
    }

    private static Note withLink(Note note, String otherId) {
        if (note.linkIds.contains(otherId)) return note;
        List<String> links = new ArrayList<>(note.linkIds);
        links.add(otherId);
        return new Note(note.id, note.text, note.tags, links);
    }
}
