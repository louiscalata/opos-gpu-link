// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

final class PlayLeaseLocksTest {
    public static void main(String[] args) {
        var port = new FakeLocks();
        var locks = new PlayLeaseLocks(port, port);
        locks.update(true, 0);
        check(port.remaining == 0, "queued turn holds no locks");
        locks.update(true, 800);
        check(port.remaining == 800, "both locks use the remaining lease");
        check(port.delay == 800, "owner schedules release at the lease deadline");
        locks.update(true, 1000);
        check(port.delay == 1000, "renewal replaces expiry");
        port.expiry.run();
        check(port.remaining == 0 && port.expiry == null, "expiry releases without a poll");
        locks.update(true, 700);
        locks.update(true, 0);
        check(port.remaining == 0 && port.expiry == null, "cancellation releases without a poll");
        locks.update(true, 600);
        locks.update(false, 500);
        check(port.remaining == 0, "disconnect releases locks before lease expiry");
        System.out.println("PlayLeaseLocksTest: OK");
    }

    private static final class FakeLocks implements PlayLeaseLocks.Port, PlayLeaseLocks.Owner {
        long remaining;
        long delay;
        Runnable expiry;

        public void postDelayed(Runnable release, long remainingMillis) {
            check(expiry == null, "replaced expiry is removed");
            expiry = release;
            delay = remainingMillis;
        }

        public void remove(Runnable release) {
            if (expiry == release) expiry = null;
        }
        public void holdFor(long remainingMillis) { remaining = remainingMillis; }
        public void release() { remaining = 0; }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
