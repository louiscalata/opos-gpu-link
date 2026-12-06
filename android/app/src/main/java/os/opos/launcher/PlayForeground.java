// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Foreground promotion and notification visibility are independent on Android. */
final class PlayForeground {
    interface Port {
        boolean notificationsAllowed();
        void promote();
    }

    enum Result { STARTED, STARTED_WITH_NOTIFICATIONS_DENIED, FAILED }

    private volatile boolean active;

    private boolean starting;
    private boolean stopped;

    <T> void start(Port port, Executor worker, Executor owner, Callable<T> initialize,
                   Consumer<T> openListener, Consumer<Result> finished) {
        if (starting || stopped) return;
        if (active) {
            finished.accept(Result.STARTED);
            return;
        }
        starting = true;
        try {
            boolean notificationsAllowed = port.notificationsAllowed();
            port.promote();
            Result success = notificationsAllowed ? Result.STARTED : Result.STARTED_WITH_NOTIFICATIONS_DENIED;
            worker.execute(() -> {
                T initialized;
                try {
                    initialized = initialize.call();
                } catch (Exception failure) {
                    owner.execute(() -> complete(Result.FAILED, finished));
                    return;
                }
                owner.execute(() -> {
                    if (stopped) return;
                    try {
                        openListener.accept(initialized);
                    } catch (RuntimeException failure) {
                        complete(Result.FAILED, finished);
                        return;
                    }
                    complete(success, finished);
                });
            });
        } catch (RuntimeException failure) {
            complete(Result.FAILED, finished);
        }
    }

    private void complete(Result result, Consumer<Result> finished) {
        if (stopped) return;
        starting = false;
        active = result != Result.FAILED;
        finished.accept(result);
    }

    boolean runIfActive(Runnable action) {
        if (!active) return false;
        if (action != null) action.run();
        return true;
    }

    boolean active() { return active; }
    void stop() { stopped = true; active = false; }
}
