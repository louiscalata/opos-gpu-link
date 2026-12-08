package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

/** Retains the prepared Send until its editor can handle the result on the main thread. */
final class FollowUpPreparation {
    record Draft(long revision, String typed, String anchorId, FollowUpContext.Source source,
                 String pane, String notebook) {}

    record Request(Draft draft, HistoryStore.Issue anchor, boolean compact, String id, List<String> panes) {
        Request {
            panes = Collections.unmodifiableList(new ArrayList<>(panes));
        }
    }

    record Packed(String wire, boolean askedEarlier, LoopGuard.Stage stage) {}

    interface Listener {
        void prepared(Request request, Packed packed, Throwable failure);
    }

    private final AskLane<Packed> lane;
    private final AskLane.Listener<Packed> outcome = this::deliver;
    private Request pending;
    private long token;
    private Listener listener;
    private FutureTask<Packed> task;

    FollowUpPreparation(Executor worker, Executor main) {
        lane = new AskLane<>(worker, main);
    }

    Request pending() { return pending; }

    void start(Request request, Callable<Packed> work) {
        if (pending != null && pending.draft().equals(request.draft())) return;
        cancel();
        FutureTask<Packed> next = new FutureTask<>(work);
        token = lane.submit(() -> {
            next.run();
            return next.get();
        });
        task = next;
        pending = request;
    }

    void attach(Listener next) {
        listener = next;
        lane.attach(outcome);
    }

    void detach(Listener previous) {
        if (listener != previous) return;
        listener = null;
        lane.detach(outcome);
    }

    void cancel() {
        lane.cancel(token);
        if (task != null) task.cancel(true);
        task = null;
        pending = null;
    }

    private void deliver(long completed, Packed packed, Throwable failure) {
        if (!lane.consume(completed)) return;
        task = null;
        Request request = pending;
        pending = null;
        listener.prepared(request, packed, failure);
    }
}
