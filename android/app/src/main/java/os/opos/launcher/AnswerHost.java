// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;

/**
 * The Play app's one answer store. It opens the store on first use, from a background thread, and
 * opens it again if the open failed, so a Keystore that was briefly unavailable is retried on the next
 * snapshot. {@link #checkAgain} is the recovery step for the two start-up notices: a fresh scan, as
 * restarting AI mode is for the phone service. Like that restart, it stops the lanes that run answers
 * first, so nothing writes through the old store once the scan has read the files.
 */
final class AnswerHost {
    interface Opener {
        AnswerStore open() throws IOException;
    }

    /**
     * What runs answers. Nothing does in the Play app yet, so it uses {@link #NONE}; the link service
     * will pass its own.
     */
    interface Lanes {
        Lanes NONE = new Lanes() {
            @Override
            public void stop() {}

            @Override
            public void resume() {}
        };

        /**
         * Stop every lane and return once none can write to the store, in bounded time. Stopping must not
         * change answers itself; the fresh scan recovers them as a restart does. Interrupted computer
         * answers are paused (one open answer per computer pane, the rest queued), and phone and
         * model-lane answers that were running or waiting fail with "restart". Lanes may call
         * {@link #store()} while they stop, and {@link PlayLink} too, because Check again does not hold
         * the link's lock.
         */
        void stop() throws IOException;

        /**
         * Start the lanes again. It also runs after a failed stop or scan, so a lane that never stopped
         * must keep running unchanged. Lanes must drop any store they held and read it from the host.
         */
        void resume();
    }

    private final Opener opener;
    private final Lanes lanes;
    private final Object checking = new Object();
    private AnswerStore store;

    AnswerHost(Opener opener) {
        this(opener, Lanes.NONE);
    }

    AnswerHost(Opener opener, Lanes lanes) {
        this.opener = opener;
        this.lanes = lanes;
    }

    synchronized AnswerStore store() throws IOException {
        if (store == null) store = opener.open();
        return store;
    }

    /**
     * Scan again when a notice is showing. The lanes are stopped first and resumed afterwards. A failed
     * stop or scan keeps the current store and its notice. Returns whether the store is now clear.
     */
    boolean checkAgain() {
        synchronized (checking) {
            AnswerStore current;
            synchronized (this) {
                if (store == null) {
                    // Nothing can have used a store that was never opened, so the first open is the scan.
                    try {
                        store = opener.open();
                    } catch (IOException stillBlocked) {
                        return false;
                    }
                    return store.startupNotice() == AnswerStore.Notice.NONE;
                }
                current = store;
            }
            if (current.startupNotice() == AnswerStore.Notice.NONE) return true;
            AnswerStore fresh;
            try {
                lanes.stop();
                fresh = opener.open();
                synchronized (this) {
                    store = fresh;
                }
            } catch (IOException stillBlocked) {
                return false;
            } finally {
                lanes.resume();
            }
            return fresh.startupNotice() == AnswerStore.Notice.NONE;
        }
    }
}
