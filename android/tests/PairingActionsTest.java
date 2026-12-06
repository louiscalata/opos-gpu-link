// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.Arrays;
import java.util.LinkedHashMap;

public final class PairingActionsTest {
    private static final byte[] REQUEST = {1};

    public static void main(String[] args) throws Exception {
        for (PairingState.Closed closed : PairingState.Closed.values()) {
            PairingActions model = model(false, closed, PairingState.Slot.FREE, true);
            check(model.actions.size() == 1 && model.actions.get(0).kind == PairingActions.Kind.OPEN,
                    "closed window offers open: " + closed);
            check(model.actions.get(0).label == (closed == PairingState.Closed.CANCELLED
                    || closed == PairingState.Closed.EXPIRED || closed == PairingState.Closed.DECLINED
                    || closed == PairingState.Closed.OUT_OF_CHALLENGES
                    ? R.string.reopen_pc : R.string.play_pair_a_computer), "open wording");
            check(!model(false, closed, PairingState.Slot.FREE, false).actions.get(0).enabled,
                    "locked window cannot open");
        }
        kinds(model(true, null, PairingState.Slot.FREE, true), PairingActions.Kind.CANCEL);
        kinds(model(true, null, PairingState.Slot.AWAITING_REVEAL, true), PairingActions.Kind.CANCEL);
        kinds(model(true, null, PairingState.Slot.SHOWING_CODE, true),
                PairingActions.Kind.APPROVE, PairingActions.Kind.DECLINE);
        PairingActions locked = model(true, null, PairingState.Slot.SHOWING_CODE, false);
        check(!locked.actions.get(0).enabled && locked.actions.get(1).enabled,
                "locked phone disables Allow");
        kinds(model(true, null, PairingState.Slot.APPROVED, true), PairingActions.Kind.CANCEL);
        kinds(model(true, null, PairingState.Slot.CONFIRMED, true), PairingActions.Kind.CANCEL);
        PairingActions rows = rows();
        kinds(rows, PairingActions.Kind.OPEN, PairingActions.Kind.FORGET, PairingActions.Kind.FORGET);
        check(!rows.actions.get(1).computerId.equals(rows.actions.get(2).computerId), "rows retain separate IDs");
        check(rows.actions.get(2).computerLabel.equals("Same name"), "row retains reported label");
        check(rows.actions.get(1).confirm && rows.actions.get(2).confirm, "Forget requires confirmation");
        check(!rows.actions.get(0).confirm
                && !model(true, null, PairingState.Slot.SHOWING_CODE, true).actions.get(0).confirm
                && !model(true, null, PairingState.Slot.SHOWING_CODE, true).actions.get(1).confirm
                && !model(true, null, PairingState.Slot.FREE, true).actions.get(0).confirm,
                "other actions need no confirmation");
        PairingState state = state();
        check(model(false, PairingState.Closed.NEVER_OPENED, PairingState.Slot.FREE, true)
                .actions.get(0).perform(state) == PairingState.Open.OPENED, "open calls state");
        check(state.view().windowOpen, "open changes state");
        check(rows.actions.get(2).perform(state).equals(Boolean.TRUE), "selected forget succeeds");
        check(state.view().computers.size() == 1 && state.view().computers.get(0).id.equals(rows.actions.get(1).computerId),
                "selected forget keeps other row");
        Object holder = new Object();
        check(state.commit(holder, "Computer", new byte[32]).outcome == PairingState.Commit.ACCEPTED,
                "pending slot accepted");
        check(new PairingActions(state.view(), true).actions.get(0).perform(state) == holder,
                "cancel returns held connection");
        check(state.view().closed == PairingState.Closed.CANCELLED, "cancel calls state");
        check(state.view().slot == PairingState.Slot.FREE
                && state.reveal(holder, new byte[32], new byte[32]) == PairingState.Step.ENDED,
                "cancel frees slot and refuses late Reveal");
        check(new PairingActions(state.view(), true).actions.get(0).perform(state)
                == PairingState.Open.OPENED, "fresh window opens after cancel");
        dispatchTests();
        System.out.println("PairingActionsTest: OK");
    }

