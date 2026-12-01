package os.opos.launcher;

/** Monotonic ids prevent two rapid New note actions from replacing one another. */
final class NoteIdGenerator {
    private long last;
    String next(long nowMs) {
        last = Math.max(nowMs, last + 1);
        return Long.toString(last);
    }
}
