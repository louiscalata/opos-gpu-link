package os.opos.launcher;

/** Debounces note edits while preserving the order of accepted writes. */
final class NoteSaveQueue<T> {
    interface Scheduler<T> {
        void schedule(T value, long delayMs);
    }

    private final long delayMs;
    private final Scheduler<T> scheduler;
    private long revision;

    NoteSaveQueue(long delayMs, Scheduler<T> scheduler) {
        if (delayMs < 0) throw new IllegalArgumentException("Negative delay");
        this.delayMs = delayMs;
        this.scheduler = scheduler;
    }

    long enqueue(T value) {
        long current = ++revision;
        scheduler.schedule(value, delayMs);
        return current;
    }

    boolean isLatest(long candidate) { return candidate == revision; }
}
