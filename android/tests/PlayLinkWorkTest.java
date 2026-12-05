package os.opos.launcher;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

final class PlayLinkWorkTest {
    static void check(boolean value) { if (!value) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        int[] ids = {0};
        AnswerStore store = new AnswerStore(record -> {}, System::currentTimeMillis,
                () -> String.format("%012x", ++ids[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++ids[0]));
        Map<String, String> owners = new HashMap<>();
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return id.equals("a") || id.equals("b"); }
            public String model(String id, String pane) { return pane.equals("gpu") ? "0".repeat(64) : "extra"; }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                AnswerStore.Answer answer = answers.current(pane);
                return answer != null && id.equals(owners.get(answer.id)) ? answer : null;
            }
        };
        PlayLinkWork work = new PlayLinkWork(new AnswerHost(() -> store, lanes), source, lanes,
                () -> System.nanoTime() / 1e9);
        check(work.work("missing", "gpu", 0).status == 401);
        check(work.work("a", "g4", 0).status == 400);
        check(work.work("a", "gpu", 0).status == 204);
        AnswerStore.Answer lead = store.ask("gpu", "question", "model", null);
        owners.put(lead.id, "a");
        PlayLinkWork.Result first = work.work("a", "gpu", 0);
        check(first.status == 200 && lanes.lease("gpu") != null);
        check(work.work("b", "gpu", 0).status == 204);
        PlayLinkWork.Result second = work.work("a", "gpu", 0);
        check(second.status == 200 && java.util.Arrays.equals(first.body, second.body));
        first.sent.run();
        first.failed.run();
        check(store.get(lead.id).state.equals("loading"));
        second.failed.run();
        second.sent.run();
        check(store.get(lead.id).state.equals("paused") && lanes.lease("gpu") == null);
        AnswerStore.Answer extra = store.ask("g1", "extra question", "model", null);
        owners.put(extra.id, "a");
        check(work.work("a", "g1", 0).status == 200);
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
        waiter.start();
        Thread.sleep(20);
        work.invalidate();
        waiter.join(1000);
        check(waited.get() != null && waited.get().status == 204);
        lanes.stop();
        check(work.work("a", "g2", 0).status == 400);
        lanes.resume(true);
        System.out.println("PlayLinkWorkTest: OK");
    }
}
