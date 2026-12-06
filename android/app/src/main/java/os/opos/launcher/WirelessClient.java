package os.opos.launcher;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import javax.net.ssl.SSLSocket;

/** Owns the process-local wireless connection and its Android lifecycle. */
final class WirelessClient {
    private static final String ENABLED = "enabled";
    private static final String ADDRESS = "address";
    private static final String PORT = "port";
    private static final String PIN = "fingerprint";
    private static final String[] PANES = {"gpu", "g1", "g2", "g3"};
    private static WirelessClient instance;

    static WirelessClient get(Context context) {
        if (instance == null) instance = new WirelessClient(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService connections = Executors.newSingleThreadExecutor();
    private final ExecutorService snapshots = Executors.newSingleThreadExecutor();
    private final AiClient statusClient = new AiClient();
    private final SharedPreferences settings;
    private final ConnectivityManager networks;
    private final WirelessDiscovery discovery;
    private final Runnable reconnect = this::start;
    private final Runnable poll = this::pollWork;
    private WirelessPairing.Peer saved;
    private WirelessWifi wifi;
    private WirelessSession session;
    private WirelessSession enrolment;
    private boolean monitoring;
    private boolean visible;
    private boolean work;
    private boolean polling;
    private boolean interactive;
    private boolean snapshotObserved;
    private volatile boolean usbPreferred;
    private int delay = 1;
    private int candidate;

    private WirelessClient(Context context) {
        this.context = context;
        settings = context.getSharedPreferences("gpu_link_wireless", Context.MODE_PRIVATE);
        networks = context.getSystemService(ConnectivityManager.class);
        discovery = new WirelessDiscovery(context.getSystemService(NsdManager.class), main);
        try {
            saved = WirelessPairing.peer(settings.getString(ADDRESS, ""), settings.getString(PORT, ""),
                    settings.getString(PIN, ""));
        } catch (IllegalArgumentException invalid) {
            saved = null;
        }
    }

    boolean enabled() {
        return WirelessSession.enabled(settings.getBoolean(ENABLED, false));
    }

    boolean paired() {
        return saved != null;
    }

    void enable(boolean enabled) {
        settings.edit().putBoolean(ENABLED, enabled).apply();
        if (!enabled) {
            cancelPairing();
            snapshotObserved = false;
            work = false;
        }
        refresh();
        if (enabled && visible) pollWork();
    }

    void forget() {
        cancelPairing();
        settings.edit().remove(ADDRESS).remove(PORT).remove(PIN).apply();
        saved = null;
        snapshotObserved = false;
        work = false;
        refresh();
    }

    void visible(boolean shown) {
        visible = shown;
        refresh();
        if (enabled() && saved != null) pollWork();
    }

    boolean unlocked() {
        return context.getSystemService(PowerManager.class).isInteractive()
                && !context.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private final ConnectivityManager.NetworkCallback networkChanges = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) { refresh(); }
        @Override public void onLost(Network network) { refresh(); }
        @Override public void onLinkPropertiesChanged(Network network, LinkProperties properties) { refresh(); }
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) { refresh(); }
    };

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                interactive = false;
                cancelPairing();
            } else {
                interactive = context.getSystemService(PowerManager.class).isInteractive();
            }
            refresh();
        }
    };

    private void monitor(boolean needed) {
        if (monitoring == needed) return;
        monitoring = needed;
        if (needed) {
            interactive = context.getSystemService(PowerManager.class).isInteractive();
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            context.registerReceiver(screen, filter);
            networks.registerNetworkCallback(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), networkChanges, main);
        } else {
            networks.unregisterNetworkCallback(networkChanges);
            context.unregisterReceiver(screen);
        }
    }

    private void refresh() {
        boolean wanted = enabled() && (enrolment != null || saved != null && (visible || work));
        monitor(wanted);
        WirelessWifi next = wanted && interactive ? WirelessWifi.current(networks) : null;
        if (!Objects.equals(next, wifi)) {
            retire();
            discovery.stop();
            wifi = next;
            delay = 1;
            candidate = 0;
            cancelPairing();
        }
        if (wifi == null || saved == null || enrolment != null) {
            retire();
            discovery.stop();
            return;
        }
        discovery.start(wifi, saved.fingerprint());
        if (session == null && !main.hasCallbacks(reconnect)) start();
    }

    private void pollWork() {
        if (polling || !enabled() || saved == null) return;
        polling = true;
        snapshots.execute(() -> {
            JSONObject data = null;
            try {
                data = statusClient.getSnapshot();
            } catch (IOException | JSONException unavailable) {
                // A later snapshot can restore readiness.
            }
            JSONObject snapshot = data;
            main.post(() -> {
                polling = false;
                if (!enabled() || saved == null) return;
                work = false;
                usbPreferred = false;
                snapshotObserved = snapshot != null;
                if (snapshot != null) {
                    for (String pane : PANES) {
                        JSONObject answer = WirelessWorkPolicy.answer(snapshot, pane);
                        if (WirelessWorkPolicy.active(answer)
                                && !WirelessLinkHealth.INSTANCE.snapshot().interrupted(pane, answer.optString("id"))) {
                            work = true;
                            break;
                        }
                    }
                    usbPreferred = ComputerLinkState.usbPreferred(LinkWatcherService.cableConnected(context),
                            usbReady(snapshot.optJSONObject("gpu")));
                }
                refresh();
                main.removeCallbacks(poll);
                if (visible || work) main.postDelayed(poll, 2000);
            });
        });
    }

    static boolean usbReady(JSONObject gpu) {
        JSONObject link = gpu == null ? null : gpu.optJSONObject("link");
        JSONObject pc = link == null ? null : link.optJSONObject("pc");
        return pc != null && Boolean.TRUE.equals(pc.opt("usb_ready"));
    }

    private void start() {
        if (session != null || enrolment != null || wifi == null || saved == null || !snapshotObserved || usbPreferred) return;
        WirelessWifi selected = wifi;
        ArrayList<WirelessPairing.Peer> addresses = new ArrayList<>(discovery.hints());
        if (selected.allows(saved) && !addresses.contains(saved)) addresses.add(saved);
        if (addresses.isEmpty()) {
            retry(false);
            return;
        }
        WirelessPairing.Peer peer = addresses.get(Math.floorMod(candidate++, addresses.size()));
        WirelessSession attempt = new WirelessSession(WirelessLinkHealth.INSTANCE);
        session = attempt;
        connections.execute(() -> {
            try {
                WirelessTls.Identity identity = WirelessIdentity.load(false);
                try (SSLSocket tls = selected.dial(attempt, peer, identity, null)) {
                    tls.setSoTimeout(30000);
                    WirelessExchange.serve(tls, attempt, () -> attempt.attachLocal(loopback()),
                            new WirelessWorkPolicy(attempt, () -> usbPreferred));
                }
            } catch (IOException | GeneralSecurityException | SecurityException unavailable) {
                // Retry only while the selected Wi-Fi and stored pin are still eligible.
            } finally {
                boolean wasEstablished = attempt.authenticatedOnce();
                attempt.retire();
                main.post(() -> {
                    if (session != attempt) return;
                    session = null;
                    retry(wasEstablished);
                });
            }
        });
    }

    private void retry(boolean established) {
        if (established) delay = 1;
        main.postDelayed(reconnect, delay * 1000L);
        delay = WirelessSession.nextDelay(delay);
    }

    private void retire() {
        main.removeCallbacks(reconnect);
        if (session != null) {
            session.retire();
            session = null;
        }
    }

    WirelessSession pair(WirelessPairing.Invitation invite, WirelessExchange.Approval approval,
            Consumer<Boolean> result) {
        WirelessWifi selected = WirelessWifi.current(networks);
        if (!enabled() || !unlocked() || enrolment != null || selected == null
                || !selected.allows(invite.peer()) || !invite.current(System.currentTimeMillis() / 1000)) {
            main.post(() -> result.accept(false));
            return null;
        }
        retire();
        discovery.stop();
        wifi = selected;
        WirelessSession attempt = new WirelessSession(new WirelessLinkHealth());
        enrolment = attempt;
        refresh();
        connections.execute(() -> {
            boolean confirmed = false;
            try {
                WirelessTls.Identity identity = WirelessIdentity.load(true);
                byte[] leaf = identity.certificate().getEncoded();
                try (SSLSocket tls = selected.dial(attempt, invite.peer(), identity, leaf)) {
                    confirmed = WirelessExchange.pair(tls, invite, PlayPair.certFingerprint(leaf),
                            () -> attempt.attachLocal(loopback()), WirelessWorkPolicy::noLease,
                            code -> attempt.live() && approval.approve(code)
                                    && attempt.live() && unlocked());
                }
            } catch (IOException | GeneralSecurityException | SecurityException unavailable) {
                // The previous pairing remains available after a failed replacement.
            } finally {
                boolean allowed = confirmed;
                main.post(() -> {
                    if (enrolment != attempt) {
                        result.accept(false);
                        return;
                    }
                    cancelPairing();
                    if (allowed) {
                        saved = invite.peer();
                        settings.edit().putString(ADDRESS, saved.address().getHostAddress())
                                .putString(PORT, Integer.toString(saved.port()))
                                .putString(PIN, saved.fingerprint()).apply();
                    }
                    refresh();
                    if (allowed) pollWork();
                    result.accept(allowed);
                });
            }
        });
        return attempt;
    }

    void cancelPairing(WirelessSession attempt) {
        if (enrolment != attempt || attempt == null) return;
        cancelPairing();
        refresh();
    }

    private void cancelPairing() {
        if (enrolment == null) return;
        enrolment.retire();
        enrolment = null;
    }

    private static Socket loopback() throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", 8767), 5000);
            socket.setSoTimeout(25000);
            return socket;
        } catch (IOException failure) {
            socket.close();
            throw failure;
        }
    }
}
