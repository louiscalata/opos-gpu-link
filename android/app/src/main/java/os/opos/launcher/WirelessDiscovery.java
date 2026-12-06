package os.opos.launcher;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class WirelessDiscovery {
    private static final String TYPE = "_opos-gpulink-pc._tcp";
    private static final int MAX_HINTS = 8;
    private final NsdManager manager;
    private final Handler main;
    private final Map<String, WirelessPairing.Peer> hints = new LinkedHashMap<>();
    private NsdManager.DiscoveryListener listener;
    private String resolving;

    WirelessDiscovery(NsdManager manager, Handler main) {
        this.manager = manager;
        this.main = main;
    }

    List<WirelessPairing.Peer> hints() {
        return new java.util.ArrayList<>(hints.values());
    }

    @SuppressWarnings("deprecation")
    void start(WirelessWifi wifi, String pin) {
        if (listener != null) return;
        NsdManager.DiscoveryListener fresh = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
            @Override public void onStartDiscoveryFailed(String type, int error) {
                main.post(() -> { if (listener == this) stop(); });
            }

            @Override public void onServiceLost(NsdServiceInfo service) {
                main.post(() -> {
                    if (listener != this) return;
                    String name = service.getServiceName();
                    hints.remove(name);
                    if (name.equals(resolving)) resolving = null;
                });
            }

            @Override public void onServiceFound(NsdServiceInfo service) {
                main.post(() -> {
                    String name = service.getServiceName();
                    if (listener != this || resolving != null || hints.size() >= MAX_HINTS
                            || hints.containsKey(name)) return;
                    resolving = name;
                    try {
                        manager.resolveService(service, new NsdManager.ResolveListener() {
                            @Override public void onResolveFailed(NsdServiceInfo result, int error) {
                                main.post(() -> finish(null));
                            }

                            @Override public void onServiceResolved(NsdServiceInfo result) {
                                main.post(() -> finish(result));
                            }

                            private void finish(NsdServiceInfo result) {
                                if (listener != freshListener() || !name.equals(resolving)) return;
                                resolving = null;
                                if (result == null || result.getPort() < 1 || result.getPort() > 65535
                                        || !Arrays.equals(result.getAttributes().get("v"),
                                        WirelessPairing.ascii("2"))) return;
                                if (Build.VERSION.SDK_INT >= 33 && result.getNetwork() != null
                                        && !wifi.network().equals(result.getNetwork())) return;
                                List<InetAddress> addresses = Build.VERSION.SDK_INT >= 34
                                        ? result.getHostAddresses() : Arrays.asList(result.getHost());
                                for (InetAddress address : addresses) {
                                    if (address == null || !WirelessPairing.eligible(address)) continue;
                                    WirelessPairing.Peer peer = new WirelessPairing.Peer(address, result.getPort(), pin);
                                    if (wifi.allows(peer)) {
                                        hints.put(name, peer);
                                        break;
                                    }
                                }
                            }
                        });
                    } catch (IllegalArgumentException | IllegalStateException | SecurityException failed) {
                        resolving = null;
                    }
                });
            }

            private NsdManager.DiscoveryListener freshListener() {
                return this;
            }
        };
        listener = fresh;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                manager.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, wifi.network(), main::post, fresh);
            } else {
                manager.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, fresh);
            }
        } catch (IllegalArgumentException | IllegalStateException | SecurityException failed) {
            stop();
        }
    }

    void stop() {
        NsdManager.DiscoveryListener old = listener;
        listener = null;
        resolving = null;
        hints.clear();
        if (old != null) {
            try {
                manager.stopServiceDiscovery(old);
            } catch (IllegalArgumentException | IllegalStateException | SecurityException ignored) {
                // Discovery already stopped.
            }
        }
    }
}
