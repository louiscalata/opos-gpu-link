// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

final class PlayLeaseLocksTest {
    public static void main(String[] args) {
        var port = new FakeLocks();
        var locks = new PlayLeaseLocks(port);
        locks.update(true, 0);
        check(port.remaining == 0, "queued turn holds no locks");
        locks.update(true, 800);
        check(port.remaining == 800, "both locks use the remaining lease");
        locks.update(true, 0);
        check(port.remaining == 0, "lease expiry releases locks");
        locks.update(true, 600);
        locks.update(false, 500);
        check(port.remaining == 0, "disconnect releases locks before lease expiry");
        System.out.println("PlayLeaseLocksTest: OK");
    }

    private static final class FakeLocks implements PlayLeaseLocks.Port {
        long remaining;
        public void holdFor(long remainingMillis) { remaining = remainingMillis; }
        public void release() { remaining = 0; }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
