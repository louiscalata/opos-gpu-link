package os.opos.launcher;

import java.util.function.Consumer;

/** Preview acceptance is the only operation that can produce replacement note text. */
final class RewritePreview {
    private RewritePreview() {}

    static String resolvedText(String original, String preview, boolean accepted) {
        return accepted && preview != null ? preview : original;
    }

    static String apply(String original, String preview, boolean accepted,
                         Consumer<String> writer) {
        String value = resolvedText(original, preview, accepted);
        if (accepted && preview != null) writer.accept(value);
        return value;
    }

    static boolean canAccept(String sourceNoteId, String sourceNotebookId, String source,
                             long sourceRevision, String currentNoteId,
                             String currentNotebookId, String currentText,
                             long currentRevision) {
        return sourceNoteId != null && sourceNotebookId != null
                && sourceNoteId.equals(currentNoteId)
                && sourceNotebookId.equals(currentNotebookId)
                && source.equals(currentText) && sourceRevision == currentRevision;
    }
}
