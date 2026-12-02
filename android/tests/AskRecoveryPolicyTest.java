package os.opos.launcher;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public final class AskRecoveryPolicyTest {
    public static void main(String[] args) {
        if (AskRecoveryPolicy.retrySibling("first", "same", 10, "second", "same", 10)
                || !AskRecoveryPolicy.retrySibling("first", "same", 10, "first", "same", 12)
                || !AskRecoveryPolicy.retrySibling("", "same", 10, "", "same", 11)
                || AskRecoveryPolicy.retrySibling("", "same", 10, "", "same", 40)
                || AskRecoveryPolicy.retrySibling("", "same", 10, "first", "same", 10)) {
            throw new AssertionError("Retry adopted a row from another Ask");
        }
        idlessStartupAndExpiry();
        acceptedAfterTimeout();
        oldIdSameQuestionIsNotAnAcknowledgement();
        partialAcceptanceAndReset();
        offlineAndLockedSnapshots();
        retryAndOrdinarySendShareTheGate();
        unknownMarkerFollowsCompletion();
        requestIdentityDistinguishesIdenticalQuestions();
        foldFailureExpiresWithoutSend();
        stopThenSendDoesNotInheritRecovery();
        System.out.println("AskRecoveryPolicyTest: OK");
    }

    private static void requestIdentityDistinguishesIdenticalQuestions() {
        String ours = "a1".repeat(16), other = "b2".repeat(16);
        Map<String, AskRecoveryPolicy.Answer> before = answers("old", "same", 10, "done");
        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        policy.markUncertain(new AskRecoveryPolicy.Attempt("same", Arrays.asList("phone"), before, ours));
        Map<String, AskRecoveryPolicy.Answer> fresh = new HashMap<>();
        fresh.put("phone", new AskRecoveryPolicy.Answer("new", "same", 11, "done", other));
        equal(AskRecoveryPolicy.Next.HOLD,
                policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).next);
        fresh.put("phone", new AskRecoveryPolicy.Answer("new", "same", 11, "done"));
        equal(AskRecoveryPolicy.Next.HOLD,
                policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).next);
        fresh.put("phone", new AskRecoveryPolicy.Answer("new", "same", 11, "done", ours));
        check(policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).complete);
        fresh.put("phone", new AskRecoveryPolicy.Answer("new", "cleaned", 11, "done", ours));
        check(policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).complete);
        fresh.put("phone", new AskRecoveryPolicy.Answer("new", "same", 9, "done", ours));
        check(policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).complete);
        fresh.put("phone", new AskRecoveryPolicy.Answer("old", "same", 9, "done", ours));
        equal(AskRecoveryPolicy.Next.HOLD,
                policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).next);
        fresh.put("phone", new AskRecoveryPolicy.Answer("new", "cleaned", 11, "done", other));
        equal(AskRecoveryPolicy.Next.HOLD,
                policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND, fresh, true).next);
        try {
            new AskRecoveryPolicy.Attempt("same", Arrays.asList("phone"), before, "bad");
            throw new AssertionError("Invalid identifier accepted");
        } catch (IllegalArgumentException expected) {
            // Malformed identifiers must not silently fall back to matching by question.
        }
    }

    private static void foldFailureExpiresWithoutSend() {
        String requestId = "c3".repeat(16);
        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        Map<String, AskRecoveryPolicy.Answer> before = answers("old", "previous", 10, "done");
        policy.markUncertain(new AskRecoveryPolicy.Attempt("folded draft",
                Arrays.asList("phone"), before, requestId));
        Map<String, AskRecoveryPolicy.Answer> fresh = answers("old", "previous", 10, "done");
        check(!policy.expiredWithoutStart(fresh, false, 30_000, 1_000, 50_000, 30_000));
        check(!policy.expiredWithoutStart(fresh, true, 20_999, 1_000, 49_999, 30_000));
        check(policy.expiredWithoutStart(fresh, true, 21_000, 1_000, 50_000, 30_000));
        check(policy.expiredWithoutStart(fresh, true, 1_000, 0, 50_000, 30_000));
        policy.resolve();
        equal(AskRecoveryPolicy.Next.POST, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, fresh, true).next);
    }

    private static void stopThenSendDoesNotInheritRecovery() {
        String requestId = "d4".repeat(16);
        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        policy.markUncertain(new AskRecoveryPolicy.Attempt("first", Arrays.asList("phone"),
                answers("old", "first", 10, "done"), requestId));
        Map<String, AskRecoveryPolicy.Answer> accepted = new HashMap<>();
        accepted.put("phone", new AskRecoveryPolicy.Answer(
                "new", "first", 11, "answering", requestId));
        AskRecoveryPolicy.Decision started = policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, accepted, true);
        check(started.complete);
        policy.resolve(); // Stop settles this accepted answer; it does not retain the Send gate.
        equal(AskRecoveryPolicy.Next.POST, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, accepted, true).next);
    }

    private static void idlessStartupAndExpiry() {
        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        check(policy.blocksOpen("g1", true, "", "first", 1, 1_000));
        check(policy.blocksOpen("g1", true, "", "first", 1, 20_999));
        check(!policy.blocksOpen("g1", true, "", "first", 1, 21_000));
        policy.resetLocal();
        check(!policy.blocksOpen("g1", true, "", "first", 1, 21_001));
        check(policy.blocksOpen("g1", true, "", "second", 2, 21_002));
        check(policy.blocksOpen("g1", false, "", "second", 2, 21_003) == false);
        check(policy.blocksOpen("g1", true, "", "second", 2, 21_004));
        check(policy.blocksOpen("gpu", true, "id-1", "x", 1, 21_004));
        check(!policy.blocksOpen("gpu", false, "id-1", "x", 1, 21_005));
    }

    private static void acceptedAfterTimeout() {
        AskRecoveryPolicy policy = pending("old", "same", 10, "done");
        Map<String, AskRecoveryPolicy.Answer> fresh = answers(
                "new", "same", 11, "answering");
        AskRecoveryPolicy.Decision decision = policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, fresh, true);
        equal(AskRecoveryPolicy.Next.BIND, decision.next);
        equal(Arrays.asList("phone"), decision.advancedPanes);
        check(decision.complete);
        policy.resolve();
        equal(AskRecoveryPolicy.Next.POST, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, fresh, true).next);
    }

    private static void oldIdSameQuestionIsNotAnAcknowledgement() {
        AskRecoveryPolicy policy = pending("old", "same", 10, "done");
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND,
                answers("old", "same", 10, "done"), true).next);
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.RETRY,
                answers("old", "same", 12, "answering"), true).next);
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND,
                answers("new", "different", 12, "answering"), true).next);
    }

    private static void partialAcceptanceAndReset() {
        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        Map<String, AskRecoveryPolicy.Answer> before = new HashMap<>();
        before.put("phone", answer("old-p", "same", 10, "done"));
        before.put("gpu", answer("old-g", "same", 10, "done"));
        policy.markUncertain(new AskRecoveryPolicy.Attempt(
                "same", Arrays.asList("phone", "gpu"), before));
        Map<String, AskRecoveryPolicy.Answer> fresh = new HashMap<>();
        fresh.put("phone", answer("new-p", "same", 11, "done"));
        fresh.put("gpu", answer("old-g", "same", 10, "done"));
        AskRecoveryPolicy.Decision partial = policy.beforeAsk(
                AskRecoveryPolicy.AskKind.RETRY, fresh, true);
        equal(AskRecoveryPolicy.Next.BIND, partial.next);
        equal(Arrays.asList("phone"), partial.advancedPanes);
        check(!partial.complete);
        check(policy.unresolved());
        fresh.put("gpu", answer("stale-g", "same", 9, "answering"));
        AskRecoveryPolicy.Decision stale = policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, fresh, true);
        equal(Arrays.asList("phone"), stale.advancedPanes);
        check(!stale.complete);
        fresh.put("gpu", answer("new-g", "same", 12, "answering"));
        AskRecoveryPolicy.Decision complete = policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, fresh, true);
        equal(Arrays.asList("phone", "gpu"), complete.advancedPanes);
        check(complete.complete);
        Map<String, String> bound = new HashMap<>();
        bound.put("phone", "new-p");
        Map<String, Long> starts = new HashMap<>();
        check(AskRecoveryPolicy.bindAdvanced(bound, starts, fresh, complete.advancedPanes, 100));
        equal("new-p", bound.get("phone"));
        equal("new-g", bound.get("gpu"));
        equal(Long.valueOf(100), starts.get("new-g"));
        fresh.put("gpu", answer("unrelated", "same", 14, "answering"));
        check(!AskRecoveryPolicy.bindAdvanced(bound, starts, fresh, complete.advancedPanes, 100));
        equal("new-g", bound.get("gpu"));
        Map<String, String> unknownTime = new HashMap<>();
        Map<String, Long> noStarts = new HashMap<>();
        check(AskRecoveryPolicy.bindAdvanced(unknownTime, noStarts, fresh,
                Arrays.asList("gpu"), 0));
        check(noStarts.isEmpty());
        policy.resetLocal();
        check(!policy.unresolved());
        equal(AskRecoveryPolicy.Next.POST, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.RETRY, fresh, true).next);
    }

    private static void offlineAndLockedSnapshots() {
        AskRecoveryPolicy policy = pending("old", "same", 10, "done");
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND, null, false).next);
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.SEND,
                answers("new", "same", 11, "done"), false).next);
        policy.restoreUnknownUncertain();
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(
                AskRecoveryPolicy.AskKind.RETRY,
                answers("new", "same", 11, "done"), true).next);
    }

    private static void retryAndOrdinarySendShareTheGate() {
        AskRecoveryPolicy policy = pending("old", "same", 10, "failed");
        Map<String, AskRecoveryPolicy.Answer> unchanged =
                answers("old", "same", 10, "failed");
        for (AskRecoveryPolicy.AskKind kind : AskRecoveryPolicy.AskKind.values()) {
            equal(AskRecoveryPolicy.Next.HOLD,
                    policy.beforeAsk(kind, unchanged, true).next);
        }
        policy.resetLocal();
        for (AskRecoveryPolicy.AskKind kind : AskRecoveryPolicy.AskKind.values()) {
            equal(AskRecoveryPolicy.Next.POST,
                    policy.beforeAsk(kind, unchanged, true).next);
        }
    }

    private static void unknownMarkerFollowsCompletion() {
        AskRecoveryPolicy replacement = new AskRecoveryPolicy();
        replacement.syncUnknownMarker(true);
        check(replacement.unresolved());
        check(!replacement.expiredUnknown(19_999, 0));
        check(replacement.expiredUnknown(21_000, 1_000));
        replacement.syncUnknownMarker(false);
        check(!replacement.unresolved());

        AskRecoveryPolicy known = pending("old", "same", 10, "answering");
        known.syncUnknownMarker(false);
        check(known.unresolved());
    }

    private static AskRecoveryPolicy pending(String id, String question,
                                             double asked, String state) {
        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        policy.markUncertain(new AskRecoveryPolicy.Attempt(question,
                Arrays.asList("phone"), answers(id, question, asked, state)));
        return policy;
    }

    private static Map<String, AskRecoveryPolicy.Answer> answers(
            String id, String question, double asked, String state) {
        Map<String, AskRecoveryPolicy.Answer> answers = new HashMap<>();
        answers.put("phone", answer(id, question, asked, state));
        return answers;
    }

    private static AskRecoveryPolicy.Answer answer(
            String id, String question, double asked, String state) {
        return new AskRecoveryPolicy.Answer(id, question, asked, state);
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
