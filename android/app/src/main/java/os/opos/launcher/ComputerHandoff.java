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

    /** One computer lane's answer, as the service reports it. */
    static final class Answer {
        final String pane;
        final String id;
        final String question;
        final String state;
        final String text;

        Answer(String pane, String id, String question, String state, String text) {
            this.pane = pane;
            this.id = id;
            this.question = question;
            this.state = state;
            this.text = text;
        }
    }

    /**
     * The handed-off computer answers to stop because the phone already finished this question:
     * every phone lane is done, the answer is still open with no text yet, and its lane was not
     * stopped before (a Retry on a stopped lane is the person's own and stays). A computer answer
     * that started writing stays.
     */
    static List<Answer> duplicatesToStop(boolean phoneOpen, boolean phoneDone, Collection<Answer> answers,
                                         Collection<String> handoffPanes, String wire,
                                         Collection<String> stoppedPanes) {
        List<Answer> stop = new ArrayList<>();
        if (!phoneDone || phoneOpen) return stop;
        for (Answer answer : answers) {
            if (answer == null || answer.id == null || answer.id.isEmpty()
                    || stoppedPanes.contains(answer.pane)
                    || !handedOff(answer.pane, answer.question, handoffPanes, wire)
                    || !isOpen(answer.state)
                    || (answer.text != null && !answer.text.trim().isEmpty())) continue;
            stop.add(answer);
        }
        return stop;
    }

    private static boolean isOpen(String state) {
        return "queued".equals(state) || "waiting".equals(state) || "loading".equals(state)
                || "answering".equals(state) || "paused".equals(state);
    }

    /** The handed-off question carried over to this question; a different question starts fresh. */
    static String carried(String latestQuestion, String handedOffQuestion) {
        return latestQuestion != null && latestQuestion.equals(handedOffQuestion) ? handedOffQuestion : "";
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
