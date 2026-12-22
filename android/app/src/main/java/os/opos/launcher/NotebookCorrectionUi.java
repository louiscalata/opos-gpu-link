package os.opos.launcher;

import java.util.List;
import java.util.Locale;

final class NotebookCorrectionUi {
    enum SaveResult { SAVED, MISSING_RIGHT, SAME_WORDING, TOO_LONG, NOT_MEASURED }

    static List<NotebookCorrections.Entry> read(NotebookCorrections corrections, String notebookId) {
        return NotebookTabs.readOrUnknown(() -> corrections.measuredList(notebookId));
    }

    static boolean enabled(String memory, List<NotebookCorrections.Entry> entries) {
        return memory != null && entries != null;
    }

    static String rowLabel(NotebookCorrections.Entry entry, Locale locale,
                           String replacement, String addition) {
        return String.format(locale, entry.wrong.isEmpty() ? addition : replacement,
                entry.right, entry.count, entry.wrong);
    }

    record Draft(String notebookId, String wrong, String right) {
        Draft {
            wrong = singleLine(wrong);
            right = singleLine(right);
        }

        private static String singleLine(String wording) {
            return wording.replaceAll("\\R", " ");
        }

        static Draft restore(String notebookId, String wrong, String right) {
            if (notebookId == null || !notebookId.matches("[0-9]{1,19}")
                    || wrong == null || right == null) return null;
            return new Draft(notebookId, wrong, right);
        }

        SaveResult save(NotebookMemory memory, NotebookCorrections corrections, long now) {
            String cleanWrong = wrong.trim();
            String cleanRight = right.trim();
            if (cleanRight.isEmpty()) return SaveResult.MISSING_RIGHT;
            // record() would shorten wording past 256 UTF-8 bytes and still count it as saved.
            if (NotebookMemory.bytes(cleanWrong) > NotebookCorrections.MAX_TEXT_BYTES
                    || NotebookMemory.bytes(cleanRight) > NotebookCorrections.MAX_TEXT_BYTES) {
                return SaveResult.TOO_LONG;
            }
            String current = NotebookTabs.readOrUnknown(() -> memory.read(notebookId));
            if (current == null) return SaveResult.NOT_MEASURED;

            try {
                int count = corrections.record(notebookId, wrong, right, now);
                if (count == NotebookCorrections.UNREADABLE) return SaveResult.NOT_MEASURED;
                if (count == 0) return SaveResult.SAME_WORDING;
                if (count >= NotebookCorrections.PROMOTE_AT) {
                    List<NotebookCorrections.Entry> entries = corrections.measuredList(notebookId);
                    if (entries == null) return SaveResult.NOT_MEASURED;
                    String improved = NotebookCorrections.improve(current, entries);
                    if (!improved.equals(current)) memory.write(notebookId, improved);
                }
            } catch (RuntimeException storageFailure) {
                return SaveResult.NOT_MEASURED;
            }
            return SaveResult.SAVED;
        }
    }
}