    private static void dispatchTests() throws Exception {
        PairingState state = activeState();
        Object connection = new Object();
        check(state.openWindow() == PairingState.Open.OPENED, "window opened");
        PairingState.CommitResult commit = state.commit(connection, "Computer", new byte[32]);
        check(commit.outcome == PairingState.Commit.ACCEPTED, "slot held");
        check(state.reveal(connection, new byte[32], new byte[32]) == PairingState.Step.OK, "code shown");
        PairingActions shown = new PairingActions(state.view(), true);
        PairingActions disabled = new PairingActions(state.view(), false);
        check(!disabled.actions.get(0).enabled && disabled.actions.get(0).perform(state) == null
                && state.view().slot == PairingState.Slot.SHOWING_CODE, "disabled approval cannot act");
        PairingState.Reply approved = (PairingState.Reply) shown.actions.get(0).perform(state);
        check(approved.step == PairingState.Step.OK && approved.connection == connection
                && state.view().slot == PairingState.Slot.APPROVED, "approval dispatches request");
        check(shown.actions.get(0).perform(state) == null, "rendered approval cannot replay");
        check(new PairingActions(state.view(), true).actions.get(0).perform(state) == connection
                && state.view().closed == PairingState.Closed.CANCELLED, "approved slot cancels");
        check(state.companionSaved(connection, new byte[32]).step == PairingState.Step.ENDED,
                "cancelled approval cannot save");
        check(state.openWindow() == PairingState.Open.OPENED, "fresh window opens");
        Object replacement = new Object();
        check(state.commit(replacement, "Computer", new byte[32]).outcome == PairingState.Commit.ACCEPTED,
                "replacement slot held");
        check(state.reveal(replacement, new byte[32], new byte[32]) == PairingState.Step.OK,
                "replacement code shown");
        check(shown.actions.get(0).perform(state) == null
                && state.view().slot == PairingState.Slot.SHOWING_CODE,
                "old displayed request cannot approve replacement");
        check(shown.actions.get(1).perform(state) == null
                && state.view().slot == PairingState.Slot.SHOWING_CODE,
                "old displayed request cannot decline replacement");
        PairingState.Reply declined = (PairingState.Reply) new PairingActions(state.view(), true)
                .actions.get(1).perform(state);
        check(declined.step == PairingState.Step.OK && declined.connection == replacement
                && state.view().closed == PairingState.Closed.DECLINED, "decline dispatches request");
        PairingState confirmed = activeState();
        Object holder = new Object();
        check(confirmed.openWindow() == PairingState.Open.OPENED, "confirmation window opened");
        check(confirmed.commit(holder, "Computer", new byte[32]).outcome == PairingState.Commit.ACCEPTED,
                "confirmation slot held");
        check(confirmed.reveal(holder, new byte[32], new byte[32]) == PairingState.Step.OK,
                "confirmation code shown");
        check(((PairingState.Reply) new PairingActions(confirmed.view(), true).actions.get(0)
                .perform(confirmed)).step == PairingState.Step.OK, "confirmation approval accepted");
        check(confirmed.companionConfirm(holder, new byte[32]).step == PairingState.Step.OK,
                "confirmation reached");
        check(new PairingActions(confirmed.view(), true).actions.get(0).perform(confirmed) == holder
                && confirmed.view().closed == PairingState.Closed.CANCELLED
                && confirmed.companionSaved(holder, new byte[32]).step == PairingState.Step.ENDED,
                "confirmed slot cancels and cannot save");
        PairingState free = activeState();
        check(free.openWindow() == PairingState.Open.OPENED, "free window opened");
        check(new PairingActions(free.view(), true).actions.get(0).perform(free) == null
                && free.view().closed == PairingState.Closed.CANCELLED, "free window cancels");
        final boolean[] unlocked = {true};
        PairingState lockAfterRender = activeState(() -> unlocked[0]);
        Object lockedConnection = new Object();
        check(lockAfterRender.openWindow() == PairingState.Open.OPENED, "lock test window opened");
        check(lockAfterRender.commit(lockedConnection, "Computer", new byte[32]).outcome
                == PairingState.Commit.ACCEPTED, "lock test slot held");
        check(lockAfterRender.reveal(lockedConnection, new byte[32], new byte[32]) == PairingState.Step.OK,
                "lock test code shown");
        PairingActions.Action retainedAllow = new PairingActions(lockAfterRender.view(), true).actions.get(0);
        check(retainedAllow.enabled, "Allow rendered enabled");
        unlocked[0] = false;
        check(retainedAllow.perform(lockAfterRender) == null
                && lockAfterRender.view().slot == PairingState.Slot.SHOWING_CODE,
                "retained Allow refuses locked phone");
        unlocked[0] = true;
        check(((PairingState.Reply) retainedAllow.perform(lockAfterRender)).step == PairingState.Step.OK,
                "the same rendered Allow succeeds after unlock");
        check(lockAfterRender.companionConfirm(lockedConnection, new byte[32]).step == PairingState.Step.OK,
                "the companion confirms after Allow");
        unlocked[0] = false;
        check(lockAfterRender.companionSaved(lockedConnection, new byte[32]).step == PairingState.Step.ENDED
                && lockAfterRender.view().computers.isEmpty(),
                "locking before save leaves no paired computer");
        PairingState reordered = savedState(3);
        PairingActions oldRows = new PairingActions(reordered.view(), true);
        String selected = oldRows.actions.get(2).computerId;
        String other = oldRows.actions.get(3).computerId;
        check(oldRows.actions.get(1).perform(reordered).equals(Boolean.TRUE), "earlier row removed");
        check(reordered.openWindow() == PairingState.Open.OPENED, "new computer window opened");
        Object addedConnection = new Object();
        check(reordered.commit(addedConnection, "New computer", new byte[32]).outcome
                == PairingState.Commit.ACCEPTED, "new computer accepted");
        check(reordered.reveal(addedConnection, new byte[32], new byte[32]) == PairingState.Step.OK,
                "new computer code shown");
        check(reordered.approve(reordered.view().requestId()).step == PairingState.Step.OK,
                "new computer approved");
        check(reordered.companionConfirm(addedConnection, new byte[32]).step == PairingState.Step.OK,
                "new computer confirmed");
        check(reordered.companionSaved(addedConnection, new byte[32]).step == PairingState.Step.OK,
                "new computer saved");
        String added = reordered.view().computers.get(2).id;
        check(oldRows.actions.get(2).perform(reordered).equals(Boolean.TRUE)
                && reordered.computer(selected) == null && reordered.computer(other) != null
                && reordered.computer(added) != null,
                "Forget uses the selected ID after another computer is added");
        check(oldRows.actions.get(2).perform(reordered).equals(Boolean.FALSE)
                && reordered.computer(other) != null, "stale selected ID is refused");
        PairingState full = savedState(16);
        PairingActions.Action open = new PairingActions(full.view(), true).actions.get(0);
        check(!open.enabled && open.perform(full) == null && !full.view().windowOpen,
                "16 saved computers disable open");
    }

