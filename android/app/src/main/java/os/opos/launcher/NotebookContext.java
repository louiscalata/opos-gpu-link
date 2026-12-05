package os.opos.launcher;

import java.util.Collections;
import java.util.List;

/** Builds model text from a notebook's memory, corrections, and question. */
final class NotebookContext {
    static final int MAX_BYTES = 6000;
    private static final String QUESTION_HEADING = "\n\nQuestion:\n";

    static String forModel(String question, String memoryMarkdown,
                           List<NotebookCorrections.Entry> corrections) {
        String q = trimQuestion(question);
        String memory = NotebookCorrections.improve(
                memoryMarkdown, corrections == null ? Collections.emptyList() : corrections);
        int memoryBytes = MAX_BYTES - NotebookMemory.bytes(QUESTION_HEADING)
                - NotebookMemory.bytes(q) - NotebookMemory.bytes(NotebookMemory.HEADING);
        if (memory.trim().isEmpty() || memoryBytes < 64) return q;

        String contextBlock = NotebookMemory.contextBlock(NotebookMemory.fit(memory, memoryBytes));
        return contextBlock + QUESTION_HEADING + q;
    }

    static String forNotebook(NotebookMemory memory, NotebookCorrections corrections,
                              String notebookId, String question) {
        String memoryMarkdown;
        List<NotebookCorrections.Entry> entries;
        try {
            memoryMarkdown = memory.read(notebookId);
            entries = corrections.list(notebookId);
        } catch (IllegalArgumentException invalidId) {
            return trimQuestion(question);
        }
        return forModel(question, memoryMarkdown, entries);
    }

    private static String trimQuestion(String question) {
        return question == null ? "" : question.trim();
    }
}
