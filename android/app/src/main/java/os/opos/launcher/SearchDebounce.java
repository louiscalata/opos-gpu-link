package os.opos.launcher;

import java.util.concurrent.atomic.AtomicLong;

/** Generation check for scheduling and delivering background search results. */
final class SearchDebounce {
    private static final long DELAY_MS = 150;
    private final AtomicLong generation = new AtomicLong();

    record Request(long id, SearchQuery query) {
        long delayMs() { return query.isEmpty() ? 0 : DELAY_MS; }
    }

    Request submit(String text) {
        long id = generation.incrementAndGet();
        return new Request(id, SearchQuery.parse(text));
    }

    boolean isCurrent(long id) {
        return id > 0 && generation.get() == id;
    }

    void invalidate() {
        generation.incrementAndGet();
    }
}
