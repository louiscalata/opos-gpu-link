package os.opos.launcher;

/** Holds the latest edit of the active note until the debounce or a synchronous flush. */
final class NoteSaveQueue<T> {
    private T pending;

    void enqueue(T value) { pending = value; }

    T take() {
        T value = pending;
        pending = null;
        return value;
    }
}
