// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

final class AndroidPlayLink {
    private static final String CHANNEL = "play_computer_link";
    private static final int NOTIFICATION_ID = 1;
    private static final long INTERFACE_POLL_MS = 2000; // docs/PLAY-FLAVOR.md
    private static final Set<MainActivity> visible = new HashSet<>();
    private static volatile AndroidPlayLink active;
    private static volatile boolean hasVisibleActivity;
    private static boolean starting;
    private static MainActivity requester;
    private static Runnable afterStart;

    private final LinkWatcherService service;
    private final PlayForeground foreground = new PlayForeground();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ConnectivityManager connectivity;
    private final Runnable poll = this::poll;
    private final PlayLeaseLocks leaseLocks = new PlayLeaseLocks(new PlayLeaseLocks.Port() {
        public void holdFor(long remainingMillis) { updateLocks(remainingMillis); }
        public void release() { releaseLocks(); }
    }, new PlayLeaseLocks.Owner() {
        public void postDelayed(Runnable release, long remaining) { handler.postDelayed(release, remaining); }
        public void remove(Runnable release) { handler.removeCallbacks(release); }
    });
    private final PowerManager.WakeLock cpu;
    private final WifiManager.WifiLock wifi;
    private volatile List<PeerAdmission.Interface> interfaces = Collections.emptyList();
    private PlayLinkServer server;
    private boolean observing;
    private boolean stopped;
    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) { poll(); }
        @Override public void onLost(Network network) { poll(); }
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) { poll(); }
        @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) { poll(); }
    };

    AndroidPlayLink(LinkWatcherService service) {
        this.service = service;
        connectivity = service.getSystemService(ConnectivityManager.class);
        cpu = service.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opos:computer-link");
        cpu.setReferenceCounted(false);
        wifi = service.getApplicationContext().getSystemService(WifiManager.class)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "opos:computer-link");
        wifi.setReferenceCounted(false);
    }

    static void visible(MainActivity activity, boolean shown) {
        if (shown) {
            visible.add(activity);
            hasVisibleActivity = true;
            if (active != null && active.server != null) activity.renderPlayPairingNotice(active.server);
            ensureStarted(activity, null);
        } else {
            visible.remove(activity);
            hasVisibleActivity = !visible.isEmpty();
            if (requester == activity) {
                requester = null;
                afterStart = null;
            }
            if (ready()) active.poll();
        }
    }

    static boolean ready() {
        AndroidPlayLink link = active;
        return link != null && link.foreground.active();
    }

    static void ensureStarted(MainActivity activity, Runnable action) {
        if (!visible.contains(activity)) return;
        if (active != null && active.foreground.runIfActive(action)) return;
        if (action != null || !starting) {
            requester = activity;
            afterStart = action;
        }
        if (starting) return;
        starting = true;
        try {
            if (activity.startForegroundService(new Intent(activity, LinkWatcherService.class)) == null)
                finishStart(false);
        } catch (IllegalStateException | SecurityException restricted) {
            finishStart(false);
        }
    }

    private static void finishStart(boolean success) {
        starting = false;
        MainActivity activity = requester;
        Runnable action = afterStart;
        requester = null;
        afterStart = null;
        if (activity == null || !visible.contains(activity)) return;
        if (!success) activity.showPlayStartFailure(action);
        else if (action != null) action.run();
    }

    void start(Executor worker) {
        active = this;
        foreground.start(new PlayForeground.Port() {
            public boolean notificationsAllowed() {
                return service.getSystemService(NotificationManager.class).areNotificationsEnabled();
            }

            public void promote() {
                if (visible.isEmpty()) throw new IllegalStateException("Activity is stopped");
                NotificationManager notifications = service.getSystemService(NotificationManager.class);
                notifications.createNotificationChannel(new NotificationChannel(CHANNEL,
                        service.getString(R.string.play_link_notification_title), NotificationManager.IMPORTANCE_LOW));
                Notification notification = new Notification.Builder(service, CHANNEL)
                        .setSmallIcon(R.drawable.ic_status)
                        .setContentTitle(service.getText(R.string.play_link_notification_title))
                        .setContentText(service.getText(R.string.play_link_notification_body))
                        .setOngoing(true)
                        .build();
                service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            }
        }, worker, handler::post, this::initialize, this::open, result -> {
            if (result == PlayForeground.Result.FAILED) {
                finishStart(false);
                close();
                service.stopSelf();
            } else {
                finishStart(true);
            }
        });
    }

    private PlayLinkServer initialize() throws Exception {
        var identity = PlayTlsIdentity.load(service);
        return PlayAiLink.shared().createServer(AndroidPlayLink::bind, () -> interfaces, new AndroidNsdPort(service.getSystemService(NsdManager.class),
                        AndroidPlayLink::advertisement, handler),
                identity, () -> hasVisibleActivity
                        && !service.getSystemService(KeyguardManager.class).isKeyguardLocked(),
                AndroidPlayLink::threads);
    }

    private void open(PlayLinkServer initialized) {
        server = initialized;
        server.runtime.onLeaseChanged(() -> PlayLeaseLocks.updateOnOwner(
                Looper.myLooper() == handler.getLooper(),
                task -> {
                    if (!handler.post(task)) throw new RejectedExecutionException("Link handler stopped");
                }, this::updateLeaseLocks));
        for (MainActivity activity : visible) activity.renderPlayPairingNotice(server);
        try {
            connectivity.registerNetworkCallback(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback, handler);
            observing = true;
            refresh();
            updateLeaseLocks();
            PlayAiLink.shared().attach(server);
            handler.postDelayed(poll, INTERFACE_POLL_MS);
        } catch (Exception failure) {
            throw new IllegalStateException("Computer link initialization failed", failure);
        }
    }

    private static NsdServiceInfo advertisement() {
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("OPOS");
        info.setServiceType("_opos-gpulink._tcp.");
        info.setPort(PlayLinkServer.PORT);
        info.setAttribute("version", Integer.toString(LinkProto.PROTO));
        info.setAttribute("instance", UUID.randomUUID().toString());
        return info;
    }

    private static PlayLinkServer.Executors threads() {
        return new PlayLinkServer.Executors(Executors.newSingleThreadExecutor(),
                PlayLinkSocketRunner.connectionWorkers(), PlayLinkSocketRunner.connectionWorkers(),
                PlayLinkSocketRunner.connectionWorkers(), Executors.newSingleThreadScheduledExecutor());
    }

    private static ServerSocket bind(InterfacePollState.Binding binding) throws IOException {
        var address = binding.prefix().address();
        if (address.isAnyLocalAddress()) throw new IOException("Wildcard Play link binding");
        ServerSocket socket = new ServerSocket();
        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(address, PlayLinkServer.PORT), PlayLinkListener.MAX_CONNECTIONS);
            return socket;
        } catch (IOException | RuntimeException failure) {
            try { socket.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private List<PeerAdmission.Interface> scan() throws IOException {
        Set<String> upstream = new HashSet<>();
        Set<String> wlan = new HashSet<>();
        for (Network network : connectivity.getAllNetworks()) {
            LinkProperties properties = connectivity.getLinkProperties(network);
            NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
            if (properties == null || properties.getInterfaceName() == null) continue;
            String name = properties.getInterfaceName();
            upstream.add(name);
            if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) wlan.add(name);
        }
        Intent battery = service.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int plug = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        boolean wired = plug == BatteryManager.BATTERY_PLUGGED_USB || plug == BatteryManager.BATTERY_PLUGGED_AC;
        var enumeration = NetworkInterface.getNetworkInterfaces();
        var result = new ArrayList<PeerAdmission.Interface>();
        if (enumeration == null) return result;
        while (enumeration.hasMoreElements()) {
            var iface = enumeration.nextElement();
            String name = iface.getName();
            PeerAdmission.Kind kind = PeerAdmission.Kind.OTHER;
            if (iface.isLoopback()) kind = PeerAdmission.Kind.LOOPBACK;
            else if (wlan.contains(name)) kind = PeerAdmission.Kind.WIFI;
            else if (wired && !upstream.contains(name) && name.matches("(rndis|usb|ncm)[0-9]+"))
                kind = PeerAdmission.Kind.USB;
            var prefixes = new ArrayList<PeerAdmission.Prefix>();
            for (var entry : iface.getInterfaceAddresses()) {
                var address = entry.getAddress();
                prefixes.add(new PeerAdmission.Prefix(address, entry.getNetworkPrefixLength(),
                        address instanceof Inet6Address v6 ? v6.getScopeId() : 0));
            }
            result.add(new PeerAdmission.Interface(name, kind, iface.isUp(), prefixes));
        }
        return result;
    }

    private void refresh() throws IOException {
        try { interfaces = scan(); }
        catch (IOException | RuntimeException unavailable) { interfaces = Collections.emptyList(); }
        server.tick(!visible.isEmpty());
    }

    private void poll() {
        if (stopped) return;
        handler.removeCallbacks(poll);
        try {
            refresh();
            if (!server.wanted(!visible.isEmpty())) {
                close();
                service.stopSelf();
                return;
            }
            updateLeaseLocks();
        } catch (IOException | RuntimeException unavailable) {
            leaseLocks.release();
        }
        handler.postDelayed(poll, INTERFACE_POLL_MS);
    }

    private void updateLeaseLocks() {
        if (stopped) return;
        boolean connected = server.hasBindings();
        leaseLocks.update(connected, connected ? server.runtime.leaseRemainingMillis() : 0);
    }

    private void updateLocks(long remaining) {
        cpu.acquire(remaining);
        if (!wifi.isHeld()) wifi.acquire();
    }

    private void releaseLocks() {
        if (wifi.isHeld()) wifi.release();
        if (cpu.isHeld()) cpu.release();
    }

    static boolean openPairing() {
        if (!ready() || visible.isEmpty()) return false;
        try {
            var result = active.server.openPairingWindow();
            return result == PairingState.Open.OPENED || result == PairingState.Open.ALREADY_OPEN;
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    static PlayLinkServer currentServer() { return ready() ? active.server : null; }

    static void stop() {
        AndroidPlayLink link = active;
        if (link == null) return;
        link.close();
        link.service.stopSelf();
    }

    boolean stopped() { return stopped; }

    void close() {
        if (stopped) return;
        stopped = true;
        foreground.stop();
        if (active == this) {
            active = null;
            starting = false;
            requester = null;
            afterStart = null;
        }
        handler.removeCallbacks(poll);
        if (observing) {
            try { connectivity.unregisterNetworkCallback(callback); }
            catch (IllegalArgumentException alreadyRemoved) { }
        }
        leaseLocks.release();
        try {
            if (server != null) {
                server.runtime.onLeaseChanged(() -> { });
                server.stop();
            }
        }
        catch (IOException ignored) { }
        service.stopForeground(LinkWatcherService.STOP_FOREGROUND_REMOVE);
    }
}
