package os.opos.launcher;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Process-local input for the authenticated wireless client. */
final class WirelessLinkHealth {
    static final WirelessLinkHealth INSTANCE = new WirelessLinkHealth();

    static final class Snapshot {
        final long session;
        final boolean healthy;
        private final Map<String, Answer> answers;

        private Snapshot(long session, boolean healthy, Map<String, Answer> answers) {
            this.session = session;
            this.healthy = healthy;
            this.answers = answers;
        }

        boolean interrupted(String pane, String id) {
            Answer answer = answers.get(pane);
            return answer != null && answer.id.equals(id)
                    && (!healthy || session != answer.session);
        }
    }

    private static final class Answer {
        final String id;
        final long session;

        Answer(String id, long session) {
            this.id = id;
            this.session = session;
        }
    }

    private Snapshot state = new Snapshot(0, false, Collections.emptyMap());

    synchronized Snapshot snapshot() {
        return state;
    }

    synchronized long connected() {
        state = new Snapshot(state.session + 1, true, state.answers);
        return state.session;
    }

    synchronized void disconnected(long session) {
        if (state.healthy && state.session == session) {
            state = new Snapshot(session, false, state.answers);
        }
    }

    /** Call when the session takes new work, before the answer is exposed to the UI. */
    synchronized boolean claimAnswer(long session, String pane, String id) {
        if (!state.healthy || state.session != session || !PaneKeys.pc(pane)
                || id == null || id.isEmpty()) return false;
        Answer previous = state.answers.get(pane);
        if (previous != null && previous.id.equals(id)) return previous.session == session;
        Map<String, Answer> answers = new HashMap<>(state.answers);
        answers.put(pane, new Answer(id, session));
        state = new Snapshot(session, true, answers);
        return true;
    }
}
