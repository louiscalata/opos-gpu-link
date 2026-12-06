// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.List;

final class PlayPairingReset {
    interface Read {
        PairingFiles.Result load() throws IOException;
    }

    interface MarkApplied {
        void run() throws IOException;
    }

    final List<PairingState.Computer> saved;
    private final Runnable acknowledge;
    private volatile boolean notice;

    PlayPairingReset(boolean newLinkKey, boolean resetApplied, PairingState.Saver store,
                     Read read, MarkApplied markApplied, Runnable acknowledge) throws IOException {
        this.acknowledge = acknowledge;
        if (newLinkKey && !resetApplied) {
            store.clear();
            markApplied.run();
        }
        saved = read.load().computers;
        notice = newLinkKey && saved.isEmpty();
        // Recover if the process stopped after a durable pairing save and before acknowledgement.
        if (newLinkKey && !notice) acknowledge.run();
    }

    boolean noticePending() { return notice; }

    void paired() {
        if (!notice) return;
        acknowledge.run();
        notice = false;
    }
}
