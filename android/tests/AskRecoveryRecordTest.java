package os.opos.launcher;

import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

public final class AskRecoveryRecordTest {
    public static void main(String[] args) throws Exception {
        Map<String, AskRecoveryPolicy.Answer> before = new HashMap<>();
        before.put("phone", new AskRecoveryPolicy.Answer("old-p", "older", 10, "done"));
        before.put("gpu", new AskRecoveryPolicy.Answer("old-g", "older", 12, "failed"));
        String requestId = "a1".repeat(16);
        AskRecoveryPolicy.Attempt attempt = new AskRecoveryPolicy.Attempt(
                "Why?", Arrays.asList("phone", "gpu"), before, requestId);
        AskRecoveryRecord initial = new AskRecoveryRecord(attempt, 123, 456, 7, true, 987);
        String stored = initial.encode();
        AskRecoveryRecord restored = AskRecoveryRecord.decode(stored);
        equal(123L, restored.startedAtMs);
        equal(456L, restored.submittedAtWallMs);
        equal(7, restored.bootCount);
        equal(true, restored.retrying);
        equal(true, restored.matchesInstallation(987));
        equal(false, restored.matchesInstallation(988));
        equal(false, restored.matchesInstallation(0));
        equal(requestId, restored.attempt.requestId);
        equal("old-p", restored.attempt.before.get("phone").id);
        equal("", restored.attempt.before.get("gpu").question);

        AskRecoveryPolicy policy = new AskRecoveryPolicy();
        policy.markUncertain(restored.attempt);
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND,
                before, true).next);
        Map<String, AskRecoveryPolicy.Answer> unrelated = new HashMap<>();
        unrelated.put("phone", new AskRecoveryPolicy.Answer("new-p", "another question", 11, "done"));
        unrelated.put("gpu", new AskRecoveryPolicy.Answer("new-g", "another question", 13, "done"));
        equal(AskRecoveryPolicy.Next.HOLD, policy.beforeAsk(AskRecoveryPolicy.AskKind.SEND,
                unrelated, true).next);
        Map<String, AskRecoveryPolicy.Answer> current = new HashMap<>();
        current.put("phone", new AskRecoveryPolicy.Answer("new-p", "Why?", 11, "done", requestId));
        current.put("gpu", new AskRecoveryPolicy.Answer("old-g", "older", 12, "failed"));
        AskRecoveryPolicy.Decision partial = policy.beforeAsk(AskRecoveryPolicy.AskKind.RETRY,
                current, true);
        equal(AskRecoveryPolicy.Next.BIND, partial.next);
        equal(true, partial.complete);
        current.put("gpu", new AskRecoveryPolicy.Answer("new-g", "Why?", 13, "answering", requestId));
        equal(true, policy.beforeAsk(AskRecoveryPolicy.AskKind.RETRY, current, true).complete);

        current.put("gpu", new AskRecoveryPolicy.Answer("new-g", "Why?", 13, "answering", "b2".repeat(16)));
        equal(true, policy.beforeAsk(AskRecoveryPolicy.AskKind.RETRY, current, true).complete);

        invalid("not base64!");
        invalid(stored.substring(0, stored.length() - 4));
        byte[] wrongVersion = Base64.getDecoder().decode(stored);
        wrongVersion[3] = 4;
        invalid(Base64.getEncoder().encodeToString(wrongVersion));
        byte[] versionThree = Base64.getDecoder().decode(stored);
        byte[] versionTwo = Arrays.copyOf(versionThree, versionThree.length - 8);
        versionTwo[3] = 2;
        AskRecoveryRecord previous = AskRecoveryRecord.decode(Base64.getEncoder().encodeToString(versionTwo));
        equal(requestId, previous.attempt.requestId);
        equal(false, previous.matchesInstallation(987));
        int questionEnd = 6 + ((versionTwo[4] & 255) << 8) + (versionTwo[5] & 255);
        int requestEnd = questionEnd + 2 + ((versionTwo[questionEnd] & 255) << 8)
                + (versionTwo[questionEnd + 1] & 255);
        byte[] versionOne = new byte[versionTwo.length - (requestEnd - questionEnd)];
        System.arraycopy(versionTwo, 0, versionOne, 0, questionEnd);
        System.arraycopy(versionTwo, requestEnd, versionOne, questionEnd, versionTwo.length - requestEnd);
        versionOne[3] = 1;
        AskRecoveryRecord legacy = AskRecoveryRecord.decode(Base64.getEncoder().encodeToString(versionOne));
        equal("", legacy.attempt.requestId);
        equal(false, legacy.matchesInstallation(987));
        byte[] trailing = Arrays.copyOf(Base64.getDecoder().decode(stored),
                Base64.getDecoder().decode(stored).length + 1);
        invalid(Base64.getEncoder().encodeToString(trailing));
        invalid("A".repeat(100_001));
        Map<String, AskRecoveryPolicy.Answer> bad = new HashMap<>();
        bad.put("phone", new AskRecoveryPolicy.Answer("old", "", Double.NaN, ""));
        AskRecoveryPolicy.Attempt badTime = new AskRecoveryPolicy.Attempt(
                "Why?", Arrays.asList("phone"), bad);
        invalidAttempt(badTime);
        SendState refused = new SendState();
        SendState.Decision decision = refused.admit(new SendState.Marker() {
            @Override public boolean unresolved() { return false; }
            @Override public boolean commitUnresolved() {
                try {
                    new AskRecoveryRecord(badTime, 1, 1, 1, false).encode();
                    return true;
                } catch (IOException invalid) {
                    return false;
                }
            }
            @Override public void clearUnresolved() { }
        }, "Why?");
        equal(SendState.Decision.SAVE_FAILED, decision);
        equal(SendState.Notice.NOT_SENT, refused.notice());
        bad.put("phone", new AskRecoveryPolicy.Answer("x".repeat(16_385), "", 0, ""));
        invalidAttempt(new AskRecoveryPolicy.Attempt("Why?", Arrays.asList("phone"), bad));
        bad.clear();
        bad.put("not-a-pane", new AskRecoveryPolicy.Answer("old", "", 0, ""));
        invalidAttempt(new AskRecoveryPolicy.Attempt("Why?", Arrays.asList("not-a-pane"), bad));
        System.out.println("AskRecoveryRecordTest: OK");
    }

    private static void invalidAttempt(AskRecoveryPolicy.Attempt attempt) throws Exception {
        try {
            new AskRecoveryRecord(attempt, 1, 1, 1, false).encode();
            throw new AssertionError("Invalid baseline accepted");
        } catch (IOException expected) {
            // The caller must refuse admission when the baseline cannot be saved.
        }
    }

    private static void invalid(String encoded) throws Exception {
        try {
            AskRecoveryRecord.decode(encoded);
            throw new AssertionError("Invalid record accepted");
        } catch (IOException expected) {
            // A corrupt record must not make an unresolved ask safe to resend.
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(expected + " != " + actual);
        }
    }
}
