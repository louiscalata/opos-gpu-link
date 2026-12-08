package os.opos.launcher;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import android.widget.Button;

import os.opos.launcher.PhoneServiceStartup.Ports;

import static os.opos.launcher.PhoneServiceStartupTest.*;

public final class PhoneServiceConnectionTest {
    public static void main(String[] args) {
        launchChecksApiWhileComputerLinkStarts();
        readyLaunchAndReconnectSkipDispatch();
        missingStarterShowsSetupInstruction();
        launchShowsMissingTermuxInstruction();
        permissionDenialShowsSettingsInstruction();
        permissionGrantRechecksPortBeforeDispatch();
        startFailureAllowsReconnect();
        timeoutAllowsReconnect();
        startupFailureKeepsListeningApiAvailable();
        apiLossAfterStartupFailureAllowsReconnect();
        System.out.println("PhoneServiceConnectionTest: OK");
    }

    private static void launchChecksApiWhileComputerLinkStarts() {
        Host host = new Host();
        host.connection.launch();
        eq("Checking the models…", host.status);
        eq(0, host.phone.starts);
        host.runScheduledPoll(0);
        eq("Starting phone service…", host.status);
        eq(1, host.phone.starts);
        eq(0, host.apiChecks);

        host.ports = API_ONLY;
        host.runScheduledPoll(250);
        eq(1, host.apiChecks);
        eq(250L, host.scheduledDelay);
        eq(false, host.tapReconnect());
        host.ports = READY;
        host.runScheduledPoll(250);
        eq(3, host.portChecks);
        eq(2, host.apiChecks);
        eq(1, host.phone.starts);
        eq(null, host.scheduledDelay);
    }

    private static void readyLaunchAndReconnectSkipDispatch() {
        Host host = new Host();
        host.ports = READY;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq(1, host.apiChecks);
        host.connection.reconnect();
        host.runScheduledPoll(0);
        eq(2, host.apiChecks);
        eq(0, host.phone.starts);
    }

    private static void missingStarterShowsSetupInstruction() {
        Host host = new Host();
        host.connection.launch();
        host.runScheduledPoll(0);
        eq("Starting phone service…", host.status);
        host.phone.startup.onCommandResult(resultFor(
                host.phone.command, 0, "opos-gpu-link-starter-missing\n"));
        host.runScheduledPoll(250);
        eq("Set up the GPU Link start command in Termux, then tap Reconnect.", host.instruction);
        eq(true, host.reconnectButton.isEnabled());
        host.runScheduledPoll(2000);
        eq(true, host.reconnectButton.isEnabled());
        eq(0, host.apiChecks);
        eq(1, host.phone.starts);
        host.ports = READY;
        host.runScheduledPoll(2000);
        eq(1, host.apiChecks);
        eq(1, host.phone.starts);
    }

    private static void launchShowsMissingTermuxInstruction() {
        Host host = new Host();
        host.phone.installed = false;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq("Install Termux from F-Droid or GitHub, then tap Reconnect.", host.instruction);
        eq(true, host.reconnectButton.isEnabled());
        eq(0, host.phone.starts);
        eq(0, host.permissionRequests);
        host.runScheduledPoll(2000);
        eq(2, host.portChecks);
        eq(0, host.apiChecks);
    }

    private static void permissionDenialShowsSettingsInstruction() {
        Host host = new Host();
        host.phone.allowed = false;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq(List.of("com.termux.permission.RUN_COMMAND"), host.permissions);
        eq(true, host.connection.permissionPending());
        eq(false, host.tapReconnect());
        eq(null, host.scheduledDelay);

        host.connection.permissionResult(host.permissionRequestCode + 1);
        eq(true, host.connection.permissionPending());
        eq(null, host.scheduledDelay);
        host.connection.permissionResult(host.permissionRequestCode);
        eq(false, host.connection.permissionPending());
        host.runScheduledPoll(0);
        eq("Allow the Termux command permission for GPU Link in Android Settings, then tap Reconnect.",
                host.instruction);
        eq(true, host.reconnectButton.isEnabled());
        eq(2, host.portChecks);
        eq(0, host.phone.starts);
        eq(1, host.permissionRequests);
        eq(2000L, host.scheduledDelay);
    }

    private static void permissionGrantRechecksPortBeforeDispatch() {
        Host host = new Host();
        host.phone.allowed = false;
        host.connection.launch();
        host.runScheduledPoll(0);
        host.phone.allowed = true;
        host.connection.permissionResult(host.permissionRequestCode);
        eq(0, host.phone.starts);
        host.runScheduledPoll(0);
        eq(2, host.portChecks);
        eq(1, host.phone.starts);
        eq("Starting phone service…", host.status);
        host.ports = READY;
        host.runScheduledPoll(250);
        eq(1, host.apiChecks);

        Host alreadyListening = new Host();
        alreadyListening.phone.allowed = false;
        alreadyListening.connection.launch();
        alreadyListening.runScheduledPoll(0);
        alreadyListening.phone.allowed = true;
        alreadyListening.ports = READY;
        alreadyListening.connection.permissionResult(alreadyListening.permissionRequestCode);
        alreadyListening.runScheduledPoll(0);
        eq(1, alreadyListening.apiChecks);
        eq(0, alreadyListening.phone.starts);
    }

    private static void startFailureAllowsReconnect() {
        Host host = new Host();
        host.phone.blocked = true;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq("Could not start the phone service. Tap Reconnect.", host.instruction);
        eq(2000L, host.scheduledDelay);
        host.phone.blocked = false;
        eq(true, host.tapReconnect());
        host.runScheduledPoll(0);
        eq(1, host.phone.starts);
    }

