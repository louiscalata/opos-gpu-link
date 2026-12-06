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
        String modelQuestion = normalizeModelText(q);
        String memory = normalizeModelText(NotebookCorrections.improve(
                memoryMarkdown, corrections == null ? Collections.emptyList() : corrections));
        int memoryBytes = MAX_BYTES - NotebookMemory.bytes(QUESTION_HEADING)
                - NotebookMemory.bytes(modelQuestion) - NotebookMemory.bytes(NotebookMemory.HEADING);
        if (memory.trim().isEmpty() || memoryBytes < 64) return q;

        String contextBlock = NotebookMemory.contextBlock(NotebookMemory.fit(memory, memoryBytes));
        return contextBlock + QUESTION_HEADING + modelQuestion;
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

    private static String normalizeModelText(String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); ) {
            int cp = normalized.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n' || cp == '\t' || (!Character.isISOControl(cp)
                    && (cp < Character.MIN_SURROGATE || cp > Character.MAX_SURROGATE))) {
                out.appendCodePoint(cp);
            }
        }
        return out.toString();
    }
}
