package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/** One-time, lossless migration from the original Notes preference. */
final class NotebookMigration {
    static final String LEGACY_KEY = "local_newspaper_notes";
    static final String DEFAULT_NOTEBOOK_ID = "1";
    static final String DEFAULT_NOTEBOOK_TITLE = "Notebook";
    private static final String MIGRATED_KEY = "notebook_legacy_migrated_v1";

    private NotebookMigration() {}

    static boolean migrate(HistoryStore.Store preferences, NotebookStore notebooks, long nowMs) {
        if ("true".equals(preferences.get(MIGRATED_KEY))) return true;
        String legacy = preferences.get(LEGACY_KEY);
        if (legacy == null) legacy = "";
        if (legacy.getBytes(StandardCharsets.UTF_8).length > NotebookStore.MAX_TEXT_BYTES) {
            return false;
        }
        try {
            if (notebooks.notebooks().isEmpty()) {
                notebooks.upsert(new NotebookStore.Notebook(DEFAULT_NOTEBOOK_ID,
                        nowMs, DEFAULT_NOTEBOOK_TITLE));
            }
            if (!legacy.isEmpty()) {
                List<NotebookStore.Note> rows = notebooks.notes(DEFAULT_NOTEBOOK_ID);
                boolean present = false;
                for (NotebookStore.Note note : rows) {
                    if (note.text.equals(legacy)) present = true;
                }
                if (!present) {
                    String id = "1";
                    boolean occupied = true;
                    while (occupied) {
                        occupied = false;
                        for (NotebookStore.Note note : notebooks.notes(DEFAULT_NOTEBOOK_ID)) {
                            if (note.id.equals(id)) occupied = true;
                        }
                        if (!occupied) break;
                        id = Long.toString(Long.parseLong(id) + 1);
                    }
                    notebooks.upsert(new NotebookStore.Note(id, DEFAULT_NOTEBOOK_ID, nowMs,
                            legacy, Collections.emptyList(), Collections.emptyList()));
                }
                present = false;
                for (NotebookStore.Note note : notebooks.notes(DEFAULT_NOTEBOOK_ID)) {
                    if (note.text.equals(legacy)) present = true;
                }
                if (!present) return false;
            }
            preferences.update(Collections.singletonMap(MIGRATED_KEY, "true"),
                    Collections.singletonList(LEGACY_KEY));
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }
}
