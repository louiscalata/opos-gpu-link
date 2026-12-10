package os.opos.launcher;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;

/** Retains the prepared Send until its editor can handle the result on the main thread. */
final class FollowUpPreparation {
    record Draft(long revision, String typed, String anchorId, FollowUpContext.Source source,
                 String pane, String notebook) {}

    record Request(Draft draft, HistoryStore.Issue anchor, boolean compact) {}

    record Packed(String wire, boolean askedEarlier) {}

    interface Listener {
        void prepared(Request request, Packed packed, Throwable failure);
    }

    private final AskLane<Packed> lane;
    private final AskLane.Listener<Packed> outcome = this::deliver;
    private Request pending;
    private long token;
    private Listener listener;

    FollowUpPreparation(Executor worker, Executor main) {
        lane = new AskLane<>(worker, main);
    }

    Request pending() { return pending; }

    void start(Request request, Callable<Packed> work) {
        if (pending != null && pending.draft().equals(request.draft())) return;
        cancel();
        token = lane.submit(work);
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
        pending = null;
    }

    private void deliver(long completed, Packed packed, Throwable failure) {
        if (!lane.consume(completed)) return;
        Request request = pending;
        pending = null;
        listener.prepared(request, packed, failure);
    }
}
