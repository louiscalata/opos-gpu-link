package os.opos.launcher;

/** Keeps the exact pre-rewrite text for a single undo action. */
final class RewriteUndo {
    private final String previous;

    RewriteUndo(String previous) {
        this.previous = previous;
    }

    String restore() {
        return previous;
    }
}
