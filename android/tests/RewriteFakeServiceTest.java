package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static os.opos.launcher.RewritePolicyTest.CONTEXT;
import static os.opos.launcher.RewritePolicyTest.ID;
import static os.opos.launcher.RewritePolicyTest.RECENT;
import static os.opos.launcher.RewritePolicyTest.REWRITTEN;
import static os.opos.launcher.RewritePolicyTest.TYPED;
import static os.opos.launcher.RewritePolicyTest.done;
import static os.opos.launcher.RewritePolicyTest.equal;
import static os.opos.launcher.RewritePolicyTest.resolve;

public final class RewriteFakeServiceTest {
    private static final String EPOCH = "0123456789abcdef0123456789abcdef";
    private static final List<String> PANES = List.of("phone", "gpu", "g2");

    public static void main(String[] args) {
        chooseAndFanOut();
        fallbacks();
        measureFakeRoundTrip();
        System.out.println("RewriteFakeServiceTest: OK");
    }

    private static void chooseAndFanOut() {
        AtomicLong clock = new AtomicLong();
        FakeService service = new FakeService(List.of(state("queued"), state("running"),
                done(ID, REWRITTEN, "Layout and retention were discussed.")));
        RewritePolicy policy = new RewritePolicy(new RewritePolicyTest.Memory(), service,
                clock::get, clock::addAndGet);
        RewritePolicy.Choice choice = resolve(policy, ID, true, RECENT);
        equal(LoopGuard.Stage.REWRITE, choice.stage());
        equal(FollowUpContext.withContext(REWRITTEN, "Layout and retention were discussed."), choice.wire());
        equal(List.of("rewrite_enqueue", "rewrite_read", "rewrite_read"), service.actions);
        equal(List.of(8_000L, 8_000L, 8_000L), service.deadlines);
        assertAsk(choice);
        equal(choice, resolve(policy, ID, true, RECENT));
        equal(3, service.actions.size());
    }

    private static void fallbacks() {
        assertFallback(RewritePolicy.Reason.UNAVAILABLE, new FakeService(List.of(state("unavailable"))));
        for (String state : List.of("failed", "cancelled", "missing")) {
            assertFallback(RewritePolicy.Reason.SERVICE_FAILURE, new FakeService(List.of(state(state))));
        }
        assertFallback(RewritePolicy.Reason.DEADLINE, new FakeService(List.of(state("expired"))));
        assertFallback(RewritePolicy.Reason.SERVICE_FAILURE,
                new FakeService(List.of(state("running"), new IOException("Connection closed"))));
        assertFallback(RewritePolicy.Reason.SERVICE_FAILURE,
                new FakeService(List.of(new IOException("Action rejected"))));
        assertFallback(RewritePolicy.Reason.DEADLINE, new FakeService(List.of(new TimeoutException())));
        assertFallback(RewritePolicy.Reason.INTERRUPTED, new FakeService(List.of(new InterruptedException())));
        equal(true, Thread.interrupted());

        for (RewritePolicy.Reply invalid : List.of(state("done"), state("unknown"),
                done("2234567812341234abcd123456789abc", REWRITTEN, ""), done(ID, REWRITTEN, null),
                done(ID, "  ", ""), done(ID, "Try it again!", ""),
                done(ID, "é".repeat(513), ""), done(ID, "x".repeat(96), ""),
                done(ID, REWRITTEN, "x".repeat(96)),
                done(ID, "What settings are available?", ""),
                done(ID, "é".repeat(512), "あ".repeat(1024)))) {
            assertFallback(RewritePolicy.Reason.INVALID_RESULT, new FakeService(List.of(invalid)));
        }

        AtomicLong clock = new AtomicLong();
        FakeService unavailable = new FakeService(List.of());
        RewritePolicy noCapability = new RewritePolicy(new RewritePolicyTest.Memory(), unavailable,
                clock::get, clock::addAndGet);
        equal(new RewritePolicy.Choice(LoopGuard.Stage.PACKED, RECENT, RewritePolicy.Reason.UNAVAILABLE),
                noCapability.resolve(ID, true, false, TYPED,
                        new FollowUpContext.Packs(RECENT, CONTEXT, List.of())));
        equal(List.of(), unavailable.actions);

        RewritePolicy.Store unwritable = new RewritePolicy.Store() {
            @Override public RewritePolicy.Choice load(String id) { return null; }
            @Override public boolean save(String id, RewritePolicy.Choice choice) { return false; }
        };
        RewritePolicy noJournal = new RewritePolicy(unwritable, unavailable, clock::get, clock::addAndGet);
        equal(new RewritePolicy.Choice(LoopGuard.Stage.PLAIN, TYPED, RewritePolicy.Reason.STORAGE),
                resolve(noJournal, ID, true, TYPED));
        equal(List.of(), unavailable.actions);

        FakeService noRecent = new FakeService(List.of(state("unavailable")));
        RewritePolicy plain = new RewritePolicy(new RewritePolicyTest.Memory(), noRecent, clock::get, clock::addAndGet);
        RewritePolicy.Choice choice = resolve(plain, ID, true, TYPED);
        equal(new RewritePolicy.Choice(LoopGuard.Stage.PLAIN, TYPED, RewritePolicy.Reason.UNAVAILABLE), choice);
        assertAsk(choice);
    }

