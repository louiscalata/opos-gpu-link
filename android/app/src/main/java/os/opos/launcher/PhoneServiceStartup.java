package os.opos.launcher;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.SystemClock;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;

final class PhoneServiceStartup {
    static final String PERMISSION = "com.termux.permission.RUN_COMMAND";
    static final long POLL_MS = 250;
    static final PhoneServiceStartup INSTANCE = new PhoneServiceStartup(SystemClock::elapsedRealtime);
    private static final long TIMEOUT_MS = 8000;
    private static final int CONNECT_TIMEOUT_MS = 250;
    private static final String ACTION = "com.termux.RUN_COMMAND";
    private static final String HOME = "/data/data/com.termux/files/home";
    private static final String MISSING_STARTER_RESULT = "opos-gpu-link-starter-missing";
    private static final String START_SCRIPT = String.format(Locale.ROOT, """
            primary="$HOME/bin/opos-start-gpulink"
            fallback="$HOME/bin/gpulink-up.sh"
            if [ -f "$primary" ] && [ -x "$primary" ]; then
                exec "$primary"
            fi
            if [ -f "$fallback" ] && [ -x "$fallback" ]; then
                exec "$fallback"
            fi
            echo %s
            """, MISSING_STARTER_RESULT);
    private static final ComponentName SERVICE =
            new ComponentName("com.termux", "com.termux.app.RunCommandService");

    enum Port { LISTENING, REFUSED, UNKNOWN }
    enum State { CHECK_API, STARTING, MISSING, MISSING_STARTER, NEEDS_PERMISSION, DENIED, TIMED_OUT, FAILED }

    record Ports(Port api, Port link) {
        boolean ready() { return api == Port.LISTENING && link == Port.LISTENING; }
        boolean refused() { return api == Port.REFUSED || link == Port.REFUSED; }
    }

    private final LongSupplier clock;
    private long deadline;
    private PendingIntent resultIntent;
    private String resultAction;
    private boolean missingStarter;

    PhoneServiceStartup(LongSupplier clock) {
        this.clock = clock;
    }

    static Ports probe(IntFunction<Port> probePort) {
        return new Ports(probePort.apply(8765), probePort.apply(8767));
    }

    static Port probePort(int port) {
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MS);
            return Port.LISTENING;
        } catch (ConnectException refused) {
            return Port.REFUSED;
        } catch (IOException unavailable) {
            return Port.UNKNOWN;
        }
    }

    boolean waiting() {
        return deadline != 0;
    }

    State advance(Context context, Ports ports, boolean mayRequestPermission) {
        if (ports.ready()) return finish(State.CHECK_API);
        if (waiting()) {
            if (missingStarter) return finish(State.MISSING_STARTER);
            return clock.getAsLong() < deadline ? State.STARTING : finish(State.TIMED_OUT);
        }
        if (!ports.refused()) return State.FAILED;
        if (!hasRunCommand(context.getPackageManager())) return State.MISSING;
        State permissionState = mayRequestPermission ? State.NEEDS_PERMISSION : State.DENIED;
        if (!canRunCommand(context)) return permissionState;
        try {
            resultAction = "os.opos.launcher.PHONE_START_RESULT." + UUID.randomUUID();
            resultIntent = PendingIntent.getBroadcast(context, 0,
                    new Intent(resultAction).setClass(context, CommandResultReceiver.class),
                    PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_MUTABLE);
            Intent command = new Intent(ACTION).setComponent(SERVICE)
                    .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh")
                    .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", START_SCRIPT})
                    .putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME)
                    .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                    .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", resultIntent);
            if (context.startService(command) == null) return finish(State.MISSING);
            deadline = clock.getAsLong() + TIMEOUT_MS;
            return State.STARTING;
        } catch (SecurityException denied) {
            return finish(canRunCommand(context) ? State.FAILED : permissionState);
        } catch (IllegalStateException unavailable) {
            return finish(State.FAILED);
        }
    }

    private State finish(State state) {
        if (resultIntent != null) resultIntent.cancel();
        deadline = 0;
        resultIntent = null;
        resultAction = null;
        missingStarter = false;
        return state;
    }

    void onCommandResult(Intent intent) {
        if (!waiting() || !resultAction.equals(intent.getAction())) return;
        Bundle result = intent.getBundleExtra("result");
        if (result == null || result.getInt("exitCode", -1) != 0) return;
        String stdout = result.getString("stdout");
        missingStarter = stdout != null && MISSING_STARTER_RESULT.equals(stdout.trim());
    }

    public static final class CommandResultReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            INSTANCE.onCommandResult(intent);
        }
    }

    private static boolean hasRunCommand(PackageManager packages) {
        try {
            ServiceInfo service = packages.getServiceInfo(SERVICE, 0);
            return service.exported && PERMISSION.equals(service.permission)
                    && SERVICE.getPackageName().equals(packages.getPermissionInfo(PERMISSION, 0).packageName);
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    private static boolean canRunCommand(Context context) {
        return context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }
}