    private static void timeoutAllowsReconnect() {
        Host host = new Host();
        host.connection.launch();
        eq(false, host.tapReconnect());
        host.runScheduledPoll(0);
        for (int elapsed = 250; elapsed < 8000; elapsed += 250) {
            eq(false, host.tapReconnect());
            host.runScheduledPoll(250);
            eq("Starting phone service…", host.status);
            eq(null, host.instruction);
            eq(1, host.phone.starts);
        }
        host.runScheduledPoll(250);
        eq("The phone service did not start in time. Tap Reconnect.", host.instruction);
        eq(0, host.apiChecks);
        eq(2000L, host.scheduledDelay);
        eq(true, host.connection.needsProbe());
        eq(true, host.reconnectButton.isEnabled());
        host.runScheduledPoll(2000);
        eq(2000L, host.scheduledDelay);
        eq(1, host.phone.starts);
        eq(0, host.apiChecks);
        eq(true, host.tapReconnect());
        eq(1, host.pairingFailureClears);
        eq(false, host.tapReconnect());
        eq("Checking the models…", host.status);
        eq(null, host.instruction);
        host.runScheduledPoll(0);
        eq("Starting phone service…", host.status);
        eq(2, host.phone.starts);
        host.ports = READY;
        host.runScheduledPoll(250);
        eq(1, host.apiChecks);
    }

    private static void startupFailureKeepsListeningApiAvailable() {
        Host host = new Host();
        host.ports = API_ONLY;
        host.phone.blocked = true;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq(1, host.apiChecks);
        eq(null, host.instruction);
        eq(2000L, host.scheduledDelay);
        host.phone.blocked = false;
        host.runScheduledPoll(2000);
        eq(2, host.apiChecks);
        eq(null, host.instruction);
        eq(0, host.phone.starts);
        host.ports = READY;
        host.runScheduledPoll(2000);
        eq(3, host.apiChecks);
        eq(false, host.connection.needsProbe());
    }

    private static void apiLossAfterStartupFailureAllowsReconnect() {
        Host host = new Host();
        host.ports = API_ONLY;
        host.phone.blocked = true;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq(1, host.apiChecks);
        eq(true, host.connection.needsProbe());
        host.completeSnapshot();
        eq(false, host.reconnectButton.isEnabled());

        host.ports = DOWN;
        host.runScheduledPoll(2000);
        eq(true, host.reconnectButton.isEnabled());
        eq(2000L, host.scheduledDelay);

        host.phone.blocked = false;
        host.ports = API_ONLY;
        host.runScheduledPoll(2000);
        eq(2, host.apiChecks);
        host.completeSnapshot();
        eq(false, host.reconnectButton.isEnabled());
        eq(0, host.phone.starts);
    }

    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + " but got " + actual);
        }
    }

    private static final class Host implements PhoneServiceConnection.Host {
        final PhoneServiceStartupTest.Fixture phone = new PhoneServiceStartupTest.Fixture();
        final PhoneServiceConnection connection = new PhoneServiceConnection(phone, phone.startup, this);
        final Button reconnectButton = new Button(phone);
        boolean offline = true;
        boolean polling;
        int pairingFailureClears;
        Ports ports = DOWN;
        Long scheduledDelay;
        String status;
        String instruction;
        int portChecks;
        int apiChecks;
        int permissionRequests;
        int permissionRequestCode;
        List<String> permissions;

        Host() {
            connection.bindReconnectButton(reconnectButton, () -> pairingFailureClears++);
            updateReconnectButton();
        }

        boolean tapReconnect() {
            return reconnectButton.isEnabled() && reconnectButton.performClick();
        }

        private void updateReconnectButton() {
            connection.updateReconnectButton(reconnectButton, offline, polling, false);
        }

        void completeSnapshot() {
            offline = false;
            updateReconnectButton();
        }

        void runScheduledPoll(long delayMs) {
            eq(delayMs, scheduledDelay);
            scheduledDelay = null;
            phone.now += delayMs;
            refresh();
        }

        private void refresh() {
            if (!connection.permissionPending() && !connection.pollPhonePort(true)) apiChecks++;
        }

        @Override public void schedule(long delayMs) { scheduledDelay = delayMs; }

        @Override public void probePhonePort() {
            portChecks++;
            polling = true;
            updateReconnectButton();
            eq(false, tapReconnect());
            polling = false;
            connection.finishProbe(ports);
            updateReconnectButton();
        }

        @Override public void checkApi() {
            apiChecks++;
            if (connection.needsProbe()) schedule(connection.apiPollDelay(2000));
        }

        @Override public void showApiUnavailable() {
            offline = true;
            updateReconnectButton();
        }

        @Override public void showStatus(int message) {
            status = text(message);
            instruction = null;
            updateReconnectButton();
        }

        @Override public void showFailure(int detail) {
            instruction = text(detail);
            updateReconnectButton();
        }

        @Override public void requestPermissions(String[] requested, int requestCode) {
            permissions = Arrays.asList(requested);
            permissionRequestCode = requestCode;
            permissionRequests++;
        }

        private static String text(int resource) {
            String name = switch (resource) {
                case R.string.connecting -> "connecting";
                case R.string.phone_service_starting -> "phone_service_starting";
                case R.string.phone_service_termux_missing -> "phone_service_termux_missing";
                case R.string.phone_service_starter_missing -> "phone_service_starter_missing";
                case R.string.phone_service_permission_denied -> "phone_service_permission_denied";
                case R.string.phone_service_start_timeout -> "phone_service_start_timeout";
                case R.string.phone_service_start_failed -> "phone_service_start_failed";
                default -> throw new AssertionError("Unexpected resource " + resource);
            };
            try {
                return TestStrings.string(name);
            } catch (Exception e) {
                throw new AssertionError("Cannot load string " + name, e);
            }
        }
    }
}
