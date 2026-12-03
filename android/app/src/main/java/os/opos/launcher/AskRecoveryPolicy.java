package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Local-only Send gating. An uncertain POST cannot be made safe by repeating it. */
final class AskRecoveryPolicy {
    static boolean retrySibling(String requestId, String question, double asked,
            String siblingRequestId, String siblingQuestion, double siblingAsked) {
        if (!requestId.isEmpty()) return requestId.equals(siblingRequestId);
        return siblingRequestId.isEmpty() && question.equals(siblingQuestion)
                && asked > 0 && siblingAsked > 0 && Math.abs(asked - siblingAsked) <= 1;
    }

    static final long ID_WAIT_MS = 20_000;

    enum AskKind { SEND, RETRY }
    enum Next { POST, BIND, HOLD }

    static final class Answer {
        final String id, question, state, requestId;
        final double asked;

        Answer(String id, String question, double asked, String state) {
            this(id, question, asked, state, "");
        }

        Answer(String id, String question, double asked, String state, String requestId) {
            this.id = id == null ? "" : id;
            this.question = question == null ? "" : question;
            this.asked = asked;
            this.state = state == null ? "" : state;
            this.requestId = requestId == null ? "" : requestId;
        }
    }

    static final class Attempt {
        final String question;
        final String requestId;
        final Map<String, Answer> before;

        Attempt(String question, List<String> requested, Map<String, Answer> before) {
            this(question, requested, before, "");
        }

        Attempt(String question, List<String> requested, Map<String, Answer> before,
                String requestId) {
            if (question == null || question.isEmpty() || requested == null
                    || requested.isEmpty() || before == null) {
                throw new IllegalArgumentException("Incomplete ask baseline");
            }
            this.question = question;
            if (requestId == null || (!requestId.isEmpty() && !requestId.matches("[0-9a-f]{32}"))) {
                throw new IllegalArgumentException("Invalid request identifier");
            }
            this.requestId = requestId;
            Map<String, Answer> copied = new LinkedHashMap<>();
            for (String pane : requested) {
                if (pane == null || copied.containsKey(pane) || !before.containsKey(pane)
                        || before.get(pane) == null) {
                    throw new IllegalArgumentException("Incomplete requested pane");
                }
                copied.put(pane, before.get(pane));
            }
            this.before = Collections.unmodifiableMap(copied);
        }
    }

    static final class Decision {
        final Next next;
        final List<String> advancedPanes;
        final boolean complete;

        private Decision(Next next, List<String> advancedPanes, boolean complete) {
            this.next = next;
            this.advancedPanes = Collections.unmodifiableList(advancedPanes);
            this.complete = complete;
        }
    }

    private static final class IdlessOpen {
        final String question;
        final double asked;
        final long firstSeenMs;

        IdlessOpen(String question, double asked, long firstSeenMs) {
            this.question = question;
            this.asked = asked;
            this.firstSeenMs = firstSeenMs;
        }
    }

    private final Map<String, IdlessOpen> firstSeenIdlessOpen = new HashMap<>();
    private Attempt uncertain;
    private boolean unknownUncertain;

    boolean blocksOpen(String pane, boolean open, String id,
                       String question, double asked, long elapsedMs) {
        if (!open || (id != null && !id.isEmpty())) {
            firstSeenIdlessOpen.remove(pane);
            return open;
        }
        String currentQuestion = question == null ? "" : question;
        IdlessOpen observed = firstSeenIdlessOpen.get(pane);
        if (observed == null || elapsedMs < observed.firstSeenMs
                || !currentQuestion.equals(observed.question)
                || Double.compare(asked, observed.asked) != 0) {
            observed = new IdlessOpen(currentQuestion, asked, elapsedMs);
            firstSeenIdlessOpen.put(pane, observed);
        }
        return elapsedMs - observed.firstSeenMs < ID_WAIT_MS;
    }

    void markUncertain(Attempt attempt) {
        uncertain = attempt;
        unknownUncertain = false;
    }

    void restoreUnknownUncertain() {
        uncertain = null;
        unknownUncertain = true;
    }

