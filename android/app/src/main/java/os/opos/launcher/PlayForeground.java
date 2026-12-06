// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

/** Foreground promotion and notification visibility are independent on Android. */
final class PlayForeground {
    interface Port {
        boolean notificationsAllowed();
        void promote();
    }

    enum Result { STARTED, STARTED_WITH_NOTIFICATIONS_DENIED, FAILED }

    private volatile boolean active;

    Result start(Port port, Runnable openListener) {
        boolean notificationsAllowed = port.notificationsAllowed();
        try {
            port.promote();
            openListener.run();
        } catch (RuntimeException failure) {
            active = false;
            return Result.FAILED;
        }
        active = true;
        return notificationsAllowed ? Result.STARTED : Result.STARTED_WITH_NOTIFICATIONS_DENIED;
    }

    boolean runIfActive(Runnable action) {
        if (!active) return false;
        if (action != null) action.run();
        return true;
    }

    boolean active() { return active; }
    void stop() { active = false; }
}
