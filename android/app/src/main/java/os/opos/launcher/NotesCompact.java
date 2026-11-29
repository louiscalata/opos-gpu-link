package os.opos.launcher;

/** The NOTES card collapses to its content: one short line when empty, grows as you type. */
final class NotesCompact {
    /** One writing line (16 sp at 1.6 leading plus padding) so the empty card stays tappable. */
    static final int EDITOR_MIN_DP = 40;
    static final String EMPTY_HINT = "Tap to add a note";

    private NotesCompact() {}

    static boolean empty(CharSequence text) {
        return text == null || text.toString().trim().isEmpty();
    }

    /** Ruled filler lines below the text are only drawn when there is text to rule. */
    static boolean drawFillerRules(CharSequence text) {
        return !empty(text);
    }
}
