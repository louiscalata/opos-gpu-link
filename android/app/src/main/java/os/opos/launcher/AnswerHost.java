// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * The Play app's one answer store. It opens the store on first use, from a background thread, and
 * opens it again if the open failed, so a Keystore that was briefly unavailable is retried on the next
 * snapshot. {@link #checkAgain} is the recovery step for the two start-up notices: a fresh scan, as
 * restarting AI mode is for the phone service. Like that restart, it stops the lanes that run answers
 * first. Link actions that write hold {@link #beginUse}, and the scan and the switch to the fresh store
 * wait for them and hold them off, so nothing writes through the old store once the scan has read the
 * files.
 */
final class AnswerHost {
    interface Opener {
        AnswerStore open() throws IOException;
    }

    /** What runs answers: {@link LinkLanes} in the Play app, {@link #NONE} where nothing does. */
    interface Lanes {
        Lanes NONE = new Lanes() {
            @Override
            public void stop() {}

            @Override
            public void resume(boolean replaced) {}
        };

        /**
         * Stop every lane and return once none can write to the store, in bounded time. Stopping must not
         * change answers itself; the fresh scan recovers them as a restart does. Interrupted computer
         * answers are paused (one open answer per computer pane, the rest queued). Phone answers that
         * were running or queued, and model-lane answers that had not finished, fail with "restart".
         * Lanes may read {@link #store()} and {@link PlayLink} snapshots while they stop.
         */
        void stop() throws IOException;

        /**
         * Start the lanes again. {@code replaced} says whether the fresh store took over; if it did, lanes
         * drop what they held from the old store and read the store from the host again. Resume also runs
         * after a failed stop or scan, so a lane that never stopped must keep running unchanged.
         */
        void resume(boolean replaced);
    }

    private final Opener opener;
    private final Lanes lanes;
    private final Object checking = new Object();
    private final ReadWriteLock gate = new ReentrantReadWriteLock();
    private AnswerStore store;

    AnswerHost(Opener opener) {
        this(opener, Lanes.NONE);
    }

    AnswerHost(Opener opener, Lanes lanes) {
        this.opener = opener;
        this.lanes = lanes;
    }

    /** Start a link action that may write to the store; Check again does not scan until it ends. */
    void beginUse() {
        gate.readLock().lock();
    }

    void endUse() {
        gate.readLock().unlock();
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
                    // Lanes take their answers from the store, so with none open they hold nothing from it
                    // and the first open is the scan.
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
            boolean replaced = false;
            try {
                lanes.stop();
                gate.writeLock().lock();
                try {
                    fresh = opener.open();
                    synchronized (this) {
                        store = fresh;
                    }
                    replaced = true;
                } finally {
                    gate.writeLock().unlock();
                }
            } catch (IOException stillBlocked) {
                return false;
            } finally {
                lanes.resume(replaced);
            }
            return fresh.startupNotice() == AnswerStore.Notice.NONE;
        }
    }
}
