package os.opos.launcher;

/**
 * Android 10 keyboard readings in event order. Each step calls what MainActivity calls at that
 * moment: a global layout calls schedule() (and posts a reading when it says so), a resize
 * decides reissuesImeAfterResize from the recorded visibility and then calls resized(), and the
 * posted reading calls settled() and applies its result. A reading is the pure
 * ComposeFocusState.imeVisibleOnApi29 over screen pixels.
 */
public final class Api29ImeSettleTest {
    // A 2000 px window with a 126 px navigation bar and an 84 px floor (32 dp at 2.625x).
    private static final int BAR = 126, BOTTOM = 2000, FLOOR = 84, KEYBOARD = 800;

    /** MainActivity's Android 10 state for one open editor. */
    private static final class Editor {
        final ComposeFocusState focus = new ComposeFocusState();
        final Api29ImeSettle settle = new Api29ImeSettle();
        boolean imeVisible;
        int postedReadings;
        int reissues;

        Editor() {
            check(focus.open());
            check(focus.expanded());
        }

        /** onFocusLayoutApi29 -> scheduleFocusImeRead. */
        void layout() {
            if (settle.schedule()) postedReadings++;
        }

        /** settleComposeFocus with the editor open. */
        void resize() {
            boolean reissue = focus.reissuesImeAfterResize(imeVisible);
            settle.resized();
            focus.settle();
            if (reissue) reissues++;
        }

        /** readFocusImeSettled, with this reading from the insets and the frame. */
        Api29ImeSettle.Settled reading(boolean insetsUp, boolean frameUp) {
            check(postedReadings > 0);
            postedReadings--;
            boolean reading = ComposeFocusState.imeVisibleOnApi29(
                    BAR + (insetsUp ? KEYBOARD : 0), BAR, BOTTOM,
                    BOTTOM - BAR - (frameUp ? KEYBOARD : 0), FLOOR);
            Api29ImeSettle.Settled result = settle.settled(imeVisible, reading);
            switch (result) {
                case UP:
                    imeVisible = true;
                    focus.imeVisibility(true);
                    break;
                case HIDDEN:
                    imeVisible = false;
                    break;
                case RECHECK:
                    layout();
                    break;
            }
            return result;
        }

        Api29ImeSettle.Settled reading(boolean up) {
            return reading(up, up);
        }

        /** The keyboard comes up and a reading records it. */
        void keyboardUp() {
            layout();
            equal(Api29ImeSettle.Settled.UP, reading(true));
            check(imeVisible);
        }
    }

    public static void main(String[] args) {
        // A settled hidden reading clears: no resize since the previous reading.
        Editor dismissed = new Editor();
        dismissed.keyboardUp();
        dismissed.layout();
        equal(Api29ImeSettle.Settled.HIDDEN, dismissed.reading(false));
        check(!dismissed.imeVisible);
        // ... and a later resize leaves the put-away keyboard away.
        dismissed.resize();
        equal(0, dismissed.reissues);

        // A hidden reading, then a resize before the posted reading runs: it must not clear.
        Editor fold = new Editor();
        fold.keyboardUp();
        fold.layout(); // the fold's first layout: the reading is posted, not yet run
        fold.resize(); // the resize runs ahead of it and still sees "up"
        equal(1, fold.reissues);
        equal(Api29ImeSettle.Settled.RECHECK, fold.reading(false));
        check(fold.imeVisible);
        equal(1, fold.postedReadings); // one more reading, not a stale "up" left forever
        // Once settled, a keyboard that really is away is recorded away.
        equal(Api29ImeSettle.Settled.HIDDEN, fold.reading(false));
        check(!fold.imeVisible);
        fold.resize();
        equal(1, fold.reissues);

        // A resize first, then its layout's reading says hidden: still not settled.
        Editor rotate = new Editor();
        rotate.keyboardUp();
        rotate.resize();
        rotate.layout();
        equal(Api29ImeSettle.Settled.RECHECK, rotate.reading(false));
        check(rotate.imeVisible);

        // A transient hidden reading, then visible again: stays visible throughout.
        Editor transientDrop = new Editor();
        transientDrop.keyboardUp();
        transientDrop.layout();
        transientDrop.resize();
        equal(Api29ImeSettle.Settled.RECHECK, transientDrop.reading(false));
        check(transientDrop.imeVisible);
        equal(Api29ImeSettle.Settled.UP, transientDrop.reading(true));
        check(transientDrop.imeVisible);
        equal(0, transientDrop.postedReadings);
        // A later resize still treats the keyboard as up and asks for it again.
        int before = transientDrop.reissues;
        transientDrop.resize();
        equal(before + 1, transientDrop.reissues);

        // Hidden needs both signals: one of them still showing the keyboard reads as up.
        Editor mixed = new Editor();
        mixed.keyboardUp();
        mixed.layout();
        equal(Api29ImeSettle.Settled.UP, mixed.reading(false, true));
        mixed.layout();
        equal(Api29ImeSettle.Settled.UP, mixed.reading(true, false));
        mixed.layout();
        equal(Api29ImeSettle.Settled.HIDDEN, mixed.reading(false, false));

        // Layouts in one pass post a single reading.
        Editor burst = new Editor();
        burst.layout();
        burst.layout();
        burst.layout();
        equal(1, burst.postedReadings);
        equal(Api29ImeSettle.Settled.HIDDEN, burst.reading(false)); // never up: nothing to keep
        burst.layout();
        equal(1, burst.postedReadings);

        // A reading that runs with the editor gone records nothing and frees the next post.
        Api29ImeSettle gone = new Api29ImeSettle();
        check(gone.schedule());
        gone.resized();
        gone.dropped();
        check(gone.schedule());
        equal(Api29ImeSettle.Settled.HIDDEN, gone.settled(true, false)); // resize flag dropped too

        // The pure decision, every case.
        equal(Api29ImeSettle.Settled.UP, Api29ImeSettle.decide(false, true, false));
        equal(Api29ImeSettle.Settled.UP, Api29ImeSettle.decide(true, true, true));
        equal(Api29ImeSettle.Settled.HIDDEN, Api29ImeSettle.decide(true, false, false));
        equal(Api29ImeSettle.Settled.HIDDEN, Api29ImeSettle.decide(false, false, true));
        equal(Api29ImeSettle.Settled.HIDDEN, Api29ImeSettle.decide(false, false, false));
        equal(Api29ImeSettle.Settled.RECHECK, Api29ImeSettle.decide(true, false, true));
        System.out.println("Api29ImeSettleTest: OK");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
}
