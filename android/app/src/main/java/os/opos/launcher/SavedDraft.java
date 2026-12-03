package os.opos.launcher;

import java.nio.charset.StandardCharsets;

final class SavedDraft {
    private SavedDraft() {}

    static boolean fits(CharSequence value, int maxBytes) {
        return value.length() <= maxBytes
                && value.toString().getBytes(StandardCharsets.UTF_8).length <= maxBytes;
    }
}
