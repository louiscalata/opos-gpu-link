package os.opos.launcher;

import java.nio.charset.StandardCharsets;

final class SavedDraft {
    /**
     * Recovery limit for an open note, above the save limit so that text too long to save is not lost
     * with the process. Saved state is shared and capped at about 1 MB, at two bytes a character.
     */
    static final int MAX_NOTE_BYTES = 64_000;

    private SavedDraft() {}

    static boolean fits(CharSequence value, int maxBytes) {
        return value.length() <= maxBytes
                && value.toString().getBytes(StandardCharsets.UTF_8).length <= maxBytes;
    }
}
