package os.opos.launcher;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static os.opos.launcher.PhoneServiceStartup.Port.*;

public final class PhoneServiceConnectionTest {
    public static void main(String[] args) {
        launchPollsUntilListener();
        launchShowsMissingTermuxInstruction();
        permissionDenialShowsSettingsInstruction();
        permissionGrantRechecksPortBeforeDispatch();
        timeoutAllowsReconnect();
        System.out.println("PhoneServiceConnectionTest: OK");
    }

    private static void launchPollsUntilListener() {
        Host host = new Host();
        host.connection.launch();
        eq("Checking the models…", host.status);
        eq(0, host.phone.starts);
        host.runScheduledPoll(0);
        eq("Starting phone service…", host.status);
        eq(1, host.phone.starts);
        eq(0, host.apiChecks);

        host.runScheduledPoll(250);
        eq("Starting phone service…", host.status);
        eq(1, host.phone.starts);
        host.port = LISTENING;
        host.runScheduledPoll(250);
        eq(3, host.portChecks);
        eq(1, host.apiChecks);
        eq(1, host.phone.starts);
        eq(null, host.scheduledDelay);
    }

    private static void launchShowsMissingTermuxInstruction() {
        Host host = new Host();
        host.phone.installed = false;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq("Install Termux from F-Droid or GitHub, then tap Reconnect.", host.instruction);
        eq(0, host.phone.starts);
        eq(0, host.permissionRequests);
        host.runScheduledPoll(2000);
        eq(1, host.portChecks);
        eq(1, host.apiChecks);
    }

    private static void permissionDenialShowsSettingsInstruction() {
        Host host = new Host();
        host.phone.allowed = false;
        host.connection.launch();
        host.runScheduledPoll(0);
        eq(List.of("com.termux.permission.RUN_COMMAND"), host.permissions);
        eq(true, host.connection.permissionPending());
        eq(null, host.scheduledDelay);

        host.connection.permissionResult(host.permissionRequestCode + 1);
        eq(true, host.connection.permissionPending());
        eq(null, host.scheduledDelay);
        host.connection.permissionResult(host.permissionRequestCode);
        eq(false, host.connection.permissionPending());
        host.runScheduledPoll(0);
        eq("Allow the Termux command permission for GPU Link in Android Settings, then tap Reconnect.",
                host.instruction);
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
        host.port = LISTENING;
        host.runScheduledPoll(250);
        eq(1, host.apiChecks);

        Host alreadyListening = new Host();
        alreadyListening.phone.allowed = false;
        alreadyListening.connection.launch();
        alreadyListening.runScheduledPoll(0);
        alreadyListening.phone.allowed = true;
        alreadyListening.port = LISTENING;
        alreadyListening.connection.permissionResult(alreadyListening.permissionRequestCode);
        alreadyListening.runScheduledPoll(0);
        eq(1, alreadyListening.apiChecks);
        eq(0, alreadyListening.phone.starts);
    }

    private static void timeoutAllowsReconnect() {
        Host host = new Host();
        host.connection.launch();
        host.runScheduledPoll(0);
        for (int elapsed = 250; elapsed < 8000; elapsed += 250) {
            host.runScheduledPoll(250);
            eq("Starting phone service…", host.status);
            eq(null, host.instruction);
            eq(1, host.phone.starts);
        }
        host.runScheduledPoll(250);
        eq("The phone service did not start in time. Tap Reconnect.", host.instruction);
        eq(0, host.apiChecks);
        eq(2000L, host.scheduledDelay);
        eq(false, host.connection.needsProbe());

        host.connection.reconnect();
        eq("Checking the models…", host.status);
        eq(null, host.instruction);
        host.runScheduledPoll(0);
        eq("Starting phone service…", host.status);
        eq(2, host.phone.starts);
        host.port = LISTENING;
        host.runScheduledPoll(250);
        eq(1, host.apiChecks);
    }

    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + " but got " + actual);
        }
    }

    private static final class Host implements PhoneServiceConnection.Host {
        final PhoneServiceStartupTest.Fixture phone = new PhoneServiceStartupTest.Fixture();
        final PhoneServiceConnection connection = new PhoneServiceConnection(phone, phone.startup, this);
        PhoneServiceStartup.Port port = REFUSED;
        Long scheduledDelay;
        String status;
        String instruction;
        int portChecks;
        int apiChecks;
        int permissionRequests;
        int permissionRequestCode;
        List<String> permissions;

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
            connection.finishProbe(port);
        }

        @Override public void checkApi() { refresh(); }

        @Override public void showStatus(int message) {
            status = text(message);
            instruction = null;
        }

        @Override public void showFailure(int detail) { instruction = text(detail); }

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
                case R.string.phone_service_permission_denied -> "phone_service_permission_denied";
                case R.string.phone_service_start_timeout -> "phone_service_start_timeout";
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
