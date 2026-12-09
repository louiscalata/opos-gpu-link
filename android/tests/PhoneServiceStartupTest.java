package os.opos.launcher;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import java.util.Objects;

import os.opos.launcher.PhoneServiceStartup.Ports;

import static os.opos.launcher.PhoneServiceStartup.Port.*;
import static os.opos.launcher.PhoneServiceStartup.State.*;

public final class PhoneServiceStartupTest {
    static final Ports READY = new Ports(LISTENING, LISTENING);
    static final Ports DOWN = new Ports(REFUSED, REFUSED);
    static final Ports API_ONLY = new Ports(LISTENING, REFUSED);
    static final Ports LINK_ONLY = new Ports(REFUSED, LISTENING);
    private static final Ports UNKNOWN_PORTS = new Ports(UNKNOWN, UNKNOWN);

    public static void main(String[] args) throws IOException, InterruptedException {
        probeChecksBothPorts();
        listenersSkipTermux();
        startsInBackgroundAndWaitsForListener();
        selectsExecutableStarterAndReportsWhenMissing();
        missingOrIncompatibleTermux();
        permissionDeniedOrGranted();
        timeoutAllowsReconnectThroughTheSamePath();
        dispatchFailures();
        System.out.println("PhoneServiceStartupTest: OK");
    }

    private static void probeChecksBothPorts() {
        List<Integer> probed = new ArrayList<>();
        Ports ports = PhoneServiceStartup.probe(port -> {
            probed.add(port);
            return port == 8765 ? LISTENING : REFUSED;
        });
        eq(List.of(8765, 8767), probed);
        eq(API_ONLY, ports);
    }

    private static void listenersSkipTermux() {
        Fixture f = new Fixture();
        eq(CHECK_API, f.startup.advance(f, READY, true));
        eq(FAILED, f.startup.advance(f, UNKNOWN_PORTS, true));
        eq(0, f.packageChecks);
        eq(0, f.starts);
    }

    private static void startsInBackgroundAndWaitsForListener() {
        Fixture f = new Fixture();
        eq(STARTING, f.startup.advance(f, API_ONLY, true));
        Intent command = f.command;
        eq("com.termux.RUN_COMMAND", command.getAction());
        eq("com.termux", command.getComponent().getPackageName());
        eq("com.termux.app.RunCommandService", command.getComponent().getClassName());
        eq("/data/data/com.termux/files/usr/bin/sh",
                command.getStringExtra("com.termux.RUN_COMMAND_PATH"));
        eq("/data/data/com.termux/files/home", command.getStringExtra("com.termux.RUN_COMMAND_WORKDIR"));
        eq(true, command.getBooleanExtra("com.termux.RUN_COMMAND_BACKGROUND", false));

        PendingIntent result = resultIntent(command);
        eq(PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT, result.flags);
        eq(PhoneServiceStartup.CommandResultReceiver.class.getName(), result.intent.getComponent().getClassName());
        f.now += PhoneServiceStartup.POLL_MS;
        eq(STARTING, f.startup.advance(f, API_ONLY, true));
        eq(STARTING, f.startup.advance(f, LINK_ONLY, true));
        eq(STARTING, f.startup.advance(f, UNKNOWN_PORTS, true));
        eq(1, f.starts);
        eq(CHECK_API, f.startup.advance(f, READY, true));
        eq(false, f.startup.waiting());
        eq(true, result.cancelled);
        eq(CHECK_API, f.startup.advance(f, READY, true));
        eq(1, f.starts);
    }

