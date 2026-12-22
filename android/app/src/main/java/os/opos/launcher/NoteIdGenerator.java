package os.opos.launcher;

/** Monotonic ids prevent two rapid New note actions from replacing one another. */
final class NoteIdGenerator {
    private long last;

    String next(long nowMs) {
        last = Math.max(nowMs, last + 1);
        return Long.toString(last);
    }

    /**
     * A new process forgets {@code last}, so the clock can land on an id the store
     * already has. Skip those, the same way a new notebook skips an existing id.
     */
    String nextUnused(long nowMs, java.util.function.Predicate<String> taken) {
        String id = next(nowMs);
        while (taken.test(id)) id = next(Long.parseLong(id) + 1);
        return id;
    }
}
