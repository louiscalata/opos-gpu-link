package os.opos.launcher;

/** One pending note deletion; persistence is deferred until the deadline. */
final class NoteUndoQueue<T> {
    static final long WINDOW_MS = 5_000L;
    private T pending;
    void enqueue(T value) { pending = value; }
    T undo() { T value = pending; pending = null; return value; }
    T value() { return pending; }
    T expire() { return undo(); }
    boolean pending() { return pending != null; }
}
