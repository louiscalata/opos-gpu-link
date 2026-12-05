package os.opos.launcher;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.io.IOException;

final class PlayLinkWorkTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        failedPauseRetries();
        stoppedFailureRetries();
        acknowledgedStoppedFailure();
        nullModelDropsLease();
        invalidatedDuringOffer();
        changedWakesPoll();
        stopWaitsForCallback();
        scopedLeases();
        independentOffers();
        int[] ids = {0};
        AnswerStore store = new AnswerStore(record -> {}, System::currentTimeMillis,
                () -> String.format("%012x", ++ids[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++ids[0]));
        Map<String, String> owners = new HashMap<>();
        String[] gpuModel = {"0".repeat(64)};
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return id.equals("a") || id.equals("b"); }
            public String model(String id, String pane) { return pane.equals("gpu") ? gpuModel[0] : "extra"; }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                AnswerStore.Answer answer = answers.current(pane);
                return answer != null && id.equals(owners.get(answer.id)) ? answer : null;
            }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        PlayLinkWork.Result unknown = work.work("missing", "gpu", 0);
        check(unknown.status == 401 && unknown.body.length == 0 && unknown.error == null);
        check(work.work("a", "g4", 0).status == 400);
        check(work.work("a", "gpu", 0).status == 204);
        AnswerStore.Answer lead = store.ask("gpu", "question", "model", null);
        owners.put(lead.id, "a");
        PlayLinkWork.Result first = work.work("a", "gpu", 0);
        check(first.status == 200 && lanes.lease("a", "gpu") != null);
        check(work.work("b", "gpu", 0).status == 204);
        PlayLinkWork.Result second = work.work("a", "gpu", 0);
        check(second.status == 200 && !java.util.Arrays.equals(first.body, second.body));
        first.sent.run();
        first.failed.run();
        check(store.get(lead.id).state.equals("loading"));
        second.sent.run();
        second.failed.run();
        check(store.get(lead.id).state.equals("loading") && lanes.lease("a", "gpu") != null);
        PlayLinkWork.Result third = work.work("a", "gpu", 0);
        third.failed.run();
        check(store.get(lead.id).state.equals("paused") && lanes.lease("a", "gpu") == null);
        check(work.work("a", "gpu", 0).status == 200);
        owners.remove(lead.id);
        gpuModel[0] = "1".repeat(64);
        check(work.work("a", "gpu", 0).status == 204);
        check(store.get(lead.id).state.equals("paused") && lanes.lease("a", "gpu") == null);
        AnswerStore.Answer extra = store.ask("g1", "extra question", "model", null);
        owners.put(extra.id, "a");
        PlayLinkWork.Result extraOffer = work.work("a", "g1", 0);
        check(extraOffer.status == 200);
        AtomicReference<PlayLinkWork.Result> offered = new AtomicReference<>();
        Thread offerWaiter = new Thread(() -> offered.set(work.work("a", "g3", 1)));
        offerWaiter.start();
        Thread.sleep(20);
        AnswerStore.Answer queued = store.ask("g3", "waiting question", "model", null);
        owners.put(queued.id, "a");
        work.changed();
        offerWaiter.join(2000);
        check(offered.get() != null && offered.get().status == 200);
        AtomicReference<PlayLinkWork.Result> waited = new AtomicReference<>();
        Thread waiter = new Thread(() -> waited.set(work.work("a", "g2", 20)));
        AtomicReference<PlayLinkWork.Result> otherWaited = new AtomicReference<>();
        Thread otherWaiter = new Thread(() -> otherWaited.set(work.work("b", "g2", 1)));
        waiter.start();
        otherWaiter.start();
        Thread.sleep(20);
        work.invalidate("a");
        AnswerStore.Answer other = store.ask("g2", "other question", "model", null);
        owners.put(other.id, "b");
        work.changed();
        waiter.join(1000);
        otherWaiter.join(2000);
        check(waited.get() != null && waited.get().status == 204);
        check(otherWaited.get() != null && otherWaited.get().status == 200);
        lanes.stop();
        check(work.work("a", "g2", 0).status == 400
                && work.work("a", "g2", 0).error.equals("state"));
        lanes.resume(true);
        extraOffer.failed.run();
        check(store.get(extra.id).state.equals("loading"));
        System.out.println("PlayLinkWorkTest: OK");
    }

    private static void scopedLeases() throws Exception {
        int[] next = {0};
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        LinkLanes.Lease a = lanes.offer("a", "gpu", "answer-a");
        LinkLanes.Lease b = lanes.offer("b", "gpu", "answer-b");
        check(!a.id.equals(b.id));
        check(lanes.drop("a", "gpu", a.id));
        check(lanes.lease("b", "gpu") == b);
    }

    private static void acknowledgedStoppedFailure() throws Exception {
        int[] next = {0};
        int[] pauses = {0};
        AnswerStore store = new AnswerStore(record -> {
            if (record.answer.state.equals("paused")) pauses[0]++;
        }, System::currentTimeMillis, () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return true; }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) { return answers.current(pane); }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        store.ask("gpu", "question", "model", null);
        PlayLinkWork.Result offer = work.work("a", "gpu", 0);
        offer.sent.run();
        lanes.stop();
        offer.failed.run();
        lanes.resume(false);
        check(work.work("a", "gpu", 0).status == 200);
        check(pauses[0] == 0);
    }

    private static void nullModelDropsLease() throws Exception {
        int[] next = {0};
        String[] model = {"0".repeat(64)};
        boolean[] paused = {false};
        AnswerStore store = new AnswerStore(record -> {
            if (record.answer.state.equals("paused")) paused[0] = true;
        }, System::currentTimeMillis, () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return true; }
            public String model(String id, String pane) { return model[0]; }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) { return answers.current(pane); }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        AnswerStore.Answer answer = store.ask("gpu", "question", "model", null);
        check(work.work("a", "gpu", 0).status == 200);
        model[0] = null;
        check(work.work("a", "gpu", 0).status == 204);
        check(paused[0] && store.get(answer.id).state.equals("paused") && lanes.lease("a", "gpu") == null);
    }

    private static void invalidatedDuringOffer() throws Exception {
        int[] next = {0};
        int[] knownCalls = {0};
        AtomicReference<PlayLinkWork> workRef = new AtomicReference<>();
        AnswerStore store = new AnswerStore(record -> {}, System::currentTimeMillis,
                () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) {
                if (++knownCalls[0] == 2) {
                    workRef.get().invalidate("a");
                }
                return true;
            }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) { return answers.current(pane); }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        workRef.set(work);
        store.ask("gpu", "question", "model", null);
        check(work.work("a", "gpu", 0).status == 204 && lanes.lease("a", "gpu") == null);
    }

    private static void changedWakesPoll() throws Exception {
        int[] next = {0};
        AnswerStore store = new AnswerStore(record -> {}, System::currentTimeMillis,
                () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return true; }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) { return answers.current(pane); }
        };
        CountDownLatch waiting = new CountDownLatch(1);
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9, (monitor, nanos) -> {
                    waiting.countDown();
                    monitor.wait();
                });
        AtomicReference<PlayLinkWork.Result> result = new AtomicReference<>();
        Thread poller = new Thread(() -> result.set(work.work("a", "gpu", 1)));
        poller.start();
        try {
            check(waiting.await(2, TimeUnit.SECONDS));
            store.ask("gpu", "question", "model", null);
            work.changed();
            poller.join(2000);
            check(result.get() != null && result.get().status == 200);
        } finally {
            work.changed();
            poller.join(2000);
        }
    }

    private static void stoppedFailureRetries() throws Exception {
        int[] next = {0};
        boolean[] savedPause = {false};
        AnswerStore store = new AnswerStore(record -> {
            if (record.answer.state.equals("paused")) savedPause[0] = true;
        }, System::currentTimeMillis, () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return id.equals("a"); }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                return answers.current(pane);
            }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        AnswerStore.Answer answer = store.ask("gpu", "question", "model", null);
        PlayLinkWork.Result offered = work.work("a", "gpu", 0);
        String oldLease = lanes.lease("a", "gpu").id;
        lanes.stop();
        offered.failed.run();
        check(!savedPause[0] && lanes.lease("a", "gpu") != null);
        lanes.resume(false);
        check(work.work("a", "gpu", 0).status == 200);
        check(savedPause[0] && store.get(answer.id).state.equals("loading"));
        check(!lanes.lease("a", "gpu").id.equals(oldLease));
    }

    private static void stopWaitsForCallback() throws Exception {
        int[] next = {0};
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AnswerStore store = new AnswerStore(record -> {
            if (record.answer.state.equals("paused")) {
                writing.countDown();
                try { if (!release.await(2, TimeUnit.SECONDS)) throw new IOException("write timeout"); }
                catch (InterruptedException interrupted) { throw new IOException(interrupted); }
            }
        }, System::currentTimeMillis, () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return true; }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                return answers.current(pane);
            }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        store.ask("gpu", "question", "model", null);
        PlayLinkWork.Result offered = work.work("a", "gpu", 0);
        Thread callback = new Thread(offered.failed);
        callback.start();
        check(writing.await(2, TimeUnit.SECONDS));
        CountDownLatch stopped = new CountDownLatch(1);
        AtomicReference<Throwable> stopFailure = new AtomicReference<>();
        Thread stopper = new Thread(() -> {
            try { lanes.stop(); } catch (Throwable failure) { stopFailure.set(failure); }
            finally { stopped.countDown(); }
        });
        stopper.start();
        try {
            check(!stopped.await(50, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
            callback.join(2000);
            stopper.join(2000);
        }
        check(stopped.getCount() == 0 && stopFailure.get() == null && lanes.lease("a", "gpu") == null);
    }

    private static void failedPauseRetries() throws Exception {
        int[] next = {0};
        boolean[] fail = {false};
        boolean[] savedPause = {false};
        AnswerStore store = new AnswerStore(record -> {
            if (fail[0]) throw new IOException("write failed");
            if (record.answer.state.equals("paused")) savedPause[0] = true;
        }, System::currentTimeMillis, () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return id.equals("a"); }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                return answers.current(pane);
            }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        AnswerStore.Answer answer = store.ask("gpu", "question", "model", null);
        PlayLinkWork.Result offered = work.work("a", "gpu", 0);
        String oldLease = lanes.lease("a", "gpu").id;
        fail[0] = true;
        offered.failed.run();
        check(lanes.lease("a", "gpu") != null && store.get(answer.id).state.equals("loading"));
        check(work.work("a", "gpu", 0).status == 500);
        check(lanes.lease("a", "gpu").id.equals(oldLease));
        fail[0] = false;
        PlayLinkWork.Result retried = work.work("a", "gpu", 0);
        check(retried.status == 200);
        check(savedPause[0]);
        check(store.get(answer.id).state.equals("loading"));
        check(!lanes.lease("a", "gpu").id.equals(oldLease));
        store.cancel(answer.id);
        retried.failed.run();
        check(lanes.lease("a", "gpu") == null);
    }

    private static void independentOffers() throws Exception {
        int[] next = {0};
        Map<String, String> owners = new HashMap<>();
        AnswerStore store = new AnswerStore(record -> {}, System::currentTimeMillis,
                () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        boolean[] knownA = {true};
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return id.equals("b") || id.equals("a") && knownA[0]; }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                AnswerStore.Answer selected = null;
                for (AnswerStore.Answer answer : answers.snapshot().answers) {
                    if (answer.pane.equals(pane) && id.equals(owners.get(answer.id))
                            && !AnswerStore.FINAL.contains(answer.state)) selected = answer;
                }
                return selected;
            }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        AnswerStore.Answer a = store.ask("gpu", "a question", "model", null);
        owners.put(a.id, "a");
        AnswerStore.Answer b = store.ask("gpu", "b question", "model", null);
        owners.put(b.id, "b");
        check(work.work("a", "gpu", 0).status == 200);
        check(work.work("b", "gpu", 0).status == 204);
        check(store.get(a.id).state.equals("loading") && store.get(b.id).state.equals("queued"));
        knownA[0] = false;
        work.invalidate("a");
        check(work.work("a", "gpu", 0).status == 401);
        store.cancel(a.id);
        check(work.work("b", "gpu", 0).status == 200);
    }
}
