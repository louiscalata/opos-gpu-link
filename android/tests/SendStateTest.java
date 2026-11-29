package os.opos.launcher;

public final class SendStateTest {
    public static void main(String[] args) {
        FakeMarker failed = new FakeMarker(false, false);
        SendState outgoing = new SendState();
        int[] posts = {0};
        equal(SendState.Decision.SAVE_FAILED, attempt(outgoing, failed, "Why is it hot?", posts));
        equal(0, posts[0]);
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

        // Try again has no draft of its own, so its refusal holds no notice.
        SendState retry = new SendState();
        equal(SendState.Decision.SAVE_FAILED,
                attempt(retry, new FakeMarker(false, false), null, posts));
        equal(0, posts[0]);
        equal(false, retry.notSent());

        SendState resent = new SendState();
        resent.admit(new FakeMarker(false, false), "Why is it hot?");
        FakeMarker saved = new FakeMarker(false, true);
        equal(SendState.Decision.ADMITTED, attempt(resent, saved, "Why is it hot?", posts));
        equal(1, posts[0]);
        equal(true, saved.value);
        equal(false, resent.notSent());

        FakeMarker previous = new FakeMarker(true, false);
        resent.admit(new FakeMarker(false, false), "Why is it hot?");
        equal(SendState.Decision.ALREADY_UNRESOLVED,
                attempt(resent, previous, "Why is it hot?", posts));
        equal(1, posts[0]);
        equal(true, previous.value);
        equal(0, previous.commits);
        equal(0, previous.clears);
        equal(false, resent.notSent());

        SendState.MarkerOwner owner = new SendState.MarkerOwner();
        long oldAttempt = owner.admitted();
        equal(true, owner.owns(oldAttempt));
        owner.reset();
        equal(false, owner.owns(oldAttempt));
        long replacementAttempt = owner.admitted();
        equal(false, owner.owns(oldAttempt));
        equal(true, owner.owns(replacementAttempt));
        System.out.println("SendStateTest: OK");
    }

    private static SendState.Decision attempt(SendState state, FakeMarker marker, String draft,
                                              int[] posts) {
        SendState.Decision decision = state.admit(marker, draft);
        if (decision == SendState.Decision.ADMITTED) posts[0]++;
        return decision;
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
