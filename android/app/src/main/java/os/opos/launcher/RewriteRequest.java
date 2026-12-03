package os.opos.launcher;

/** Phone-local Notes Rewrite choices and conservative context budgets. */
final class RewriteRequest {
    enum Mode { TIDY, SHORTEN }
    enum Shape { PROSE, STRUCTURED }

    static final int CONTEXT_TOKENS = 2048;
    static final int CHARS_PER_TOKEN = 3;
    static final int CONTEXT_RESERVE_PERCENT = 10;
    static final int INSTRUCTION_CHARS = 600;
    static final int TIDY_SOURCE_CHARS = 2200;
    static final int SHORTEN_SOURCE_CHARS = 3400;
    static final int MAX_CALLS = 16;
    static final int MAX_LEVELS = 4;
    static final int TIDY_MAX_TOKENS = 900;
    static final int SHORTEN_MAX_TOKENS = 500;
    static final int MAX_NOTE_CHARS = 20_000;

    final Mode mode;
    final Shape shape;
    final String chunk;
    final String previousHeading;

    RewriteRequest(Mode mode, Shape shape, String chunk, String previousHeading) {
        if (mode == null || shape == null || chunk == null) throw new IllegalArgumentException();
        this.mode = mode;
        this.shape = shape;
        this.chunk = chunk;
        this.previousHeading = previousHeading == null ? "" : previousHeading;
    }

    int sourceLimit() { return mode == Mode.TIDY ? TIDY_SOURCE_CHARS : SHORTEN_SOURCE_CHARS; }
    int maxTokens() { return mode == Mode.TIDY ? TIDY_MAX_TOKENS : SHORTEN_MAX_TOKENS; }
    int contextCharacterBudget() {
        return CONTEXT_TOKENS * CHARS_PER_TOKEN * (100 - CONTEXT_RESERVE_PERCENT) / 100;
    }

    String instruction() {
        String operation = mode == Mode.TIDY
                ? "Correct spelling, grammar, and order. Preserve every fact, name, date, number, link, decision, question, and uncertainty."
                : "Write a shorter version at about 40 percent of the source length or less. Preserve key names, dates, numbers, and decisions. Add nothing."
        ;
        String format = shape == Shape.PROSE
                ? "Use plain paragraphs with no headings or list markers."
                : mode == Mode.SHORTEN
                        ? "Use only a Markdown bullet list. Start each item with a dash and a space."
                        : "Use Markdown ## headings and - bullet lists. Do not add facts."
        ;
        String continuation = previousHeading.isEmpty() ? ""
                : " Continue this section under the heading: " + previousHeading;
        return operation + " " + format + continuation + " Return only the rewritten note.";
    }
}
