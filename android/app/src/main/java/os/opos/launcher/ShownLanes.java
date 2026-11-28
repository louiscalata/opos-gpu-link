package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * The header line and the Send/Stop button read the same lanes the user sees as cards.
 * A lane the service still lists but the screen does not show (not selected, hidden by the
 * phone model gate, or left out of the pinned set for this question) cannot keep the page in
 * "Streaming…" or keep Stop on screen after every card has ended.
 */
final class ShownLanes {
    private ShownLanes() {}

    /** Cards on screen, in screen order, that the latest snapshot still lists. */
    static List<String> of(List<String> cardOrder, Collection<String> listed) {
        List<String> result = new ArrayList<>();
        if (cardOrder == null || listed == null) return result;
        for (String pane : cardOrder) {
            if (listed.contains(pane) && !result.contains(pane)) result.add(pane);
        }
        return result;
    }

    /** True when a shown lane is writing its answer now. */
    static boolean streaming(List<String> shown, Map<String, String> states) {
        return streaming(shown, states, null);
    }

    /**
     * True when a shown card displays an answer that is being written now. A card whose
     * answer-visibility checks hide the answer (for example "Not asked this time") does not
     * count, even if its lane is answering. A null {@code displayed} treats every card as
     * displaying its answer.
     */
    static boolean streaming(List<String> shown, Map<String, String> states,
                             Map<String, Boolean> displayed) {
        if (shown == null || states == null) return false;
        for (String pane : shown) {
            if (displayed != null && !Boolean.TRUE.equals(displayed.get(pane))) continue;
            if ("answering".equals(states.get(pane))) return true;
        }
        return false;
    }

    /** True when a shown lane still holds open work that blocks a new Send. */
    static boolean anyBlocking(List<String> shown, Map<String, Boolean> blocking) {
        if (shown == null || blocking == null) return false;
        for (String pane : shown) {
            if (Boolean.TRUE.equals(blocking.get(pane))) return true;
        }
        return false;
    }

    /**
     * Stop stays whenever a shown lane holds open work (answering, queued, loading, paused or
     * waiting for its ID). Only when every open lane is off screen does Send come back, and
     * then only if a selected, ready lane has no open work; otherwise Stop stays, since Send
     * would have nowhere to go. Stop always cancels every open answer.
     */
    static boolean composerStop(List<String> shown, Collection<String> listed,
                                Collection<String> selected, Map<String, Boolean> ready,
                                Map<String, Boolean> blocking) {
        if (listed == null || blocking == null) return false;
        if (anyBlocking(shown, blocking)) return true;
        boolean anyOpen = false;
        for (String pane : listed) {
            if (Boolean.TRUE.equals(blocking.get(pane))) anyOpen = true;
        }
        if (!anyOpen) return false;
        if (selected == null || ready == null) return true;
        for (String pane : selected) {
            if (listed.contains(pane) && Boolean.TRUE.equals(ready.get(pane))
                    && !Boolean.TRUE.equals(blocking.get(pane))) {
                return false;
            }
        }
        return true;
    }

    /**
     * The end state of the latest question across the requested lanes that are shown.
     * Each shown requested lane must carry the answer ID this question was given; lanes the
     * user cannot see are left out. NONE when no requested lane is shown.
     */
    static AnswerOutcome.Result outcome(Collection<String> requested, List<String> shown,
                                        Map<String, String> answerIds,
                                        Map<String, String> requestIds,
                                        Map<String, String> states) {
        if (requested == null || requested.isEmpty() || shown == null) {
            return AnswerOutcome.Result.NONE;
        }
        List<String> ended = new ArrayList<>();
        for (String pane : shown) {
            if (!requested.contains(pane)) continue;
            String id = answerIds == null ? null : answerIds.get(pane);
            String expected = requestIds == null ? null : requestIds.get(pane);
            if (id == null || id.isEmpty() || !id.equals(expected)) {
                return AnswerOutcome.Result.NONE;
            }
            ended.add(states == null ? null : states.get(pane));
        }
        return AnswerOutcome.terminal(ended);
    }
}
