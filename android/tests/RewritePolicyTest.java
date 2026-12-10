package os.opos.launcher;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

public final class RewritePolicyTest {
    static final String ID = "1234567812341234abcd123456789abc";
    static final String TYPED = "What about the other setting?";
    static final String REWRITTEN = "How do I change the conversation retention setting?";
    static final String CONTEXT = "Q: What settings are available?\nA: Retention and layout.";
    static final String RECENT = FollowUpContext.withContext(TYPED, CONTEXT);
    static final List<String> EARLIER = List.of("What settings are available?");

    public static void main(String[] args) {
        survivesRecreation();
        breakerAndDeadline();
        System.out.println("RewritePolicyTest: OK");
    }

    private static void survivesRecreation() {
        Memory store = new Memory();
        AtomicLong clock = new AtomicLong();
        RewritePolicy first = policy(store, clock, (body, deadline) -> {
            equal(new RewritePolicy.Choice(LoopGuard.Stage.REWRITE, RECENT, RewritePolicy.Reason.PENDING),
                    store.load(ID));
            return done(ID, REWRITTEN, "Retention and layout were discussed.");
        });
        RewritePolicy.Choice accepted = resolve(first, ID, true, RECENT);
        equal(LoopGuard.Stage.REWRITE, accepted.stage());
        equal(FollowUpContext.withContext(REWRITTEN, "Retention and layout were discussed."), accepted.wire());

        RewritePolicy recreated = policy(store, clock, (body, deadline) -> {
            throw new AssertionError("Re-entered private rewrite after creation of a new policy");
        });
        equal(accepted, resolve(recreated, ID, false, RECENT));
        String interrupted = "2234567812341234abcd123456789abc";
        store.save(interrupted, new RewritePolicy.Choice(LoopGuard.Stage.REWRITE, RECENT,
                RewritePolicy.Reason.PENDING));
        equal(new RewritePolicy.Choice(LoopGuard.Stage.PACKED, RECENT, RewritePolicy.Reason.INTERRUPTED),
                resolve(recreated, interrupted, true, TYPED));
        equal(resolve(recreated, interrupted, false, RECENT), resolve(recreated, interrupted, true, TYPED));
        equal(new RewritePolicy.Choice(LoopGuard.Stage.PLAIN, TYPED, RewritePolicy.Reason.INTERRUPTED),
                resolve(recreated, "3234567812341234abcd123456789abc", false, TYPED));
    }

    private static void breakerAndDeadline() {
        AtomicLong clock = new AtomicLong(50);
        AtomicLong enqueues = new AtomicLong();
        RewritePolicy policy = policy(new Memory(), clock, (body, deadline) -> {
            String id = (String) body.get("request_id");
            return switch ((String) body.get("action")) {
                case "rewrite_enqueue" -> {
                    equal(clock.get() + 8_000, deadline);
                    long enqueue = enqueues.incrementAndGet();
                    yield enqueue == 1 ? new RewritePolicy.Reply(id, "failed", null, null)
                            : enqueue == 2 ? new RewritePolicy.Reply(id, "queued", null, null)
                            : done(id, REWRITTEN, "");
                }
                case "rewrite_read" -> {
                    clock.set(deadline);
                    yield done(id, REWRITTEN, "Late");
                }
                default -> throw new AssertionError(body);
            };
        });
        equal(RewritePolicy.Reason.SERVICE_FAILURE, resolve(policy, ID, true, RECENT).reason());
        equal(RewritePolicy.Reason.DEADLINE, resolve(policy, "2" + ID.substring(1), true, RECENT).reason());
        clock.addAndGet(59_999);
        equal(RewritePolicy.Reason.BREAKER_OPEN, resolve(policy, "3" + ID.substring(1), true, RECENT).reason());
        equal(2L, enqueues.get());
        clock.incrementAndGet();
        equal(LoopGuard.Stage.REWRITE, resolve(policy, "4" + ID.substring(1), true, RECENT).stage());
        equal(3L, enqueues.get());
    }

    static RewritePolicy policy(RewritePolicy.Store store, AtomicLong clock, Exchange exchange) {
        return new RewritePolicy(store, exchange::post, clock::get, clock::addAndGet);
    }

    static RewritePolicy.Choice resolve(RewritePolicy policy, String id, boolean mayStart, String recent) {
        return policy.resolve(id, mayStart, true, TYPED, new FollowUpContext.Packs(recent, CONTEXT, EARLIER));
    }

    static RewritePolicy.Reply done(String id, String question, String summary) {
        return new RewritePolicy.Reply(id, "done", question, summary);
    }

    static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }

    interface Exchange {
        RewritePolicy.Reply post(Map<String, Object> body, long deadline) throws Exception;
    }

    static final class Memory implements RewritePolicy.Store {
        private final Map<String, RewritePolicy.Choice> choices = new HashMap<>();

        @Override public RewritePolicy.Choice load(String id) {
            return choices.get(id);
        }

        @Override public boolean save(String id, RewritePolicy.Choice choice) {
            choices.put(id, choice);
            return true;
        }
    }
}
