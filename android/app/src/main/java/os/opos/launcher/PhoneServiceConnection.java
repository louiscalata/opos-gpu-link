package os.opos.launcher;

import android.content.Context;
import android.view.View;

final class PhoneServiceConnection {
    static final int TERMUX_PERMISSION_REQUEST = 420;

    interface Host {
        void schedule(long delayMs);
        void probePhonePort();
        void checkApi();
        void showApiUnavailable();
        void showStatus(int message);
        void showFailure(int detail);
        void requestPermissions(String[] permissions, int requestCode);
    }

    private final Context context;
    private final PhoneServiceStartup startup;
    private final Host host;
    private boolean connectRequested;
    private boolean checkReadiness;
    private boolean mayRequestPermission = true;
    private boolean permissionPending;

    PhoneServiceConnection(Context context, PhoneServiceStartup startup, Host host) {
        this.context = context;
        this.startup = startup;
        this.host = host;
    }

    void launch() {
        if (!permissionPending) connect();
    }

    void reconnect() {
        connect();
    }

    void bindReconnectButton(View button, Runnable clearPairingFailure) {
        button.setOnClickListener(view -> {
            clearPairingFailure.run();
            reconnect();
        });
    }

    void updateReconnectButton(View button, boolean offline, boolean polling, boolean busy) {
        button.setEnabled(offline && !polling && !busy && !startupActive() && !permissionPending);
    }

    private void connect() {
        connectRequested = true;
        mayRequestPermission = true;
        host.showStatus(startup.waiting() ? R.string.phone_service_starting : R.string.connecting);
        host.schedule(0);
    }

    void resume() {
        if (needsProbe()) host.schedule(0);
    }

    boolean pollPhonePort(boolean resumed) {
        if (!needsProbe()) return false;
        if (resumed) host.probePhonePort();
        return true;
    }

    void finishProbe(PhoneServiceStartup.Ports ports) {
        boolean apiListening = ports.api() == PhoneServiceStartup.Port.LISTENING;
        if (!startupActive() && !ports.ready()) {
            if (apiListening) host.checkApi();
            else {
                host.showApiUnavailable();
                host.schedule(2000);
            }
            return;
        }
        connectRequested = false;
        switch (startup.advance(context, ports, mayRequestPermission)) {
            case CHECK_API -> checkReadiness = false;
            case STARTING -> {
                if (!apiListening) {
                    host.showStatus(R.string.phone_service_starting);
                    host.schedule(PhoneServiceStartup.POLL_MS);
                }
            }
            case NEEDS_PERMISSION -> {
                permissionPending = true;
                host.requestPermissions(new String[]{PhoneServiceStartup.PERMISSION}, TERMUX_PERMISSION_REQUEST);
            }
            case MISSING -> fail(R.string.phone_service_termux_missing, apiListening);
            case MISSING_STARTER -> fail(R.string.phone_service_starter_missing, apiListening);
            case DENIED -> fail(R.string.phone_service_permission_denied, apiListening);
            case TIMED_OUT -> fail(R.string.phone_service_start_timeout, apiListening);
            case FAILED -> fail(R.string.phone_service_start_failed, apiListening);
        }
        if (apiListening) host.checkApi();
    }

    void permissionResult(int requestCode) {
        if (requestCode != TERMUX_PERMISSION_REQUEST) return;
        permissionPending = false;
        // Recheck readiness and the current grant after the permission dialog.
        mayRequestPermission = false;
        connectRequested = true;
        host.schedule(0);
    }

    boolean permissionPending() {
        return permissionPending;
    }

    void restorePermissionPending(boolean pending) {
        permissionPending = pending;
    }

    boolean needsProbe() {
        return startupActive() || checkReadiness;
    }

    private boolean startupActive() {
        return connectRequested || startup.waiting();
    }

    long apiPollDelay(long normalDelay) {
        return startup.waiting() ? PhoneServiceStartup.POLL_MS : normalDelay;
    }

    private void fail(int detail, boolean apiListening) {
        checkReadiness = true;
        if (!apiListening) {
            host.showFailure(detail);
            host.schedule(2000);
        }
    }
}