    private static PairingState activeState() {
        return activeState(() -> true);
    }

    private static PairingState activeState(java.util.function.BooleanSupplier unlocked) {
        final int[] sequence = {0};
        return new PairingState(java.util.Collections.emptyList(), 1000, () -> 0, n -> {
            byte[] bytes = new byte[n];
            bytes[0] = (byte) ++sequence[0];
            return bytes;
        },
                unlocked, new PairingState.Checks() {
                    public String code(PairingState.Attempt attempt, byte[] key, byte[] nc) { return "000123"; }
                    public boolean tag(PairingState.Attempt attempt, String step, byte[] tag) { return true; }
                    public byte[] phoneTag(PairingState.Attempt attempt, String step) { return new byte[32]; }
                }, new PairingState.Saver() {
                    public void save(PairingState.Computer computer) {}
                    public void forget(String id) {}
                    public void clear() {}
                });
    }

    private static PairingState savedState(int count) {
        java.util.List<PairingState.Computer> saved = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            byte[] key = new byte[32];
            key[0] = (byte) (i + 1);
            saved.add(new PairingState.Computer("Computer", key));
        }
        final int[] sequence = {0};
        return new PairingState(saved, 1000, () -> 0, n -> {
            byte[] bytes = new byte[n];
            bytes[0] = (byte) ++sequence[0];
            return bytes;
        }, () -> true, new PairingState.Checks() {
                    public String code(PairingState.Attempt attempt, byte[] key, byte[] nc) { return "000123"; }
                    public boolean tag(PairingState.Attempt attempt, String step, byte[] tag) { return true; }
                    public byte[] phoneTag(PairingState.Attempt attempt, String step) { return new byte[32]; }
                },
                new PairingState.Saver() {
                    public void save(PairingState.Computer computer) {}
                    public void forget(String id) {}
                    public void clear() {}
                });
    }

    private static PairingActions model(boolean open, PairingState.Closed closed,
                                        PairingState.Slot slot, boolean unlocked) {
        return new PairingActions(new PairingState.View(open, closed, 0, slot,
                slot == PairingState.Slot.SHOWING_CODE ? "000123" : null,
                slot == PairingState.Slot.SHOWING_CODE ? "Computer" : null,
                slot == PairingState.Slot.SHOWING_CODE ? REQUEST : null, new LinkedHashMap<>()), unlocked);
    }

    private static PairingActions rows() {
        LinkedHashMap<String, PairingState.Computer> saved = new LinkedHashMap<>();
        saved.put(new PairingState.Computer("Same name", new byte[32]).id(),
                new PairingState.Computer("Same name", new byte[32]));
        byte[] second = new byte[32]; second[0] = 1;
        saved.put(new PairingState.Computer("Same name", second).id(),
                new PairingState.Computer("Same name", second));
        return new PairingActions(new PairingState.View(false, PairingState.Closed.NEVER_OPENED,
                0, PairingState.Slot.FREE, null, null, null, saved), true);
    }

    private static PairingState state() {
        byte[] first = new byte[32];
        byte[] second = new byte[32]; second[0] = 1;
        return new PairingState(Arrays.asList(new PairingState.Computer("One", first),
                new PairingState.Computer("Two", second)), 1000, () -> 0, n -> new byte[n],
                () -> true, null, new PairingState.Saver() {
                    public void save(PairingState.Computer computer) {}
                    public void forget(String id) {}
                    public void clear() {}
                });
    }

    private static void kinds(PairingActions model, PairingActions.Kind... expected) {
        check(model.actions.size() == expected.length, "action count");
        for (int i = 0; i < expected.length; i++) check(model.actions.get(i).kind == expected[i], "action kind");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
