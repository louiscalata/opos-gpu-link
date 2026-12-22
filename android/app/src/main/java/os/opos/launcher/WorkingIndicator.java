package os.opos.launcher;

/** Labels shared by the lane cards, scoreboard and accessibility descriptions. */
final class WorkingIndicator {
    static final String DISPLAY = "Working...";

    private WorkingIndicator() {}

    static final String STREAMING = "Streaming…";
    static final String THINKING = "Thinking…";

    static boolean preparing(CharSequence stateWords) {
        return "Loading model".equals(label(stateWords));
    }

    /** True only for the exact live lane labels "Streaming…" and "Thinking…". */
    static boolean working(CharSequence stateWords) {
        String s = label(stateWords);
        return STREAMING.equals(s) || THINKING.equals(s);
    }

    static String display(CharSequence stateWords) {
        String state = label(stateWords);
        return STREAMING.equals(state) || THINKING.equals(state) ? DISPLAY : state;
    }

    /** A spoken label without the moving dot or bar. */
    static String spoken(CharSequence stateWords, int words) {
        String state = label(stateWords);
        state = STREAMING.equals(state) || THINKING.equals(state)
                ? "Working" : state.replace("…", "").trim();
        if (state.isEmpty()) return "";
        int count = Math.max(0, words);
        return count == 0 ? state : state + ", " + count
                + (count == 1 ? " word" : " words");
    }

    private static String label(CharSequence stateWords) {
        return stateWords == null ? "" : stateWords.toString().trim();
    }
}
