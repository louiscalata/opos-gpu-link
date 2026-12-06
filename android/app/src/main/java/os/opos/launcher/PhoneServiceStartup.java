package os.opos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.util.function.LongSupplier;

final class PhoneServiceStartup {
    static final String PERMISSION = "com.termux.permission.RUN_COMMAND";
    static final long POLL_MS = 250;
    private static final long TIMEOUT_MS = 8000;
    private static final int CONNECT_TIMEOUT_MS = 250;
    private static final String ACTION = "com.termux.RUN_COMMAND";
    private static final String HOME = "/data/data/com.termux/files/home";
    private static final ComponentName SERVICE =
            new ComponentName("com.termux", "com.termux.app.RunCommandService");

    enum Port { LISTENING, REFUSED, UNKNOWN }
    enum State { CHECK_API, STARTING, MISSING, NEEDS_PERMISSION, DENIED, TIMED_OUT, FAILED }

    private final LongSupplier clock;
    private long deadline;

    PhoneServiceStartup(LongSupplier clock) {
        this.clock = clock;
    }

    static Port probe() {
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress("127.0.0.1", 8765), CONNECT_TIMEOUT_MS);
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

    State advance(Context context, Port port, boolean mayRequestPermission) {
        if (port == Port.LISTENING) {
            deadline = 0;
            return State.CHECK_API;
        }
        if (waiting()) {
            if (clock.getAsLong() < deadline) return State.STARTING;
            deadline = 0;
            return State.TIMED_OUT;
        }
        if (port != Port.REFUSED) return State.CHECK_API;
        if (!hasRunCommand(context.getPackageManager())) return State.MISSING;
        State permissionState = mayRequestPermission ? State.NEEDS_PERMISSION : State.DENIED;
        if (!canRunCommand(context)) return permissionState;
        try {
            Intent command = new Intent(ACTION).setComponent(SERVICE)
                    .putExtra("com.termux.RUN_COMMAND_PATH", HOME + "/bin/opos-start")
                    .putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME)
                    .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
            if (context.startService(command) == null) return State.MISSING;
        } catch (SecurityException denied) {
            return canRunCommand(context) ? State.FAILED : permissionState;
        } catch (IllegalStateException unavailable) {
            return State.FAILED;
        }
        deadline = clock.getAsLong() + TIMEOUT_MS;
        return State.STARTING;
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
