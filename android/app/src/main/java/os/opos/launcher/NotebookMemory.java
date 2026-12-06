package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** Markdown memory kept per notebook, held to a byte budget, and the context block built from it. */
final class NotebookMemory {
    static final int MAX_BYTES = 4096;
    static final String HEADING = "Notebook memory:\n";
    private static final String PREFIX = "notebook_memory_v1_";

    private final HistoryStore.Store store;

    NotebookMemory(HistoryStore.Store store) { this.store = store; }

    String read(String notebookId) {
        String saved = store.get(key(notebookId));
        return saved == null ? "" : saved;
    }

    void write(String notebookId, String markdown) {
        String fitted = fit(markdown, MAX_BYTES);
        if (fitted.isEmpty()) {
            store.update(Collections.emptyMap(), Collections.singletonList(key(notebookId)));
        } else {
            store.update(Collections.singletonMap(key(notebookId), fitted), Collections.emptyList());
        }
    }

    /** The memory as the model receives it, heading included, within the budget; empty when there is none. */
    static String contextBlock(String markdown) {
        String body = fit(markdown, MAX_BYTES - bytes(HEADING));
        return body.isEmpty() ? "" : HEADING + body;
    }

    /** Drops the oldest lines first so the newest facts stay; a single line longer than the budget keeps its start. */
    static String fit(String markdown, int maxBytes) {
        String text = markdown == null ? "" : markdown.trim();
        while (bytes(text) > maxBytes) {
            int newline = text.indexOf('\n');
            if (newline < 0) return prefixWithinBytes(text, maxBytes).trim();
            text = text.substring(newline + 1).trim();
        }
        return text;
    }

    static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    static String prefixWithinBytes(String text, int maxBytes) {
        int end = 0;
        int used = 0;
        while (end < text.length()) {
            int next = text.offsetByCodePoints(end, 1);
            used += bytes(text.substring(end, next));
            if (used > maxBytes) break;
            end = next;
        }
        return text.substring(0, end);
    }

    private static String key(String notebookId) {
        if (notebookId == null || !notebookId.matches("[0-9]{1,19}")) {
            throw new IllegalArgumentException("Invalid notebook ID");
        }
        return PREFIX + notebookId;
    }
}
