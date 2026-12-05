package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The computer lanes: one lease per lane, a bounded stop, and a resume that leaves running lanes alone. */
final class LinkLanesTest {
    public static void main(String[] args) throws Exception {
        oneLeasePerLane();
        stopWaitsForACallInFlight();
        aBusyLaneNeverStops();
        aReplacedStoreEndsTheLeases();
        checkAgainWithRealLanes();
        System.out.println("LinkLanesTest: OK");
    }

    private static LinkLanes lanes(long stopMillis) {
        int[] next = {0};
        return new LinkLanes(() -> String.format(java.util.Locale.ROOT, "%032x", ++next[0]), stopMillis);
    }

    private static void oneLeasePerLane() throws Exception {
        LinkLanes lanes = lanes(100);
        LinkLanes.Lease first = lanes.offer("gpu", "0000000000a1");
        if (lanes.offer("gpu", "0000000000a2") != first || !first.answerId.equals("0000000000a1")) {
            throw new AssertionError("a lane holds one lease");
        }
        LinkLanes.Lease extra = lanes.offer("g1", "0000000000a2");
        if (extra.id.equals(first.id) || lanes.lease("g2") != null) throw new AssertionError("lanes are separate");
        if (lanes.drop("gpu", extra.id) || !lanes.drop("gpu", first.id) || lanes.lease("gpu") != null) {
            throw new AssertionError("only the lane's own lease is dropped");
        }
        try {
            lanes.offer("phone", "0000000000a3");
            throw new AssertionError("the phone is not a computer lane");
        } catch (IllegalArgumentException expected) {
        }
    }

    private static void stopWaitsForACallInFlight() throws Exception {
        LinkLanes lanes = lanes(5000);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread call = new Thread(() -> {
            try {
                lanes.run("g1", () -> {
                    inCall.countDown();
                    await(release);
                    return null;
                });
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        call.start();
        if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
        List<String> stopped = Collections.synchronizedList(new ArrayList<>());
        Thread stopper = new Thread(() -> {
            try {
                lanes.stop();
                stopped.add("stopped");
            } catch (IOException e) {
                stopped.add("failed");
            }
        });
        stopper.start();
        stopper.join(300);
        if (!stopper.isAlive()) throw new AssertionError("stop should wait for the call in flight");
        refused(lanes, "gpu");
        release.countDown();
        stopper.join(5000);
        call.join(5000);
        if (!stopped.equals(Collections.singletonList("stopped"))) throw new AssertionError("stop: " + stopped);
        refused(lanes, "g1");
        lanes.resume(false);
        if (!"ran".equals(lanes.run("g1", () -> "ran"))) throw new AssertionError("a resumed lane runs calls");
    }

    /**
     * A lane still busy at the deadline was never stopped. It keeps its lease and its call, takes more
     * calls, and resume does not give it a second lease; the lanes that did stop start again.
     */
    private static void aBusyLaneNeverStops() throws Exception {
        LinkLanes lanes = lanes(100);
        LinkLanes.Lease lead = lanes.offer("gpu", "0000000000b1");
        LinkLanes.Lease busyLease = lanes.offer("g2", "0000000000b2");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        String[] result = new String[1];
        Thread call = new Thread(() -> {
            try {
                result[0] = lanes.run("g2", () -> {
                    inCall.countDown();
                    await(release);
                    return lanes.lease("g2").id;
                });
            } catch (IOException e) {
                result[0] = "refused";
            }
        });
        call.start();
        if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
        try {
            lanes.stop();
            throw new AssertionError("stop must fail while a lane is busy");
        } catch (IOException expected) {
        }
        refused(lanes, "gpu");
        if (!"more".equals(lanes.run("g2", () -> "more")) || lanes.offer("g2", "0000000000b3") != busyLease) {
            throw new AssertionError("the busy lane keeps running with its one lease");
        }
        lanes.resume(false);
        lanes.resume(false);
        if (lanes.lease("g2") != busyLease || lanes.lease("gpu") != lead
                || lanes.offer("gpu", "0000000000b4") != lead || lanes.offer("g2", "0000000000b4") != busyLease) {
            throw new AssertionError("resume after a failed stop keeps every lease and adds none");
        }
        release.countDown();
        call.join(5000);
        if (call.isAlive() || !busyLease.id.equals(result[0])) {
            throw new AssertionError("the busy call should finish with its own lease: " + result[0]);
        }
    }

    private static void aReplacedStoreEndsTheLeases() throws Exception {
        LinkLanes lanes = lanes(100);
        LinkLanes.Lease old = lanes.offer("gpu", "0000000000c1");
        lanes.offer("g3", "0000000000c2");
        lanes.stop();
        lanes.resume(true);
        if (lanes.lease("gpu") != null || lanes.lease("g3") != null) throw new AssertionError("old leases end");
        lanes.resume(true);
        LinkLanes.Lease fresh = lanes.offer("gpu", "0000000000c1");
        if (fresh.id.equals(old.id)) throw new AssertionError("a new lease gets a new id");
    }

    /** Check again stops the real lanes, ends their leases when the store is replaced, and resumes them. */
    private static void checkAgainWithRealLanes() throws Exception {
        LinkLanes lanes = lanes(100);
        AnswerStore.Sink sink = record -> { };
        int[] opens = {0};
        AnswerHost host = new AnswerHost(() -> {
            opens[0]++;
            return AnswerStore.load(sink, () -> 0L, () -> "0000000000d" + opens[0], opens[0] == 1
                    ? Collections.singletonList(AnswerStore.Saved.unreadable("0000000000aa")) : new ArrayList<>());
        }, lanes);
        host.store();
        LinkLanes.Lease lease = lanes.offer("gpu", "0000000000aa");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread call = new Thread(() -> {
            try {
                lanes.run("g1", () -> {
                    inCall.countDown();
                    await(release);
                    return null;
                });
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        call.start();
        if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
        AnswerStore blocked = host.store();
        if (host.checkAgain() || host.store() != blocked || opens[0] != 1 || lanes.lease("gpu") != lease) {
            throw new AssertionError("a busy lane must stop the check without a scan, keeping the lease");
        }
        lanes.offer("gpu", "0000000000ab");
        release.countDown();
        call.join(5000);
        if (!host.checkAgain() || opens[0] != 2 || lanes.lease("gpu") != null) {
            throw new AssertionError("a clean check replaces the store and ends the old lease");
        }
        if (lanes.offer("gpu", "0000000000ac") == null) {
            throw new AssertionError("lanes take work again after the check");
        }
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new IOException("not released");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    private static void refused(LinkLanes lanes, String pane) throws Exception {
        try {
            lanes.run(pane, () -> null);
            throw new AssertionError("a stopped lane must refuse calls: " + pane);
        } catch (LinkLanes.Stopped expected) {
        }
        try {
            lanes.offer(pane, "0000000000ff");
            throw new AssertionError("a stopped lane must refuse offers: " + pane);
        } catch (LinkLanes.Stopped expected) {
        }
    }
}