    void syncUnknownMarker(boolean markerPresent) {
        if (uncertain == null) unknownUncertain = markerPresent;
    }

    boolean unresolved() {
        return uncertain != null || unknownUncertain;
    }

    boolean unknownUncertain() {
        return unknownUncertain;
    }

    boolean expiredUnknown(long wallMs, long submittedAtWallMs) {
        return unknownUncertain && submittedAtWallMs > 0 && wallMs >= submittedAtWallMs
                && wallMs - submittedAtWallMs >= ID_WAIT_MS;
    }

    Decision beforeAsk(AskKind kind, Map<String, Answer> fresh, boolean usable) {
        if (kind == null) throw new IllegalArgumentException("Ask kind required");
        // An ordinary Send and Try again have the same duplicate-POST boundary.
        if (!unresolved()) return new Decision(Next.POST, Collections.emptyList(), false);
        if (!usable || fresh == null || uncertain == null) {
            return new Decision(Next.HOLD, Collections.emptyList(), false);
        }
        List<String> advanced = new ArrayList<>();
        for (Map.Entry<String, Answer> entry : uncertain.before.entrySet()) {
            Answer previous = entry.getValue();
            Answer current = fresh.get(entry.getKey());
            if (current != null && !current.id.isEmpty()
                    && !current.id.equals(previous.id)
                    && (uncertain.requestId.isEmpty()
                    ? uncertain.question.equals(current.question)
                        && Double.isFinite(current.asked) && current.asked > 0
                        && current.asked >= previous.asked && !current.state.isEmpty()
                    : uncertain.requestId.equals(current.requestId))) {
                advanced.add(entry.getKey());
            }
        }
        boolean identifiedRequest = !uncertain.requestId.isEmpty() && !advanced.isEmpty();
        return advanced.isEmpty()
                ? new Decision(Next.HOLD, advanced, false)
                : new Decision(Next.BIND, advanced,
                        identifiedRequest || advanced.size() == uncertain.before.size());
    }

    boolean expiredWithoutStart(Map<String, Answer> fresh, boolean usable,
                                long elapsedMs, long submittedAtElapsedMs,
                                long wallMs, long submittedAtWallMs) {
        boolean elapsedExpired = submittedAtElapsedMs > 0 && elapsedMs >= submittedAtElapsedMs
                && elapsedMs - submittedAtElapsedMs >= ID_WAIT_MS;
        boolean wallExpired = submittedAtWallMs > 0 && wallMs >= submittedAtWallMs
                && wallMs - submittedAtWallMs >= ID_WAIT_MS;
        if (!usable || fresh == null || uncertain == null || (!elapsedExpired && !wallExpired)) {
            return false;
        }
        for (Map.Entry<String, Answer> entry : uncertain.before.entrySet()) {
            Answer current = fresh.get(entry.getKey());
            if (current != null && !current.id.isEmpty()
                    && !current.id.equals(entry.getValue().id)
                    && (uncertain.requestId.isEmpty()
                    ? uncertain.question.equals(current.question)
                        && Double.isFinite(current.asked) && current.asked > 0
                        && current.asked >= entry.getValue().asked
                    : uncertain.requestId.equals(current.requestId))) {
                return false;
            }
        }
        return true;
    }

    void resolve() {
        uncertain = null;
        unknownUncertain = false;
    }

    /** Add newly confirmed panes without replacing an answer already bound to this ask. */
    static boolean bindAdvanced(Map<String, String> ids, Map<String, Long> starts,
                                Map<String, Answer> fresh, List<String> advanced,
                                long startedAtMs) {
        boolean changed = false;
        for (String pane : advanced) {
            Answer answer = fresh.get(pane);
            if (answer != null && !answer.id.isEmpty() && !ids.containsKey(pane)) {
                ids.put(pane, answer.id);
                if (startedAtMs > 0) starts.put(answer.id, startedAtMs);
                changed = true;
            }
        }
        return changed;
    }

    void resetLocal() {
        resolve();
        // Keep observed ID-less ages. Reset must not restart their 20 s Send block.
    }
}