    private static void assertFallback(RewritePolicy.Reason reason, FakeService service) {
        AtomicLong clock = new AtomicLong();
        RewritePolicy policy = new RewritePolicy(new RewritePolicyTest.Memory(), service,
                clock::get, clock::addAndGet);
        RewritePolicy.Choice choice = resolve(policy, ID, true, RECENT);
        equal(new RewritePolicy.Choice(LoopGuard.Stage.PACKED, RECENT, reason), choice);
        equal(1L, service.actions.stream().filter("rewrite_enqueue"::equals).count());
        assertAsk(choice);
    }

    private static void assertAsk(RewritePolicy.Choice choice) {
        FollowUpSubmission followUp = new FollowUpSubmission(choice.wire(), TYPED, "parent",
                choice.wire(), choice.stage());
        Map<String, Object> ask = AskRequestBody.build(choice.wire(), followUp, PANES, 2, EPOCH, ID);
        equal(Map.of("action", "ask", "request_id", ID, "request_id_epoch", EPOCH, "panes", PANES,
                "question", choice.wire()), ask);
        equal(TYPED, followUp.display((String) ask.get("question")));
        equal(TYPED, followUp.typed());
    }

    private static RewritePolicy.Reply state(String state) {
        return new RewritePolicy.Reply(ID, state, null, null);
    }

    private static void measureFakeRoundTrip() {
        long[] samples = new long[24];
        for (int index = 0; index < samples.length; index++) {
            FakeService fake = new FakeService(List.of(state("queued"), done(ID, REWRITTEN, "")));
            RewritePolicy policy = new RewritePolicy(new RewritePolicyTest.Memory(), fake,
                    () -> System.nanoTime() / 1_000_000, Thread::sleep);
            long start = System.nanoTime();
            equal(LoopGuard.Stage.REWRITE, resolve(policy, ID, true, RECENT).stage());
            samples[index] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        double median = (samples[11] + samples[12]) / 2_000_000.0;
        double p95 = samples[22] / 1_000_000.0;
        System.out.printf(Locale.ROOT, "Fake rewrite round trip: n=%d p50=%.3f ms p95=%.3f ms%n",
                samples.length, median, p95);
    }

    private static final class FakeService implements RewritePolicy.Service {
        private final List<?> replies;
        private final List<String> actions = new ArrayList<>();
        private final List<Long> deadlines = new ArrayList<>();

        FakeService(List<?> replies) { this.replies = replies; }

        @Override public RewritePolicy.Reply post(Map<String, Object> body, long deadline) throws Exception {
            String action = actions.isEmpty() ? "rewrite_enqueue" : "rewrite_read";
            equal("rewrite_enqueue".equals(action)
                    ? Map.of("action", action, "request_id", ID, "question", TYPED, "context", CONTEXT)
                    : Map.of("action", action, "request_id", ID), body);
            Object reply = replies.get(actions.size());
            actions.add(action);
            deadlines.add(deadline);
            if (reply instanceof Exception failure) throw failure;
            return (RewritePolicy.Reply) reply;
        }
    }
}
