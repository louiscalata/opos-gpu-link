package os.opos.launcher;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

public final class AskLaneTest {
    public static void main(String[] args) {
        QueueExecutor worker = new QueueExecutor();
        QueueExecutor main = new QueueExecutor();
        AskLane<String> lane = new AskLane<>(worker, main);
        StringBuilder calls = new StringBuilder();
        AskLane.Listener<String> old = (id, value, error) -> calls.append("old;");
        AskLane.Listener<String> replacement = (id, value, error) -> {
            equal("answer", value);
            equal(null, error);
            calls.append("new;");
        };
        lane.attach(old);
        long token = lane.submit(() -> "answer");
        equal(true, lane.busy());
        try {
            lane.submit(() -> "duplicate");
            throw new AssertionError("A second Send was admitted");
        } catch (IllegalStateException expected) {
            equal(true, lane.busy());
        }
        lane.attach(replacement);
        lane.detach(old); // An old Activity must not detach its replacement.
        worker.runNext();
        equal("", calls.toString());
        main.runNext();
        equal("new;", calls.toString());
        equal(true, lane.ready(token));
        equal(false, lane.ready(token + 1));
        equal(true, lane.busy()); // Delivery alone must not lose the outcome.
        lane.detach(replacement);
        lane.attach(replacement); // A rebuilt Activity can receive an unconsumed outcome.
        equal("new;new;", calls.toString());
        equal(false, lane.consume(token + 1));
        equal(true, lane.consume(token));
        equal(false, lane.ready(token));
        equal(false, lane.busy());
        lane.detach(replacement);
        lane.attach(replacement);
        equal("new;new;", calls.toString());

        lane.detach(replacement);
        long failed = lane.submit(() -> { throw new IllegalStateException("offline"); });
        worker.runNext();
        main.runNext();
        equal(true, lane.busy());
        AskLane.Listener<String> failureListener = (id, value, error) -> {
            equal(failed, id);
            equal(null, value);
            equal("offline", error.getMessage());
            calls.append("failure;");
        };
        lane.attach(failureListener);
        equal("new;new;failure;", calls.toString());
        equal(true, lane.consume(failed));

        lane.detach(failureListener);
        long fatal = lane.submit(() -> { throw new AssertionError("unexpected"); });
        worker.runNext();
        main.runNext();
        lane.attach((id, value, error) -> {
            equal(fatal, id);
            equal(true, error instanceof AssertionError);
        });
        equal(true, lane.consume(fatal));

        AskLane<String> actions = new AskLane<>(worker, main);
        for (String action : new String[]{"retry", "stop"}) {
            AskLane.Listener<String> departing = (id, value, error) -> {
                throw new AssertionError("Departing activity received " + value);
            };
            actions.attach(departing);
            long admitted = actions.submit(() -> action);
            actions.detach(departing);
            worker.runNext();
            main.runNext();
            equal(true, actions.busy());
            actions.attach((id, value, error) -> {
                equal(admitted, id);
                equal(action, value);
                equal(null, error);
                equal(true, actions.consume(id));
            });
            equal(false, actions.busy());
        }

        AskLane<String> reentrant = new AskLane<>(worker, main);
        StringBuilder reentered = new StringBuilder();
        AskLane.Listener<String> next = (id, value, error) -> reentered.append("next;");
        AskLane.Listener<String> first = (id, value, error) -> {
            reentered.append("first;");
            reentrant.attach(next);
        };
        reentrant.attach(first);
        long replaced = reentrant.submit(() -> "ok");
        worker.runNext();
        main.runNext();
        equal("first;", reentered.toString());
        main.runNext();
        equal("first;next;", reentered.toString());
        equal(true, reentrant.consume(replaced));

        AskLane<String> interrupted = new AskLane<>(worker, main);
        interrupted.attach((id, value, error) -> { throw new IllegalStateException("UI failed"); });
        long kept = interrupted.submit(() -> "ack");
        worker.runNext();
        try {
            main.runNext();
            throw new AssertionError("Expected listener failure");
        } catch (IllegalStateException expected) {
            equal(true, interrupted.ready(kept));
        }
        interrupted.attach((id, value, error) -> equal("ack", value));
        equal(true, interrupted.consume(kept));

        AskLane<String> rejected = new AskLane<>(task -> {
            throw new RejectedExecutionException();
        }, main);
        try {
            rejected.submit(() -> "never");
            throw new AssertionError("Expected rejection");
        } catch (RejectedExecutionException expected) {
            equal(false, rejected.busy());
        }
        AskLane<String> started = new AskLane<>(Runnable::run, task -> {
            throw new RejectedExecutionException();
        });
        try {
            started.submit(() -> "sent");
            throw new AssertionError("Expected main executor rejection");
        } catch (RejectedExecutionException expected) {
            equal(true, started.busy()); // A task that ran must not look safe to resend.
        }
        System.out.println("AskLaneTest: OK");
    }

    private static final class QueueExecutor implements Executor {
        private final Queue<Runnable> tasks = new ArrayDeque<>();
        @Override public void execute(Runnable task) { tasks.add(task); }
        void runNext() { tasks.remove().run(); }
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(expected + " != " + actual);
        }
    }
}
