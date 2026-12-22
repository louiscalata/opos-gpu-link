package os.opos.launcher;

import java.nio.charset.StandardCharsets;

/** Validates saved previews and checks that their source note is unchanged. */
final class RewritePreview {
    private RewritePreview() {}

    record Saved(String result, RewriteRequest.Mode mode, RewriteRequest.Shape shape) {
        static Saved restore(String result, String mode, String shape) {
            if (result == null || result.isEmpty() || result.length() > NotebookStore.MAX_TEXT_BYTES
                    || result.getBytes(StandardCharsets.UTF_8).length > NotebookStore.MAX_TEXT_BYTES
                    || mode == null || shape == null) return null;
            try {
                return new Saved(result, RewriteRequest.Mode.valueOf(mode), RewriteRequest.Shape.valueOf(shape));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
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
