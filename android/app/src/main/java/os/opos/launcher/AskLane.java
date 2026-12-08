package os.opos.launcher;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps an admitted ask alive independently of an Activity. Control methods and listener
 * callbacks run on the same main-thread executor; work runs on the supplied worker executor.
 * The main executor must post asynchronously. A completed result remains busy until its
 * listener explicitly consumes it; listeners must tolerate repeat delivery after reattachment.
 */
final class AskLane<T> {
    interface Listener<T> { void onOutcome(long token, T value, Throwable error); }

    private final Executor worker;
    private final Executor main;
    private long sequence;
    private long active;
    private boolean completed;
    private T value;
    private Throwable error;
    private Listener<T> listener;
    private boolean delivering;

    AskLane(Executor worker, Executor main) {
        this.worker = worker;
        this.main = main;
    }

    boolean busy() { return active != 0; }

    boolean ready(long token) { return completed && active == token; }

    long submit(Callable<T> work) {
        if (busy()) throw new IllegalStateException("An ask is already active");
        long token = ++sequence;
        active = token;
        AtomicBoolean started = new AtomicBoolean();
        try {
            worker.execute(() -> {
                started.set(true);
                T result = null;
                Throwable failure = null;
                try {
                    result = work.call();
                } catch (Throwable problem) {
                    failure = problem;
                }
                T delivered = result;
                Throwable deliveredError = failure;
                main.execute(() -> finish(token, delivered, deliveredError));
            });
        } catch (RuntimeException rejected) {
            if (!started.get()) active = 0;
            throw rejected;
        }
        return token;
    }

    void attach(Listener<T> next) {
        boolean changed = listener != next;
        listener = next;
        if (delivering && changed) {
            main.execute(this::deliver);
            return;
        }
        deliver();
    }

    void detach(Listener<T> previous) {
        if (listener == previous) listener = null;
    }

    boolean consume(long token) {
        if (!ready(token)) return false;
        cancel(token);
        return true;
    }

    void cancel(long token) {
        if (active != token) return;
        active = 0;
        completed = false;
        value = null;
        error = null;
    }

    private void finish(long token, T result, Throwable failure) {
        if (token != active || completed) return;
        completed = true;
        value = result;
        error = failure;
        deliver();
    }

    private void deliver() {
        if (!completed || listener == null || delivering) return;
        delivering = true;
        try {
            listener.onOutcome(active, value, error);
        } finally {
            delivering = false;
        }
    }
}
