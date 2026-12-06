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
        private final Map<AnswerKey, Long> answers;

        private Snapshot(long session, boolean healthy, Map<AnswerKey, Long> answers) {
            this.session = session;
            this.healthy = healthy;
            this.answers = answers;
        }

        boolean ownsAnswer(String pane, String id) {
            return answers.containsKey(new AnswerKey(pane, id));
        }

        boolean interrupted(String pane, String id) {
            Long owner = answers.get(new AnswerKey(pane, id));
            return owner != null && (!healthy || session != owner);
        }
    }

    private record AnswerKey(String pane, String id) {}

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

    /**
     * Claim only new work accepted by this session, before exposing the answer to the UI.
     * Keep claims for the process lifetime so late snapshots cannot lose their ownership.
     */
    synchronized boolean claimAnswer(long session, String pane, String id) {
        if (!state.healthy || state.session != session || !PaneKeys.pc(pane)
                || id == null || id.isEmpty()) return false;
        AnswerKey key = new AnswerKey(pane, id);
        Long previous = state.answers.get(key);
        if (previous != null) return previous == session;
        Map<AnswerKey, Long> answers = new HashMap<>(state.answers);
        answers.put(key, session);
        state = new Snapshot(session, true, answers);
        return true;
    }
}
