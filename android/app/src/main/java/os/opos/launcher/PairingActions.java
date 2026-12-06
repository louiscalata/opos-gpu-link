// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Actions derived from one pairing view; callers refresh after every action and confirm Forget before perform. */
final class PairingActions {
    // docs/PLAY-FLAVOR.md, "Network transport and pairing": owner limit.
    static final int MAX_COMPUTERS = 16;
    enum Kind { OPEN, APPROVE, DECLINE, CANCEL, FORGET }

    static final class Action {
        final Kind kind;
        final int label;
        final boolean enabled;
        final boolean confirm;
        final String computerId;
        final String computerLabel;
        private final byte[] requestId;

        private Action(Kind kind, int label, boolean enabled, String computerId,
                       String computerLabel, byte[] requestId) {
            this.kind = kind;
            this.label = label;
            this.enabled = enabled;
            this.confirm = kind == Kind.FORGET;
            this.computerId = computerId;
            this.computerLabel = computerLabel;
            this.requestId = requestId == null ? null : requestId.clone();
        }

        Object perform(PairingState state) throws IOException {
            if (!enabled) return null;
            switch (kind) {
                case OPEN: return state.openWindow();
                case APPROVE: return state.approve(requestId);
                case DECLINE: return state.decline(requestId);
                case CANCEL: return state.cancel();
                case FORGET: return state.forget(computerId);
                default: throw new AssertionError(kind);
            }
        }
    }

    final List<Action> actions;

    PairingActions(PairingState.View view, boolean unlocked) {
        List<Action> result = new ArrayList<>();
        if (!view.windowOpen) {
            boolean again = view.closed == PairingState.Closed.CANCELLED
                    || view.closed == PairingState.Closed.EXPIRED
                    || view.closed == PairingState.Closed.DECLINED
                    || view.closed == PairingState.Closed.OUT_OF_CHALLENGES;
            result.add(new Action(Kind.OPEN, again ? R.string.reopen_pc
                    : R.string.play_pair_a_computer,
                    unlocked && view.computers.size() < MAX_COMPUTERS, null, null, null));
        } else if (view.slot == PairingState.Slot.SHOWING_CODE) {
            result.add(new Action(Kind.APPROVE, R.string.play_allow_this_computer,
                    unlocked, null, null, view.requestId()));
            result.add(new Action(Kind.DECLINE, R.string.play_decline_pairing,
                    true, null, null, view.requestId()));
        } else {
            result.add(new Action(Kind.CANCEL, R.string.play_cancel_pairing_request,
                    true, null, null, null));
        }
        for (PairingState.View.SavedComputer computer : view.computers) {
            result.add(new Action(Kind.FORGET, R.string.forget_saved_pairing,
                    true, computer.id, computer.label, null));
        }
        actions = Collections.unmodifiableList(result);
    }
}