    private static void selectsExecutableStarterAndReportsWhenMissing() throws IOException, InterruptedException {
        Fixture f = new Fixture();
        eq(STARTING, f.startup.advance(f, DOWN, true));
        Path home = Files.createTempDirectory("opos-starter-");
        try {
            Path bin = Files.createDirectory(home.resolve("bin"));
            fixtureStarter(bin.resolve("opos-start"), "bare");
            Path primary = fixtureStarter(bin.resolve("opos-start-gpulink"), "primary");
            Path fallback = fixtureStarter(bin.resolve("gpulink-up.sh"), "fallback");
            eq("primary", runStarter(f.command, home));
            if (!primary.toFile().setExecutable(false)) throw new IOException("Could not disable fixture");
            eq("fallback", runStarter(f.command, home));
            Files.delete(primary);
            eq("fallback", runStarter(f.command, home));
            Files.delete(fallback);

            String missing = runStarter(f.command, home);
            eq("opos-gpu-link-starter-missing", missing);
            f.startup.onCommandResult(resultFor(f.command, 1, missing));
            eq(STARTING, f.startup.advance(f, API_ONLY, true));
            Intent lateResult = resultFor(f.command, 0, missing);
            f.now += 8000;
            eq(TIMED_OUT, f.startup.advance(f, API_ONLY, true));
            eq(STARTING, f.startup.advance(f, API_ONLY, true));
            f.startup.onCommandResult(lateResult);
            eq(STARTING, f.startup.advance(f, API_ONLY, true));
            f.startup.onCommandResult(resultFor(f.command, 0, missing));
            eq(MISSING_STARTER, f.startup.advance(f, API_ONLY, true));
            eq(false, f.startup.waiting());
        } finally {
            try (var paths = Files.walk(home)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static Path fixtureStarter(Path path, String result) throws IOException {
        Files.writeString(path, "#!/bin/sh\necho " + result + "\n");
        if (!path.toFile().setExecutable(true)) throw new IOException("Could not enable fixture");
        return path;
    }

    private static String runStarter(Intent command, Path home) throws IOException, InterruptedException {
        String[] arguments = command.getStringArrayExtra("com.termux.RUN_COMMAND_ARGUMENTS");
        eq("-c", arguments[0]);
        ProcessBuilder shell = new ProcessBuilder("/bin/sh", arguments[0], arguments[1]);
        shell.environment().put("HOME", home.toString());
        Process process = shell.redirectErrorStream(true).start();
        try (var stdout = process.getInputStream()) {
            String output = new String(stdout.readAllBytes(), StandardCharsets.UTF_8).trim();
            eq(0, process.waitFor());
            return output;
        }
    }

    private static PendingIntent resultIntent(Intent command) {
        return command.getPendingIntentExtra("com.termux.RUN_COMMAND_PENDING_INTENT");
    }

    static Intent resultFor(Intent command, int exitCode, String stdout) {
        Bundle result = new Bundle();
        result.putInt("exitCode", exitCode);
        result.putString("stdout", stdout);
        return new Intent(resultIntent(command).intent.getAction()).putExtra("result", result);
    }

    private static void missingOrIncompatibleTermux() {
        Fixture f = new Fixture();
        f.installed = false;
        eq(MISSING, f.startup.advance(f, DOWN, true));
        f.installed = true;
        f.exported = false;
        eq(MISSING, f.startup.advance(f, DOWN, true));
        f.exported = true;
        f.permissionOwner = "other.app";
        eq(MISSING, f.startup.advance(f, DOWN, true));
        eq(0, f.starts);
        eq(false, f.startup.waiting());
    }

    private static void permissionDeniedOrGranted() {
        Fixture f = new Fixture();
        f.allowed = false;
        eq(NEEDS_PERMISSION, f.startup.advance(f, DOWN, true));
        eq(DENIED, f.startup.advance(f, DOWN, false));
        eq(0, f.starts);
        eq(false, f.startup.waiting());
        eq(CHECK_API, f.startup.advance(f, READY, false));
        f.allowed = true;
        eq(STARTING, f.startup.advance(f, DOWN, false));
        eq(1, f.starts);
    }

    private static void timeoutAllowsReconnectThroughTheSamePath() {
        Fixture f = new Fixture();
        eq(STARTING, f.startup.advance(f, DOWN, true));
        f.now += 7999;
        eq(STARTING, f.startup.advance(f, DOWN, true));
        f.now++;
        eq(TIMED_OUT, f.startup.advance(f, DOWN, true));
        eq(false, f.startup.waiting());
        eq(1, f.starts);
        eq(STARTING, f.startup.advance(f, DOWN, true));
        eq(2, f.starts);
        eq(CHECK_API, f.startup.advance(f, READY, true));
    }

    private static void dispatchFailures() {
        Fixture f = new Fixture();
        f.disappeared = true;
        eq(MISSING, f.startup.advance(f, DOWN, true));
        f.disappeared = false;
        f.revokeOnStart = true;
        eq(DENIED, f.startup.advance(f, DOWN, false));
        f.allowed = true;
        f.revokeOnStart = false;
        f.blocked = true;
        eq(FAILED, f.startup.advance(f, DOWN, true));
        eq(false, f.startup.waiting());
    }

    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected " + expected + " but got " + actual);
        }
    }

    static final class Fixture extends Context {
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
