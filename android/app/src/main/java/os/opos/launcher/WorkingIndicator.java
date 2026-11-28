package os.opos.launcher;

/** The live card label and motion, with no Android types so the frames can be host-tested. */
final class WorkingIndicator {
    static final long CYCLE_MS = 1200L;
    static final int DOT_COUNT = 3;
    /** DOT_COUNT ASCII periods, the run firstDot looks for. */
    static final String DOTS = dots(DOT_COUNT);
    /** "Working" plus DOTS: MainActivity animates each period as its own span. */
    static final String DISPLAY = "Working" + DOTS;
    /**
     * The glyph that starts the working line, drawn in success green. The rest of the line
     * (the word and its animated periods) stays in ink.
     */
    static final String BULLET = "●";

    private static String dots(int count) {
        StringBuilder run = new StringBuilder(count);
        for (int i = 0; i < count; i++) run.append('.');
        return run.toString();
    }

    /** Index of the first animated dot in a line, or -1 when the line has no DOTS run. */
    static int firstDot(String line) {
        return line == null ? -1 : line.indexOf(DOTS);
    }

    /** End of the green bullet span: BULLET's length when the line starts with it, else 0. */
    static int bulletEnd(String line) {
        return line != null && line.startsWith(BULLET) ? BULLET.length() : 0;
    }

    /** The line setWorkingText styles: null becomes "", so the span helpers see what it shows. */
    static String shownLine(String line) {
        return line == null ? "" : line;
    }

    /** Everything setWorkingText styles: the shown text and every span range, all from that text. */
    static final class Styling {
        final String text;
        final int bulletEnd;
        final int[][] dotSpans;

        private Styling(String text) {
            this.text = text;
            this.bulletEnd = bulletEnd(text);
            this.dotSpans = dotSpans(text);
        }
    }

    /**
     * The one entry setWorkingText uses: normalises the line with shownLine first, so the span
     * ranges are always computed from the text actually shown (null becomes "", no spans).
     */
    static Styling styling(String line) {
        return new Styling(shownLine(line));
    }

    /**
     * The [start, end) range of each animated dot span setWorkingText sets, in dot order, or an
     * empty array when the line has no DOTS run. A match from firstDot always has DOT_COUNT
     * characters from its start, so every span fits inside the line.
     */
    static int[][] dotSpans(String line) {
        int first = firstDot(line);
        if (first < 0) return new int[0][];
        int[][] spans = new int[DOT_COUNT][];
        for (int dot = 0; dot < DOT_COUNT; dot++) {
            spans[dot] = new int[] {first + dot, first + dot + 1};
        }
        return spans;
    }

    private static final float TAU = (float) (2.0 * Math.PI);

    private WorkingIndicator() {}

    static final String STREAMING = "Streaming…";
    static final String THINKING = "Thinking…";

    /** True only for the exact live lane labels "Streaming…" and "Thinking…". */
    static boolean working(CharSequence stateWords) {
        String s = label(stateWords);
        return STREAMING.equals(s) || THINKING.equals(s);
    }

    static String display(CharSequence stateWords) {
        String state = label(stateWords);
        return STREAMING.equals(state) || THINKING.equals(state) ? DISPLAY : state;
    }

    /** A steady live label lets TalkBack announce the transition without repeating every word. */
    static String line(CharSequence stateWords) {
        return working(stateWords) ? BULLET + " " + DISPLAY : "";
    }

    /** The visible count is separate from the live region, so it never repeats a spoken state. */
    static String count(int words) {
        return words <= 0 ? "" : " · " + words + (words == 1 ? " word" : " words");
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

    /** One smooth green pulse, with a visible floor so the live bullet never disappears. */
    static float bulletAlpha(float frame, boolean reducedMotion) {
        return reducedMotion ? 1f : 0.42f + 0.58f * wave(frame);
    }

    /** Three white dots brighten in turn without changing the line's text or width. */
    static float trailingAlpha(float frame, int dot, boolean reducedMotion) {
        if (dot < 0 || dot >= DOT_COUNT) throw new IllegalArgumentException("dot");
        return reducedMotion ? 1f : 0.30f + 0.70f * wave(frame - dot / (float) DOT_COUNT);
    }

    /** A stopped, hidden or reduced-motion card never gets animation frames. */
    static boolean animate(boolean live, boolean onScreen, boolean resumed,
                           boolean reducedMotion, boolean animatorsEnabled) {
        return live && onScreen && resumed && !reducedMotion && animatorsEnabled;
    }

    private static float wave(float frame) {
        return 0.5f + 0.5f * (float) Math.cos(TAU * frame);
    }
}
