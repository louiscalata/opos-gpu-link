// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;

/**
 * The Play app's one answer store. It opens the store on first use, from a background thread, and
 * opens it again if the open failed, so a Keystore that was briefly unavailable is retried on the next
 * snapshot. {@link #checkAgain} is the recovery step for the two start-up notices: a fresh scan, as
 * restarting AI mode is for the phone service. Nothing runs answers in the Play app yet; once the link
 * service does, it must stop its lanes before a fresh scan replaces the store.
 */
final class AnswerHost {
    interface Opener {
        AnswerStore open() throws IOException;
    }

    private final Opener opener;
    private AnswerStore store;

    AnswerHost(Opener opener) {
        this.opener = opener;
    }

    synchronized AnswerStore store() throws IOException {
        if (store == null) store = opener.open();
        return store;
    }

    /**
     * Scan again when a notice is showing. A scan that fails keeps the current store and its notice.
     * Returns whether the store is now clear.
     */
    synchronized boolean checkAgain() {
        try {
            AnswerStore current = store();
            if (current.startupNotice() == AnswerStore.Notice.NONE) return true;
            store = opener.open();
        } catch (IOException stillBlocked) {
            return false;
        }
        return store.startupNotice() == AnswerStore.Notice.NONE;
    }
}
