package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** The computer lanes: one lease per lane, a bounded stop, and a resume that leaves running lanes alone. */
final class LinkLanesTest {
    public static void main(String[] args) throws Exception {
        oneLeasePerLane();
        aSlowLeaseIdDoesNotHoldUpStop();
        stopWaitsForACallInFlight();
        aBusyLaneNeverStops();
        aReplacedResumeSkipsLanesThatNeverStopped();
        anInterruptedStopKeepsBusyLanesRunning();
        aReplacedStoreEndsTheLeases();
        checkAgainWithRealLanes();
        aFailedScanKeepsTheLeases();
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

    private static void aSlowLeaseIdDoesNotHoldUpStop() throws Exception {
        CountDownLatch inSupplier = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        int[] ids = {0};
        LinkLanes lanes = new LinkLanes(() -> {
            if (++ids[0] == 1) {
                inSupplier.countDown();
                try {
                    await(release);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
            return String.format(java.util.Locale.ROOT, "%032x", ids[0]);
        }, 5000);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread offer = worker(failure, () -> {
            try {
                lanes.offer("gpu", "0000000000a1");
                throw new AssertionError("the late offer must be stopped: ids=" + ids[0]);
            } catch (LinkLanes.Stopped expected) {
            }
        });
        Thread stopper = null;
        try {
            if (!inSupplier.await(5, TimeUnit.SECONDS)) throw new AssertionError("the id source did not start");
            stopper = worker(failure, lanes::stop);
            stopper.join(2000);
            if (stopper.isAlive()) throw new AssertionError("stop waited for the id source: ids=" + ids[0]);
            if (failure.get() != null) throw new AssertionError("stop failed", failure.get());
        } finally {
            release.countDown();
        }
        finish(failure, offer, stopper);
        if (lanes.lease("gpu") != null) throw new AssertionError("the stopped lane has a lease: ids=" + ids[0]);
        lanes.resume(false);
        LinkLanes.Lease offered = lanes.offer("gpu", "0000000000a1");
        if (offered == null || lanes.lease("gpu") != offered || ids[0] != 2) {
            throw new AssertionError("the fresh offer makes exactly one lease: ids=" + ids[0]);
        }
    }

    private static void stopWaitsForACallInFlight() throws Exception {
        LinkLanes lanes = lanes(5000);
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread call = worker(failure, () -> lanes.run("g1", () -> {
            inCall.countDown();
            await(release);
            return null;
        }));
        List<String> stopped = Collections.synchronizedList(new ArrayList<>());
        Thread stopper;
        try {
            if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
            stopper = worker(failure, () -> {
                try {
                    lanes.stop();
                    stopped.add("stopped");
                } catch (IOException e) {
                    stopped.add("failed");
                }
            });
            waitUntilStopped(lanes, "gpu");
            if (!stopper.isAlive() || !stopped.isEmpty()) throw new AssertionError("stop should wait for the call");
            refused(lanes, "gpu");
        } finally {
            release.countDown();
        }
        finish(failure, stopper, call);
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
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread call = worker(failure, () -> result[0] = lanes.run("g2", () -> {
            inCall.countDown();
            await(release);
            return lanes.lease("g2").id;
        }));
        try {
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
        } finally {
            release.countDown();
        }
        finish(failure, call);
        if (!busyLease.id.equals(result[0])) {
            throw new AssertionError("the busy call should finish with its own lease: " + result[0]);
        }
    }

    /** Even when told the store was replaced, resume does not touch a lane that never stopped. */
    private static void aReplacedResumeSkipsLanesThatNeverStopped() throws Exception {
        LinkLanes lanes = lanes(100);
        lanes.offer("gpu", "0000000000e1");
        LinkLanes.Lease busyLease = lanes.offer("g3", "0000000000e2");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread call = worker(failure, () -> lanes.run("g3", () -> {
            inCall.countDown();
            await(release);
            return null;
        }));
        try {
            if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
            try {
                lanes.stop();
                throw new AssertionError("stop must fail while a lane is busy");
            } catch (IOException expected) {
            }
            lanes.resume(true);
            if (lanes.lease("g3") != busyLease || lanes.lease("gpu") != null) {
                throw new AssertionError("only lanes that stopped lose their leases");
            }
        } finally {
            release.countDown();
        }
        finish(failure, call);
    }

    /** An interrupted stop fails, keeps the interrupt, and leaves the busy lane and every lease as they were. */
    private static void anInterruptedStopKeepsBusyLanesRunning() throws Exception {
        LinkLanes lanes = lanes(10_000);
        LinkLanes.Lease lead = lanes.offer("gpu", "0000000000f1");
        LinkLanes.Lease busyLease = lanes.offer("g1", "0000000000f2");
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread call = worker(failure, () -> lanes.run("g1", () -> {
            inCall.countDown();
            await(release);
            return null;
        }));
        List<String> stopped = Collections.synchronizedList(new ArrayList<>());
        Thread stopper;
        try {
            if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
            stopper = worker(failure, () -> {
                try {
                    lanes.stop();
                    stopped.add("stopped");
                } catch (IOException e) {
                    stopped.add(Thread.currentThread().isInterrupted() ? "failed, interrupted" : "failed");
                }
            });
            waitUntilStopped(lanes, "gpu");
            stopper.interrupt();
            stopper.join(5000);
            if (stopper.isAlive() || !stopped.equals(Collections.singletonList("failed, interrupted"))) {
                throw new AssertionError("an interrupted stop fails and keeps the interrupt: " + stopped);
            }
            if (!"more".equals(lanes.run("g1", () -> "more")) || lanes.offer("g1", "0000000000f3") != busyLease) {
                throw new AssertionError("the busy lane keeps running with its lease");
            }
            lanes.resume(false);
            if (lanes.offer("gpu", "0000000000f4") != lead) throw new AssertionError("resume keeps the lead lease");
        } finally {
            release.countDown();
        }
        finish(failure, call);
    }

    private static void aReplacedStoreEndsTheLeases() throws Exception {
        LinkLanes lanes = lanes(100);
        LinkLanes.Lease old = lanes.offer("gpu", "0000000000c1");
        lanes.offer("g3", "0000000000c2");
        lanes.stop();
        lanes.resume(true);
        if (lanes.lease("gpu") != null || lanes.lease("g3") != null) throw new AssertionError("old leases end");
        LinkLanes.Lease fresh = lanes.offer("gpu", "0000000000c1");
        if (fresh.id.equals(old.id)) throw new AssertionError("a new lease gets a new id");
        lanes.resume(true);
        if (lanes.lease("gpu") != fresh) throw new AssertionError("a second resume keeps leases made since");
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
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread call = worker(failure, () -> lanes.run("g1", () -> {
            inCall.countDown();
            await(release);
            return null;
        }));
        try {
            if (!inCall.await(5, TimeUnit.SECONDS)) throw new AssertionError("the call did not start");
            AnswerStore blocked = host.store();
            if (host.checkAgain() || host.store() != blocked || opens[0] != 1 || lanes.lease("gpu") != lease) {
                throw new AssertionError("a busy lane must stop the check without a scan, keeping the lease");
            }
        } finally {
            release.countDown();
        }
        finish(failure, call);
        if (!host.checkAgain() || opens[0] != 2 || lanes.lease("gpu") != null) {
            throw new AssertionError("a clean check replaces the store and ends the old lease");
        }
        LinkLanes.Lease next = lanes.offer("gpu", "0000000000ac");
        if (next.id.equals(lease.id) || !next.answerId.equals("0000000000ac")) {
            throw new AssertionError("lanes take new work after the check");
        }
    }

    /** A stop that works followed by a scan that fails keeps every lease and starts every lane again. */
    private static void aFailedScanKeepsTheLeases() throws Exception {
        LinkLanes lanes = lanes(100);
        int[] opens = {0};
        AnswerHost host = new AnswerHost(() -> {
            if (++opens[0] > 1) throw new IOException("still blocked");
            return AnswerStore.load(record -> { }, () -> 0L, () -> "0000000000d9",
                    Collections.singletonList(AnswerStore.Saved.unreadable("0000000000ba")));
        }, lanes);
        AnswerStore blocked = host.store();
        LinkLanes.Lease lead = lanes.offer("gpu", "0000000000ba");
        LinkLanes.Lease extra = lanes.offer("g2", "0000000000bb");
        if (host.checkAgain() || opens[0] != 2 || host.store() != blocked) {
            throw new AssertionError("a failed scan keeps the blocked store");
        }
        if (lanes.lease("gpu") != lead || lanes.lease("g2") != extra) throw new AssertionError("leases are kept");
        for (String pane : LinkLanes.PANES) {
            if (!pane.equals(lanes.run(pane, () -> pane))) throw new AssertionError("lanes run again: " + pane);
        }
    }

    private interface Body {
        void run() throws Exception;
    }

    /** Start a thread whose failure is kept for {@link #finish}. */
    private static Thread worker(AtomicReference<Throwable> failure, Body body) {
        Thread thread = new Thread(() -> {
            try {
                body.run();
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });
        thread.start();
        return thread;
    }

    private static void finish(AtomicReference<Throwable> failure, Thread... threads) throws Exception {
        for (Thread thread : threads) {
            thread.join(5000);
            if (thread.isAlive()) throw new AssertionError("a worker did not finish");
        }
        if (failure.get() != null) throw new AssertionError("a worker failed", failure.get());
    }

    /** Wait, with a deadline, until stop has marked the lane stopped. */
    private static void waitUntilStopped(LinkLanes lanes, String pane) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            try {
                lanes.run(pane, () -> null);
            } catch (LinkLanes.Stopped stopped) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("stop never reached " + pane);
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
