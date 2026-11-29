package os.opos.launcher;

public final class SendStateTest {
    public static void main(String[] args) {
        FakeMarker failed = new FakeMarker(false, false);
        SendState outgoing = new SendState();
        int[] posts = {0};
        equal(SendState.Decision.SAVE_FAILED, attempt(outgoing, failed, posts));
        equal(0, posts[0]);
        equal(false, failed.value);
        equal(1, failed.commits);
        equal(1, failed.restores);
        equal(true, outgoing.notSent());

        SendState replacement = new SendState();
        replacement.restore(outgoing.notSent());
        equal(true, replacement.notSent());
        FakeMarker saved = new FakeMarker(false, true);
        equal(SendState.Decision.ADMITTED, attempt(replacement, saved, posts));
        equal(1, posts[0]);
        equal(true, saved.value);
        equal(false, replacement.notSent());

        FakeMarker previous = new FakeMarker(true, false);
        equal(SendState.Decision.ALREADY_UNRESOLVED,
                attempt(replacement, previous, posts));
        equal(1, posts[0]);
        equal(true, previous.value);
        equal(0, previous.commits);
        equal(0, previous.restores);
        equal(false, replacement.notSent());

        FakeMarker postFailed = new FakeMarker(false, true);
        try {
            if (new SendState().admit(postFailed) == SendState.Decision.ADMITTED) {
                throw new IllegalStateException("POST failed");
            }
        } catch (IllegalStateException expected) {
            equal("POST failed", expected.getMessage());
        }
        equal(true, postFailed.value);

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

    private static SendState.Decision attempt(SendState state, FakeMarker marker, int[] posts) {
        SendState.Decision decision = state.admit(marker);
        if (decision == SendState.Decision.ADMITTED) posts[0]++;
        return decision;
    }

    private static final class FakeMarker implements SendState.Marker {
        boolean value;
        final boolean writes;
        int commits;
        int restores;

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

        @Override public void restore(boolean previous) {
            restores++;
            value = previous;
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
