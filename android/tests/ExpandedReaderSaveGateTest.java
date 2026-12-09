package os.opos.launcher;

public final class ExpandedReaderSaveGateTest {

    public static void main(String[] args) {
        ExpandedReaderSaveGateTest test = new ExpandedReaderSaveGateTest();

        // (a) recreate with an open reader: onStop() blanks the live UI, the remembered
        // position captured at the start of onStop() must win.
        test.recreateWithOpenReader();

        // (b) after started() the remembered position is gone.
        test.startedForgetsRemembered();

        // (c) a live position with a non-empty id wins over remembered and pending.
        test.liveWinsOverRememberedAndPending();

        // (d) pending is used when live and remembered are empty or null.
        test.pendingUsedWhenOthersEmpty();

        // (e) stopped(null) and stopped(position with empty id) remember nothing.
        test.stoppedIgnoresUnusable();

        // (f) the restored result matches() the expected answerId.
        test.matchesSemantics();

        System.out.println("ExpandedReaderSaveGateTest: OK");
    }

    private void recreateWithOpenReader() {
        ExpandedReaderSaveGate gate = new ExpandedReaderSaveGate();
        ExpandedReaderPosition live = position("phone", "a1", 120, 40, true, true, true);
        gate.stopped(live);
        // The UI has been cleared by clearNewspaperContent(): answerId is "".
        ExpandedReaderPosition blanked = position("phone", "", 0, 0, false, false, false);
        ExpandedReaderPosition saved = gate.forSave(blanked, null);
        check(saved != null);
        check("a1".equals(saved.answerId()));
        check("phone".equals(saved.pane()));
        check(saved.anchor() != null);
        check(saved.anchor().sourceOffset() == 120);
        check(saved.anchor().viewportOffset() == 40);
        check(saved.userScrolled());
        check(saved.following());
        check(saved.busInspector());
    }

    private void startedForgetsRemembered() {
        ExpandedReaderSaveGate gate = new ExpandedReaderSaveGate();
        gate.stopped(position("phone", "a1", 120, 40, true, true, true));
        gate.started();
        check(gate.forSave(null, null) == null);
    }

    private void liveWinsOverRememberedAndPending() {
        ExpandedReaderSaveGate gate = new ExpandedReaderSaveGate();
        gate.stopped(position("phone", "remembered", 1, 1, false, false, false));
        ExpandedReaderPosition live = position("gpu", "live", 7, 3, true, false, true);
        ExpandedReaderPosition pending = position("phone", "pending", 9, 9, false, true, false);
        ExpandedReaderPosition saved = gate.forSave(live, pending);
        check(saved != null);
        check("live".equals(saved.answerId()));
        check("gpu".equals(saved.pane()));
        check(saved.anchor().sourceOffset() == 7);
        check(saved.anchor().viewportOffset() == 3);
        check(saved.userScrolled());
        check(!saved.following());
        check(saved.busInspector());
    }

    private void pendingUsedWhenOthersEmpty() {
        ExpandedReaderSaveGate gate = new ExpandedReaderSaveGate();
        gate.stopped(position("phone", "", 0, 0, false, false, false));
        ExpandedReaderPosition pending = position("gpu", "pending", 9, 9, false, true, false);
        ExpandedReaderPosition saved = gate.forSave(position("phone", "", 0, 0, false, false, false), pending);
        check(saved != null);
        check("pending".equals(saved.answerId()));
        check("gpu".equals(saved.pane()));
        check(saved.anchor().sourceOffset() == 9);
        check(saved.anchor().viewportOffset() == 9);
        check(!saved.userScrolled());
        check(saved.following());
        check(!saved.busInspector());

        // null live also falls through to pending.
        ExpandedReaderSaveGate gate2 = new ExpandedReaderSaveGate();
        gate2.stopped(null);
        ExpandedReaderPosition saved2 = gate2.forSave(null, pending);
        check(saved2 != null);
        check("pending".equals(saved2.answerId()));
    }

    private void stoppedIgnoresUnusable() {
        ExpandedReaderSaveGate gate = new ExpandedReaderSaveGate();
        gate.stopped(null);
        check(gate.forSave(null, null) == null);

        ExpandedReaderSaveGate gate2 = new ExpandedReaderSaveGate();
        gate2.stopped(position("phone", "", 0, 0, false, false, false));
        check(gate2.forSave(null, null) == null);

        ExpandedReaderSaveGate gate3 = new ExpandedReaderSaveGate();
        gate3.stopped(position("phone", null, 0, 0, false, false, false));
        check(gate3.forSave(null, null) == null);

        // A later unusable stop replaces a previously remembered position.
        ExpandedReaderSaveGate gate4 = new ExpandedReaderSaveGate();
        gate4.stopped(position("phone", "a1", 1, 1, false, false, false));
        gate4.stopped(null);
        check(gate4.forSave(null, null) == null);
        check(gate4.forSave(null, position("phone", "", 0, 0, false, false, false)) == null);
    }

    private void matchesSemantics() {
        ExpandedReaderSaveGate gate = new ExpandedReaderSaveGate();
        gate.stopped(position("phone", "a1", 120, 40, true, true, true));
        ExpandedReaderPosition saved = gate.forSave(position("phone", "", 0, 0, false, false, false), null);
        check(saved != null);
        check(saved.matches("a1"));
        check(!saved.matches(""));
    }

    private static ExpandedReaderPosition position(String pane, String answerId, int sourceOffset,
                                                   int viewportOffset, boolean userScrolled,
                                                   boolean following, boolean busInspector) {
        return new ExpandedReaderPosition(pane, answerId,
                new ExpandedReaderPosition.Anchor(sourceOffset, viewportOffset),
                userScrolled, following, busInspector);
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("check failed");
    }
}
