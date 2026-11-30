package os.opos.launcher;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class SendStateTest {
    public static void main(String[] args) throws Exception {
        FakeMarker failed = new FakeMarker(false, false);
        SendState outgoing = new SendState();
        equal(SendState.Decision.SAVE_FAILED, outgoing.admit(failed, "Why is it hot?"));
        equal(false, failed.value);
        equal(1, failed.commits);
        equal(1, failed.clears);
        equal(true, outgoing.notSent());

        // The notice follows the refused draft across a rebuilt activity.
        SendState replacement = new SendState();
        replacement.restore(outgoing.notSentDraft());
        equal(true, replacement.notSent());
        equal(false, replacement.draftChanged("Why is it hot?"));
        equal(true, replacement.notSent());
        String notice = TestStrings.string("compose_not_sent");
        equal(notice, replacement.refreshError("", notice));
        for (String resource : new String[] {"phone_unreachable_detail", "answer_ack_uncertain",
                "answer_id_missing"}) {
            String error = TestStrings.string(resource);
            equal(error, replacement.refreshError(error, notice));
        }

        // Editing or emptying the draft ends the notice, once.
        equal(true, replacement.draftChanged("Why is it warm?"));
        equal(false, replacement.notSent());
        equal("", replacement.refreshError("", notice));
        equal(false, replacement.draftChanged("Why is it hot?"));
        equal(false, replacement.notSent());
        SendState emptied = new SendState();
        emptied.admit(new FakeMarker(false, false), "Why is it hot?");
        equal(true, emptied.draftChanged(""));
        equal(false, emptied.notSent());

        // A refused Try again keeps its notice across refreshes until the composer is edited.
        SendState retry = new SendState();
        equal(SendState.Decision.SAVE_FAILED, retry.admit(new FakeMarker(false, false), ""));
        equal(true, retry.notSent());
        equal(false, retry.draftChanged(""));
        equal(true, retry.notSent());
        equal(true, retry.draftChanged("How can it cool?"));
        equal(false, retry.notSent());

        SendState resent = new SendState();
        resent.admit(new FakeMarker(false, false), "Why is it hot?");
        FakeMarker saved = new FakeMarker(false, true);
        equal(SendState.Decision.ADMITTED, resent.admit(saved, "Why is it hot?"));
        equal(true, saved.value);
        equal(false, resent.notSent());

        FakeMarker previous = new FakeMarker(true, false);
        resent.admit(new FakeMarker(false, false), "Why is it hot?");
        equal(SendState.Decision.ALREADY_UNRESOLVED, resent.admit(previous, "Why is it hot?"));
        equal(true, previous.value);
        equal(0, previous.commits);
        equal(0, previous.clears);
        equal(false, resent.notSent());

        SendState.MarkerOwner owner = new SendState.MarkerOwner();
        long oldAttempt = owner.admitted();
        equal(true, owner.owns(oldAttempt));
        owner.reset();
        equal(false, owner.owns(oldAttempt));
        long replacementAttempt = owner.admitted();
        equal(false, owner.owns(oldAttempt));
        equal(true, owner.owns(replacementAttempt));
        cancelSendQueuedBehindPoll();
        doesNotClearMarkerAfterPostStarts();
        retryStoppedDuringGetKeepsNotice();
        System.out.println("SendStateTest: OK");
    }

    private static void cancelSendQueuedBehindPoll() throws InterruptedException {
        CountDownLatch pollRunning = new CountDownLatch(1);
        CountDownLatch pollRelease = new CountDownLatch(1);
        ExecutorService network = Executors.newSingleThreadExecutor();
        AtomicInteger posts = new AtomicInteger();
        SendState.MarkerOwner owner = new SendState.MarkerOwner();
        FakeMarker marker = new FakeMarker(false, true);
        try {
            network.execute(() -> {
                pollRunning.countDown();
                try {
                    pollRelease.await();
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                }
            });
            if (!pollRunning.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("poll did not occupy the executor");
            }
            equal(SendState.Decision.ADMITTED, new SendState().admit(marker, "Keep this draft"));
            long old = owner.admitted();
            network.execute(() -> { if (owner.start(old)) posts.incrementAndGet(); });
            owner.cancelQueued(old, marker::clearUnresolved);
            network.shutdownNow();
            equal(false, marker.unresolved());
            equal(1, marker.clears);
            equal(false, owner.start(old));
            equal(SendState.Decision.ADMITTED, new SendState().admit(marker, "Keep this draft"));
            long replacement = owner.admitted();
            owner.cancelQueued(old, marker::clearUnresolved);
            equal(true, marker.unresolved());
            equal(true, owner.start(replacement));
        } finally {
            pollRelease.countDown();
            network.shutdownNow();
            if (!network.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new AssertionError("executor did not stop");
            }
        }
        equal(0, posts.get());
    }

    private static void doesNotClearMarkerAfterPostStarts() {
        SendState.MarkerOwner owner = new SendState.MarkerOwner();
        FakeMarker marker = new FakeMarker(true, true);
        long attempt = owner.admitted();
        equal(true, owner.start(attempt));
        owner.cancelQueued(attempt, marker::clearUnresolved);
        equal(true, marker.unresolved());
        equal(true, owner.owns(attempt));
        equal(false, owner.start(attempt));
    }

    private static void retryStoppedDuringGetKeepsNotice() {
        SendState.RetryPreflight active = new SendState.RetryPreflight();
        active.begin();
        equal(true, active.complete());
        equal("older notice", active.savedNotice("draft", "older notice"));

        SendState.RetryPreflight stopped = new SendState.RetryPreflight();
        stopped.begin();
        FakeMarker marker = new FakeMarker(false, true);
        SendState outgoing = new SendState();
        Runnable checked = () -> {
            if (stopped.complete()) outgoing.admit(marker, "");
        };
        SendState restored = new SendState();
        restored.restore(stopped.savedNotice("", null));
        equal(true, restored.notSent());
        equal(true, stopped.complete()); // onStop runs before delivery of the GET result.
        outgoing.restore("");
        checked.run();
        equal(0, marker.commits);
        equal(true, outgoing.notSent());
        equal(false, restored.draftChanged(""));
        equal(true, restored.notSent());
        equal(true, restored.draftChanged("new question"));
        equal(false, restored.notSent());
    }

    private static final class FakeMarker implements SendState.Marker {
        boolean value;
        final boolean writes;
        int commits;
        int clears;

        FakeMarker(boolean value, boolean writes) {
            this.value = value;
            this.writes = writes;
        }

        @Override public boolean unresolved() { return value; }

        @Override public boolean commitUnresolved() {
            commits++;
            value = true;
            return writes;
        }

        @Override public void clearUnresolved() {
            clears++;
            value = false;
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
