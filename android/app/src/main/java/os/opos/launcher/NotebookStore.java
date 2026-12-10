package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Bounded app-private notebooks and notes. Each record is a separate preference value. */
final class NotebookStore {
    static final int MAX_NOTEBOOKS = 50;
    static final int MAX_NOTES = 200;
    static final int MAX_TITLE_BYTES = 256;
    static final int MAX_TEXT_BYTES = 20_000;
    static final int MAX_TAGS = 16;
    static final int MAX_TAG_BYTES = 64;
    static final int MAX_LINKS = 32;
    static final int MAX_RECORD_BYTES = 32_000;
    private static final int VERSION = 1;
    private static final String NOTEBOOK_INDEX = "notebook_index_v1";
    private static final String NOTEBOOK_PREFIX = "notebook_v1_";
    private static final String NOTE_INDEX = "note_index_v1";
    private static final String NOTE_PREFIX = "note_v1_";
    private static final String PENDING_DELETE = "note_pending_delete_v1";
    private static final String ID = "[0-9]{1,19}";

    static final class Notebook {
        final String id, title;
        final long createdAtMs;

        Notebook(String id, long createdAtMs, String title) {
            this.id = validId(id);
            this.createdAtMs = createdAtMs;
            this.title = capped(title, MAX_TITLE_BYTES, "Title");
        }
    }

    static final class Note {
        final String id, notebookId, title, text;
        final long createdAtMs;
        final List<String> tags, linkIds;

        Note(String id, String notebookId, long createdAtMs, String text,
             List<String> tags, List<String> linkIds) {
            this(id, notebookId, createdAtMs, "", text, tags, linkIds);
        }

        Note(String id, String notebookId, long createdAtMs, String title, String text,
             List<String> tags, List<String> linkIds) {
            this.id = validId(id);
            this.notebookId = validId(notebookId);
            this.title = capped(title, MAX_TITLE_BYTES, "Title");
            this.createdAtMs = createdAtMs;
            this.text = capped(text, MAX_TEXT_BYTES, "Note");
            LinkedHashSet<String> tagSet = new LinkedHashSet<>();
            for (String tag : tags) {
                String trimmed = tag == null ? "" : tag.trim();
                if (!trimmed.isEmpty()) tagSet.add(capped(trimmed, MAX_TAG_BYTES, "Tag"));
            }
            if (tagSet.size() > MAX_TAGS) throw new IllegalArgumentException("Too many tags");
            this.tags = Collections.unmodifiableList(new ArrayList<>(tagSet));
            LinkedHashSet<String> linkSet = new LinkedHashSet<>();
            for (String link : linkIds) linkSet.add(validId(link));
            linkSet.remove(this.id);
            if (linkSet.size() > MAX_LINKS) throw new IllegalArgumentException("Too many links");
            this.linkIds = Collections.unmodifiableList(new ArrayList<>(linkSet));
        }
    }

    private final HistoryStore.Store store;

    NotebookStore(HistoryStore.Store store) { this.store = store; }

    enum TitleValidation { VALID, EMPTY, TOO_LONG, FULL }

    boolean hasNotebookId(String id) {
        return ids(NOTEBOOK_INDEX, MAX_NOTEBOOKS).contains(id);
    }

    TitleValidation validateNotebookTitle(String id, String title) {
        if (title.isEmpty()) return TitleValidation.EMPTY;
        if (title.getBytes(StandardCharsets.UTF_8).length > MAX_TITLE_BYTES) return TitleValidation.TOO_LONG;
        List<String> ids = ids(NOTEBOOK_INDEX, MAX_NOTEBOOKS);
        return !ids.contains(id) && ids.size() >= MAX_NOTEBOOKS ? TitleValidation.FULL : TitleValidation.VALID;
    }

    void upsert(Notebook notebook) {
        List<String> ids = ids(NOTEBOOK_INDEX, MAX_NOTEBOOKS);
        if (!ids.contains(notebook.id) && ids.size() >= MAX_NOTEBOOKS) {
            throw new IllegalArgumentException("Notebook limit reached");
        }
        write(NOTEBOOK_INDEX, NOTEBOOK_PREFIX, ids, notebook.id, encode(notebook));
    }

    void upsert(Note note) {
        upsertNotes(Collections.singletonList(note));
    }

