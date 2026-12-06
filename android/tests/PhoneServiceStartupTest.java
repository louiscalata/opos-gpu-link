package os.opos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ServiceInfo;

import java.util.Objects;

import static os.opos.launcher.PhoneServiceStartup.Port.*;
import static os.opos.launcher.PhoneServiceStartup.State.*;

public final class PhoneServiceStartupTest {
    public static void main(String[] args) {
        listenerSkipsTermux();
        startsInBackgroundAndWaitsForListener();
        missingOrIncompatibleTermux();
        permissionDeniedOrGranted();
        timeoutAllowsReconnectThroughTheSamePath();
        dispatchFailures();
        System.out.println("PhoneServiceStartupTest: OK");
    }

    private static void listenerSkipsTermux() {
        Fixture f = new Fixture();
        eq(CHECK_API, f.startup.advance(f, LISTENING, true));
        eq(CHECK_API, f.startup.advance(f, UNKNOWN, true));
        eq(0, f.packageChecks);
        eq(0, f.starts);
    }

    private static void startsInBackgroundAndWaitsForListener() {
        Fixture f = new Fixture();
        eq(STARTING, f.startup.advance(f, REFUSED, true));
        Intent command = f.command;
        eq("com.termux.RUN_COMMAND", command.getAction());
        eq("com.termux", command.getComponent().getPackageName());
        eq("com.termux.app.RunCommandService", command.getComponent().getClassName());
        eq("/data/data/com.termux/files/home/bin/opos-start",
                command.getStringExtra("com.termux.RUN_COMMAND_PATH"));
        eq("/data/data/com.termux/files/home", command.getStringExtra("com.termux.RUN_COMMAND_WORKDIR"));
        eq(true, command.getBooleanExtra("com.termux.RUN_COMMAND_BACKGROUND", false));

        f.now += PhoneServiceStartup.POLL_MS;
        eq(STARTING, f.startup.advance(f, REFUSED, true));
        eq(STARTING, f.startup.advance(f, UNKNOWN, true));
        eq(1, f.starts);
        eq(CHECK_API, f.startup.advance(f, LISTENING, true));
        eq(false, f.startup.waiting());
        eq(CHECK_API, f.startup.advance(f, LISTENING, true));
        eq(1, f.starts);
    }

    private static void missingOrIncompatibleTermux() {
        Fixture f = new Fixture();
        f.installed = false;
        eq(MISSING, f.startup.advance(f, REFUSED, true));
        f.installed = true;
        f.exported = false;
        eq(MISSING, f.startup.advance(f, REFUSED, true));
        f.exported = true;
        f.permissionOwner = "other.app";
        eq(MISSING, f.startup.advance(f, REFUSED, true));
        eq(0, f.starts);
        eq(false, f.startup.waiting());
    }

    private static void permissionDeniedOrGranted() {
        Fixture f = new Fixture();
        f.allowed = false;
        eq(NEEDS_PERMISSION, f.startup.advance(f, REFUSED, true));
        eq(DENIED, f.startup.advance(f, REFUSED, false));
        eq(0, f.starts);
        eq(false, f.startup.waiting());
        eq(CHECK_API, f.startup.advance(f, LISTENING, false));
        f.allowed = true;
        eq(STARTING, f.startup.advance(f, REFUSED, false));
        eq(1, f.starts);
    }

    private static void timeoutAllowsReconnectThroughTheSamePath() {
        Fixture f = new Fixture();
        eq(STARTING, f.startup.advance(f, REFUSED, true));
        f.now += 7999;
        eq(STARTING, f.startup.advance(f, REFUSED, true));
        f.now++;
        eq(TIMED_OUT, f.startup.advance(f, REFUSED, true));
        eq(false, f.startup.waiting());
        eq(1, f.starts);
        eq(STARTING, f.startup.advance(f, REFUSED, true));
        eq(2, f.starts);
        eq(CHECK_API, f.startup.advance(f, LISTENING, true));
    }

    private static void dispatchFailures() {
        Fixture f = new Fixture();
        f.disappeared = true;
        eq(MISSING, f.startup.advance(f, REFUSED, true));
        f.disappeared = false;
        f.revokeOnStart = true;
        eq(DENIED, f.startup.advance(f, REFUSED, false));
        f.allowed = true;
        f.revokeOnStart = false;
        f.blocked = true;
        eq(FAILED, f.startup.advance(f, REFUSED, true));
        eq(false, f.startup.waiting());
    }

    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + " but got " + actual);
        }
    }

    private static final class Fixture extends Context {
        long now = 100;
        final PhoneServiceStartup startup = new PhoneServiceStartup(() -> now);
        boolean installed = true, exported = true, allowed = true;
        boolean disappeared, revokeOnStart, blocked;
        String permissionOwner = "com.termux";
        int packageChecks, starts;
        Intent command;

        @Override public PackageManager getPackageManager() {
            packageChecks++;
            return new PackageManager() {
                @Override public ServiceInfo getServiceInfo(ComponentName component, int flags)
                        throws NameNotFoundException {
                    if (!installed) throw new NameNotFoundException();
                    ServiceInfo service = new ServiceInfo();
                    service.exported = exported;
                    service.permission = "com.termux.permission.RUN_COMMAND";
                    return service;
                }

                @Override public PermissionInfo getPermissionInfo(String permission, int flags) {
                    PermissionInfo info = new PermissionInfo();
                    info.packageName = permissionOwner;
                    return info;
                }
            };
        }

        @Override public int checkSelfPermission(String permission) {
            eq("com.termux.permission.RUN_COMMAND", permission);
            return allowed ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
        }

        @Override public ComponentName startService(Intent service) {
            if (revokeOnStart) {
                allowed = false;
                throw new SecurityException();
            }
            if (blocked) throw new IllegalStateException();
            if (disappeared) return null;
            starts++;
            command = service;
            return service.getComponent();
        }
    }
}
