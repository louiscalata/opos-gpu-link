// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

final class PlayLeaseLocks {
    interface Port {
        void holdFor(long remainingMillis);
        void release();
    }

    private final Port port;

    PlayLeaseLocks(Port port) {
        this.port = port;
    }

    void update(boolean connected, long remainingMillis) {
        if (connected && remainingMillis > 0) port.holdFor(remainingMillis);
        else port.release();
    }
}