    void upsertNotes(List<Note> notes) {
        List<String> ids = ids(NOTE_INDEX, MAX_NOTES);
        Map<String, String> writes = new HashMap<>();
        for (Note note : notes) {
            if (notebook(note.notebookId) == null) {
                throw new IllegalArgumentException("Unknown notebook");
            }
            if (!ids.remove(note.id) && ids.size() >= MAX_NOTES) {
                throw new IllegalArgumentException("Note limit reached");
            }
            ids.add(note.id);
            writes.put(NOTE_PREFIX + note.id, Base64.getEncoder().encodeToString(encode(note)));
        }
        writes.put(NOTE_INDEX, String.join("\n", ids));
        store.update(writes, Collections.emptyList());
    }

    /** Newest first. */
    List<Notebook> notebooks() {
        List<Notebook> result = new ArrayList<>();
        for (String id : ids(NOTEBOOK_INDEX, MAX_NOTEBOOKS)) {
            Notebook notebook = notebook(id);
            if (notebook != null) result.add(notebook);
        }
        result.sort((a, b) -> Long.compare(b.createdAtMs, a.createdAtMs));
        return result;
    }

    boolean hasNoteId(String id) {
        return ids(NOTE_INDEX, MAX_NOTES).contains(id) || store.get(NOTE_PREFIX + id) != null;
    }

    /** Newest first. */
    List<Note> notes(String notebookId) {
        List<Note> result = new ArrayList<>();
        for (String id : ids(NOTE_INDEX, MAX_NOTES)) {
            Note note = note(id);
            if (note != null && note.notebookId.equals(notebookId)) result.add(note);
        }
        result.sort((a, b) -> Long.compare(b.createdAtMs, a.createdAtMs));
        return result;
    }

    List<Note> measuredNotes(String notebookId) {
        if (!hasNotebookId(notebookId) || notebook(notebookId) == null) return null;
        return notes(notebookId);
    }

    /** All visible notes across notebooks in one pass, newest first. */
    List<Note> visibleNotes(String pendingDeleteId) {
        List<Note> result = new ArrayList<>();
        for (String id : ids(NOTE_INDEX, MAX_NOTES)) {
            if (pendingDeleteId != null && pendingDeleteId.equals(id)) continue;
            Note note = note(id);
            if (note != null) result.add(note);
        }
        result.sort((a, b) -> Long.compare(b.createdAtMs, a.createdAtMs));
        return result;
    }

    /** Removes the notebook and every note in it. */
    void deleteNotebook(String id) {
        List<String> notebookIds = ids(NOTEBOOK_INDEX, MAX_NOTEBOOKS);
        List<String> noteIds = ids(NOTE_INDEX, MAX_NOTES);
        List<String> removals = new ArrayList<>();
        for (Note note : notes(id)) {
            noteIds.remove(note.id);
            removals.add(NOTE_PREFIX + note.id);
        }
        notebookIds.remove(id);
        removals.add(NOTEBOOK_PREFIX + id);
        Map<String, String> writes = new HashMap<>();
        writes.put(NOTEBOOK_INDEX, String.join("\n", notebookIds));
        writes.put(NOTE_INDEX, String.join("\n", noteIds));
        store.update(writes, removals);
    }

    record PendingDelete(Note note, long expiresAtMs) {}

    void queueDelete(String id, long expiresAtMs) {
        store.update(Collections.singletonMap(PENDING_DELETE, validId(id) + ":" + expiresAtMs),
                Collections.emptyList());
    }

    PendingDelete pendingDelete(long nowMs) {
        String raw = store.get(PENDING_DELETE);
        if (raw == null) return null;
        String[] fields = raw.split(":", -1);
        if (fields.length == 2 && fields[0].matches(ID)) {
            try {
                long expiresAt = Long.parseLong(fields[1]);
                Note target = note(fields[0]);
                if (target != null) {
                    if (nowMs < expiresAt) return new PendingDelete(target, expiresAt);
                    deleteNote(target.id);
                    return null;
                }
            } catch (NumberFormatException invalid) {
                // Ignore a corrupt expiry.
            }
        }
        undoDelete();
        return null;
    }

    void undoDelete() {
        store.update(Collections.emptyMap(), Collections.singletonList(PENDING_DELETE));
    }

