package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Moves an unplugged session to the computer when it links: the question still being answered on the
 * phone is asked again on the computer's ready lanes with the session's earlier turns, and the next
 * question after a phone-only session carries those turns too. A phone answer that already finished
 * is kept and nothing is asked twice.
 */
final class ComputerHandoff {
    /** Earlier turns count as the same session only if the newest one is this recent. */
    static final long SESSION_MS = 30L * 60L * 1000L;

    private ComputerHandoff() {}

    /**
     * The computer lanes to ask the question in flight, or an empty list.
     *
     * @param phoneOpen      a phone lane is still answering this question
     * @param requestedPanes the lanes the question was sent to
     * @param handedOff      the question already handed off, so it is never sent twice
     */
    static List<String> inFlightPanes(boolean computerLive, String question, String handedOff,
                                      boolean phoneOpen, Collection<String> requestedPanes,
                                      List<String> shownPanes, Map<String, Boolean> ready) {
        if (!computerLive || !phoneOpen || question == null || question.isEmpty()
                || question.equals(handedOff) || requestedPanes.isEmpty()) return Collections.emptyList();
        for (String pane : requestedPanes) {
            if (PaneKeys.pc(pane)) return Collections.emptyList(); // the computer already has this question
        }
        List<String> panes = new ArrayList<>();
        for (String pane : shownPanes) {
            if (PaneKeys.pc(pane) && Boolean.TRUE.equals(ready.get(pane))) panes.add(pane);
        }
        return panes;
    }

    /** The newest saved turn of this session, or null when the last turn is older than SESSION_MS. */
    static HistoryStore.Issue sessionAnchor(List<HistoryStore.Issue> issues, long nowWallMs) {
        HistoryStore.Issue newest = null;
        if (issues == null) return null;
        for (HistoryStore.Issue issue : issues) {
            if (newest == null || issue.askedAtMs > newest.askedAtMs) newest = issue;
        }
        if (newest == null || nowWallMs - newest.askedAtMs > SESSION_MS) return null;
        return newest;
    }

    /** The question as sent to the computer: the typed question after the session's earlier turns. */
    static String wire(String typed, HistoryStore.Issue anchor, List<HistoryStore.Issue> issues) {
        if (anchor == null) return typed;
        try {
            return FollowUpContext.pack(typed, FollowUpContext.Source.CHAIN, anchor, "phone", issues,
                    "", Collections.emptyList());
        } catch (IllegalArgumentException tooLong) {
            return typed;
        }
    }

    /** True when this lane's answer is the handed-off question (the service drops carriage returns). */
    static boolean handedOff(String pane, String answerQuestion, Collection<String> panes, String wire) {
        return pane != null && answerQuestion != null && wire != null && !wire.isEmpty()
                && panes.contains(pane) && wire.replace("\r", "").equals(answerQuestion.replace("\r", ""));
    }

    /** The first question after an unplugged session continues it on the computer. */
    static boolean continueSession(boolean computerLive, boolean lastAskUnplugged, boolean followUpOpen) {
        return computerLive && lastAskUnplugged && !followUpOpen;
    }

    /** The lane-state line with the factual "moved" note added once. */
    static String label(String state, String moved) {
        if (state == null || state.isEmpty()) return moved;
        if (state.endsWith(moved)) return state;
        return state + " · " + moved;
    }
}
