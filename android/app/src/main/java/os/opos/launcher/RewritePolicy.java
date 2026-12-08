package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

final class RewritePolicy {
    private static final long POLL_MS = 100;

    enum Reason { PENDING, NONE, UNAVAILABLE, BREAKER_OPEN, DEADLINE, SERVICE_FAILURE, INVALID_RESULT,
        INTERRUPTED, STORAGE }

    record Choice(LoopGuard.Stage stage, String wire, Reason reason) {}

    record Reply(String requestId, String state, String question, String summary) {}

    interface Store {
        Choice load(String id);
        boolean save(String id, Choice choice);
    }

    interface Service {
        Reply post(Map<String, Object> body, long deadline) throws Exception;
        default void cancel(String id) {}
    }

    interface Pause {
        void sleep(long millis) throws InterruptedException;
    }

    private final Store store;
    private final Service service;
    private final LongSupplier clock;
    private final Pause pause;
    private final LoopGuard.RewriteBreaker breaker;

    RewritePolicy(Store store, Service service, LongSupplier clock, Pause pause) {
        this.store = store;
        this.service = service;
        this.clock = clock;
        this.pause = pause;
        breaker = new LoopGuard.RewriteBreaker(clock);
    }

    static Map<String, Object> action(String name, String id) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", name);
        body.put("request_id", id);
        return body;
    }

    synchronized Choice resolve(String id, boolean mayStart, boolean requestIds,
                                String typed, FollowUpContext.Packs packs) {
        Choice saved = store.load(id);
        if (saved != null && saved.reason() != Reason.PENDING) return saved;
        String recent = saved == null || saved.wire().isEmpty() ? packs.recentWire() : saved.wire();
        if (saved != null || !mayStart) return saveFallback(id, typed, recent, Reason.INTERRUPTED);
        if (!requestIds) return saveFallback(id, typed, recent, Reason.UNAVAILABLE);
        if (!store.save(id, new Choice(LoopGuard.Stage.REWRITE, recent, Reason.PENDING))) {
            return saveFallback(id, typed, recent, Reason.STORAGE);
        }

        LoopGuard.RewriteAttempt attempt = breaker.start(id);
        if (!attempt.canRewrite()) return saveFallback(id, typed, recent, Reason.BREAKER_OPEN);
        Reason reason;
        try {
            Map<String, Object> enqueue = action("rewrite_enqueue", id);
            enqueue.put("question", typed);
            enqueue.put("context", packs.context());
            Reply reply = service.post(enqueue, attempt.deadline());
            while (attempt.canRewrite() && matching(id, reply) && pending(reply)) {
                pause.sleep(Math.min(POLL_MS, Math.max(0L, attempt.deadline() - clock.getAsLong())));
                if (!attempt.canRewrite()) break;
                reply = service.post(action("rewrite_read", id), attempt.deadline());
            }
            if (!attempt.canRewrite()) {
                reason = Reason.DEADLINE;
            } else if (!matching(id, reply)) {
                reason = Reason.INVALID_RESULT;
            } else if ("done".equals(reply.state())) {
                if (reply.question() != null && reply.summary() != null) {
                    String question = reply.question().trim();
                    String summary = reply.summary().trim();
                    String wire = FollowUpContext.withContext(question, summary);
                    if (wire.getBytes(StandardCharsets.UTF_8).length <= 4096
                            && attempt.complete(typed, question, summary, packs.earlier())) {
                        Choice accepted = new Choice(LoopGuard.Stage.REWRITE, wire, Reason.NONE);
                        if (store.save(id, accepted)) return accepted;
                        return saveFallback(id, typed, recent, Reason.STORAGE);
                    }
                }
                reason = clock.getAsLong() >= attempt.deadline() ? Reason.DEADLINE : Reason.INVALID_RESULT;
            } else {
                reason = switch (reply.state()) {
                    case "unavailable" -> Reason.UNAVAILABLE;
                    case "expired" -> Reason.DEADLINE;
                    case "failed", "cancelled", "missing" -> Reason.SERVICE_FAILURE;
                    default -> Reason.INVALID_RESULT;
                };
            }
        } catch (TimeoutException timeout) {
            reason = Reason.DEADLINE;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            reason = Reason.INTERRUPTED;
        } catch (Exception failed) {
            reason = attempt.canRewrite() ? Reason.SERVICE_FAILURE : Reason.DEADLINE;
        }
        attempt.fallback();
        if (reason == Reason.DEADLINE || reason == Reason.INVALID_RESULT
                || reason == Reason.INTERRUPTED || reason == Reason.SERVICE_FAILURE) {
            service.cancel(id);
        }
        return saveFallback(id, typed, recent, reason);
    }

    private Choice saveFallback(String id, String typed, String wire, Reason reason) {
        Choice fallback = new Choice(typed.equals(wire) ? LoopGuard.Stage.PLAIN : LoopGuard.Stage.PACKED,
                wire, reason);
        store.save(id, fallback);
        return fallback;
    }

    private static boolean matching(String id, Reply reply) {
        return reply != null && id.equals(reply.requestId()) && reply.state() != null;
    }

    private static boolean pending(Reply reply) {
        return "queued".equals(reply.state()) || "running".equals(reply.state());
    }
}
