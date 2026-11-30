package os.opos.launcher;

public final class SendStateTest {
    public static void main(String[] args) {
        FakeMarker failed = new FakeMarker(false, false);
        SendState outgoing = new SendState();
        equal(SendState.Decision.SAVE_FAILED, outgoing.admit(failed, "Why is it hot?"));
        equal(false, failed.value);
        equal(1, failed.commits);
        equal(1, failed.clears);
        equal(true, outgoing.notSent());

        // The notice follows the refused draft across a rebuilt activity.
        SendState replacement = new SendState();
        replacement.restore(outgoing.notSentDraft());
        equal(true, replacement.notSent());
        equal(false, replacement.draftChanged("Why is it hot?"));
        equal(true, replacement.notSent());

        // Editing or emptying the draft ends the notice, once.
        equal(true, replacement.draftChanged("Why is it hot today?"));
        equal(false, replacement.notSent());
        equal(false, replacement.draftChanged("Why is it hot?"));
        equal(false, replacement.notSent());
        SendState emptied = new SendState();
        emptied.admit(new FakeMarker(false, false), "Why is it hot?");
        equal(true, emptied.draftChanged(""));
        equal(false, emptied.notSent());

        // A refused Try again keeps its notice across refreshes until the composer is edited.
        SendState retry = new SendState();
        equal(SendState.Decision.SAVE_FAILED, retry.admit(new FakeMarker(false, false), ""));
        equal(true, retry.notSent());
        equal(false, retry.draftChanged(""));
        equal(true, retry.notSent());
        equal(true, retry.draftChanged("And now?"));
        equal(false, retry.notSent());

        SendState resent = new SendState();
        resent.admit(new FakeMarker(false, false), "Why is it hot?");
        FakeMarker saved = new FakeMarker(false, true);
        equal(SendState.Decision.ADMITTED, resent.admit(saved, "Why is it hot?"));
        equal(true, saved.value);
        equal(false, resent.notSent());

        FakeMarker previous = new FakeMarker(true, false);
        resent.admit(new FakeMarker(false, false), "Why is it hot?");
        equal(SendState.Decision.ALREADY_UNRESOLVED, resent.admit(previous, "Why is it hot?"));
        equal(true, previous.value);
        equal(0, previous.commits);
        equal(0, previous.clears);
        equal(false, resent.notSent());

        SendState refreshed = new SendState();
        FakeMarker beforeRefresh = new FakeMarker(false, true);
        refreshed.admit(beforeRefresh, "Draft awaiting refresh");
        beforeRefresh.clearUnresolved();
        refreshed.rememberNotSent("Draft awaiting refresh");
        equal("Draft awaiting refresh", refreshed.notSentDraft());
        equal(false, refreshed.draftChanged("Draft awaiting refresh"));
        equal(SendState.Decision.ADMITTED, refreshed.admit(beforeRefresh, "Draft awaiting refresh"));
        equal(false, refreshed.notSent());

        SendState.MarkerOwner owner = new SendState.MarkerOwner();
        long oldAttempt = owner.admitted();
        equal(true, owner.owns(oldAttempt));
        owner.reset();
        equal(false, owner.owns(oldAttempt));
        long replacementAttempt = owner.admitted();
        equal(false, owner.owns(oldAttempt));
        equal(true, owner.owns(replacementAttempt));
        equal(true, SendState.mayClearDraft(8, 8, 4, 4, "draft", "draft"));
        equal(false, SendState.mayClearDraft(0, 0, 4, 4, "draft", "draft"));
        equal(false, SendState.mayClearDraft(8, 9, 4, 4, "draft", "draft"));
        equal(false, SendState.mayClearDraft(8, 8, 5, 4, "draft", "draft"));
        equal(false, SendState.mayClearDraft(8, 8, 4, 4, "draft", "edited"));
        equal(false, SendState.mayClearDraft(8, 8, 4, 4, null, "draft"));
        String id = "a1".repeat(16);
        String epoch = "c3".repeat(16);
        equal(true, SendState.confirmedNotStarted(400, 2, true, id, id, epoch, epoch));
        equal(false, SendState.confirmedNotStarted(500, 2, true, id, id, epoch, epoch));
        equal(false, SendState.confirmedNotStarted(400, 1, true, id, id, epoch, epoch));
        equal(false, SendState.confirmedNotStarted(400, 2, false, id, id, epoch, epoch));
        equal(false, SendState.confirmedNotStarted(400, 2, true, "b2".repeat(16), id, epoch, epoch));
        equal(false, SendState.confirmedNotStarted(400, 2, true, "", "", epoch, epoch));
        equal(false, SendState.confirmedNotStarted(400, 2, true, id, id, "d4".repeat(16), epoch));
        equal(false, SendState.confirmedNotStarted(400, 2, true, id, id, "", ""));
        System.out.println("SendStateTest: OK");
    }

    private static final class FakeMarker implements SendState.Marker {
        boolean value;
        final boolean writes;
        int commits;
        int clears;

        FakeMarker(boolean value, boolean writes) {
            this.value = value;
            this.writes = writes;
        }

        @Override public boolean unresolved() { return value; }

        @Override public boolean commitUnresolved() {
            commits++;
            value = true;
            return writes;
        }

        @Override public void clearUnresolved() {
            clears++;
            value = false;
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
