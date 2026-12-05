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
                    ? R.string.play_allow_pairing_again : R.string.play_pair_a_computer), "open wording");
            check(!model(false, closed, PairingState.Slot.FREE, false).actions.get(0).enabled,
                    "locked window cannot open");
        }
        kinds(model(true, null, PairingState.Slot.FREE, true));
        kinds(model(true, null, PairingState.Slot.AWAITING_REVEAL, true), PairingActions.Kind.CANCEL);
        kinds(model(true, null, PairingState.Slot.SHOWING_CODE, true),
                PairingActions.Kind.APPROVE, PairingActions.Kind.DECLINE);
        PairingActions locked = model(true, null, PairingState.Slot.SHOWING_CODE, false);
        check(!locked.actions.get(0).enabled && locked.actions.get(1).enabled,
                "locked phone disables Allow");
        kinds(model(true, null, PairingState.Slot.APPROVED, true));
        kinds(model(true, null, PairingState.Slot.CONFIRMED, true));
        PairingActions rows = rows();
        kinds(rows, PairingActions.Kind.OPEN, PairingActions.Kind.FORGET, PairingActions.Kind.FORGET);
        check(!rows.actions.get(1).computerId.equals(rows.actions.get(2).computerId), "rows retain separate IDs");
        check(rows.actions.get(2).computerLabel.equals("Same name"), "row retains reported label");
        PairingState state = state();
        check(model(false, PairingState.Closed.NEVER_OPENED, PairingState.Slot.FREE, true)
                .actions.get(0).perform(state) == PairingState.Open.OPENED, "open calls state");
        check(state.view().windowOpen, "open changes state");
        check(rows.actions.get(2).perform(state).equals(Boolean.TRUE), "selected forget succeeds");
        check(state.view().computers.size() == 1 && state.view().computers.get(0).id.equals(rows.actions.get(1).computerId),
                "selected forget keeps other row");
        model(true, null, PairingState.Slot.AWAITING_REVEAL, true).actions.get(0).perform(state);
        check(state.view().closed == PairingState.Closed.CANCELLED, "cancel calls state");
        System.out.println("PairingActionsTest: OK");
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
