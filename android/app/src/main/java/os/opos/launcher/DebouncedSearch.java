package os.opos.launcher;

import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Debounces interactive search onto a background worker and drops stale results on the UI thread. */
final class DebouncedSearch<T> {
    interface Scheduler {
        void schedule(Runnable task, long delayMs);
        void cancel(Runnable task);
    }

    private final SearchDebounce debounce = new SearchDebounce();
    private final Scheduler scheduler;
    private final Executor worker;
    private final Executor main;
    private Runnable pending;

    DebouncedSearch(Scheduler scheduler, Executor worker, Executor main) {
        this.scheduler = scheduler;
        this.worker = worker;
        this.main = main;
    }

    void submit(String text, Runnable onEmpty, Function<SearchQuery, T> search,
                BiConsumer<SearchQuery, T> onResults) {
        cancelPending();
        SearchDebounce.Request request = debounce.submit(text == null ? "" : text);
        if (request.query().isEmpty()) {
            onEmpty.run();
            return;
        }
        Runnable dispatch = new Runnable() {
            @Override public void run() {
                if (pending == this) pending = null;
                if (!debounce.isCurrent(request.id())) return;
                worker.execute(() -> {
                    if (!debounce.isCurrent(request.id())) return;
                    T results = search.apply(request.query());
                    if (!debounce.isCurrent(request.id())) return;
                    main.execute(() -> {
                        if (!debounce.isCurrent(request.id())) return;
                        onResults.accept(request.query(), results);
                    });
                });
            }
        };
        pending = dispatch;
        scheduler.schedule(dispatch, request.delayMs());
    }

    void cancel() {
        cancelPending();
        debounce.invalidate();
    }

    private void cancelPending() {
        if (pending != null) {
            scheduler.cancel(pending);
            pending = null;
        }
    }
}
