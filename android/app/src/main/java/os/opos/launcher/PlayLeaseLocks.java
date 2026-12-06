// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

final class PlayLeaseLocks {
    static void updateOnOwner(boolean onOwner, Executor owner, Runnable update) {
        if (onOwner) update.run();
        else CompletableFuture.runAsync(update, owner).join();
    }

    interface Port {
        void holdFor(long remainingMillis);
        void release();
    }

    interface Owner {
        void postDelayed(Runnable release, long remainingMillis);
        void remove(Runnable release);
    }

    private final Port port;
    private final Owner owner;
    private final Runnable expiry = this::release;

    PlayLeaseLocks(Port port, Owner owner) {
        this.port = port;
        this.owner = owner;
    }

    void update(boolean connected, long remainingMillis) {
        if (!connected || remainingMillis <= 0) {
            release();
            return;
        }
        owner.remove(expiry);
        port.holdFor(remainingMillis);
        // WifiLock has no timed acquire. Release it on the owner handler at lease expiry.
        owner.postDelayed(expiry, remainingMillis);
    }

    void release() {
        owner.remove(expiry);
        port.release();
    }
}