    void deleteNote(String id) {
        List<String> ids = ids(NOTE_INDEX, MAX_NOTES);
        ids.remove(id);
        Map<String, String> writes = new HashMap<>();
        writes.put(NOTE_INDEX, String.join("\n", ids));
        String pending = store.get(PENDING_DELETE);
        List<String> removals = new ArrayList<>();
        removals.add(NOTE_PREFIX + id);
        if (pending != null && pending.startsWith(id + ":")) removals.add(PENDING_DELETE);
        store.update(writes, removals);
    }

    /** Removes only the exact-empty placeholders written by the earlier Notes flow. */
    void deleteExactEmptyNotes() {
        List<String> removals = new ArrayList<>();
        for (String id : ids(NOTE_INDEX, MAX_NOTES)) {
            Note note = note(id);
            if (note != null && note.text.isEmpty() && note.title.isEmpty()) removals.add(id);
        }
        for (String id : removals) deleteNote(id);
    }

    private Notebook notebook(String id) {
        try {
            DataInputStream input = open(NOTEBOOK_PREFIX + id);
            if (input == null) return null;
            Notebook notebook = new Notebook(readString(input), input.readLong(),
                    readString(input));
            return finished(input) && id.equals(notebook.id) ? notebook : null;
        } catch (IllegalArgumentException | IOException ignored) {
            // A damaged local record reads as missing.
            return null;
        }
    }

    private Note note(String id) {
        try {
            DataInputStream input = open(NOTE_PREFIX + id);
            if (input == null) return null;
            String noteId = readString(input);
            String notebookId = readString(input);
            long createdAtMs = input.readLong();
            String text = readString(input);
            List<String> tags = readList(input, MAX_TAGS);
            List<String> links = readList(input, MAX_LINKS);
            String title = finished(input) ? "" : readString(input);
            Note note = new Note(noteId, notebookId, createdAtMs, title, text, tags, links);
            return finished(input) && id.equals(note.id) ? note : null;
        } catch (IllegalArgumentException | ClassCastException | IOException ignored) {
            // A damaged local record reads as missing.
            return null;
        }
    }

    private DataInputStream open(String key) throws IOException {
        String payload = store.get(key);
        if (payload == null || payload.length() > MAX_RECORD_BYTES) return null;
        DataInputStream input = new DataInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(payload)));
        if (input.readInt() != VERSION) throw new IOException("Unknown notebook version");
        return input;
    }

    private static boolean finished(DataInputStream input) throws IOException {
        return input.available() == 0;
    }

    private void write(String index, String prefix, List<String> ids, String id, byte[] bytes) {
        ids.remove(id);
        ids.add(id);
        Map<String, String> writes = new HashMap<>();
        writes.put(prefix + id, Base64.getEncoder().encodeToString(bytes));
        writes.put(index, String.join("\n", ids));
        store.update(writes, Collections.emptyList());
    }

    private List<String> ids(String index, int max) {
        String value = store.get(index);
        List<String> result = new ArrayList<>();
        if (value == null || value.isEmpty()) return result;
        for (String id : value.split("\n")) {
            if (result.size() >= max) break;
            if (!id.matches(ID) || result.contains(id)) continue;
            result.add(id);
        }
        return result;
    }

    private static byte[] encode(Notebook notebook) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(VERSION);
            writeString(output, notebook.id);
            output.writeLong(notebook.createdAtMs);
            writeString(output, notebook.title);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static byte[] encode(Note note) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(VERSION);
            writeString(output, note.id);
            writeString(output, note.notebookId);
            output.writeLong(note.createdAtMs);
            writeString(output, note.text);
            writeList(output, note.tags);
            writeList(output, note.linkIds);
            if (!note.title.isEmpty()) writeString(output, note.title);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static void writeList(DataOutputStream output, List<String> values) throws IOException {
        output.writeInt(values.size());
        for (String value : values) writeString(output, value);
    }

    private static List<String> readList(DataInputStream input, int max) throws IOException {
        int count = input.readInt();
        if (count < 0 || count > max) throw new IOException("Invalid notebook list size");
        List<String> values = new ArrayList<>();
        for (int i = 0; i < count; i++) values.add(readString(input));
        return values;
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > input.available()) {
            throw new IOException("Invalid notebook string length");
        }
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String validId(String id) {
        if (id == null || !id.matches(ID)) throw new IllegalArgumentException("Invalid ID");
        return id;
    }

    private static String capped(String value, int maxBytes, String name) {
        String text = value == null ? "" : value;
        if (text.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            throw new IllegalArgumentException(name + " is too long");
        }
        return text;
    }
}
