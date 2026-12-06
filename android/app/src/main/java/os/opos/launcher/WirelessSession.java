package os.opos.launcher;

import java.io.IOException;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

final class WirelessSession {
    private record Lease(String pane) {}
    private final WirelessLinkHealth health;
    private final Map<String, Lease> leases = new HashMap<>();
    private Socket socket;
    private Socket local;
    private long epoch;
    private boolean retired;

    WirelessSession(WirelessLinkHealth health) {
        this.health = health;
    }

    synchronized void attach(Socket socket) throws IOException {
        if (retired) {
            socket.close();
            throw new IOException("Wireless session retired");
        }
        this.socket = socket;
    }

    synchronized Socket attachLocal(Socket socket) throws IOException {
        if (!live()) {
            socket.close();
            throw new WirelessRelay.Refused();
        }
        local = socket;
        return socket;
    }

    synchronized boolean live() {
        WirelessLinkHealth.Snapshot state = health.snapshot();
        return !retired && (epoch == 0 || state.session == epoch && state.healthy);
    }

    synchronized boolean authenticatedOnce() {
        return epoch != 0;
    }

    synchronized void authenticated() throws IOException {
        if (!live()) throw new IOException("Wireless session retired");
        if (epoch == 0) epoch = health.connected();
    }

    synchronized boolean claim(String pane, String id, String lease) {
        if (!validLease(lease) || !live() || epoch == 0 || !health.claimAnswer(epoch, pane, id)) return false;
        leases.entrySet().removeIf(entry -> entry.getValue().pane().equals(pane));
        leases.put(lease, new Lease(pane));
        return true;
    }

    synchronized boolean permits(String lease, String pane) {
        Lease owner = leases.get(lease);
        return live() && epoch != 0 && owner != null
                && (pane == null || pane.equals(owner.pane()));
    }

    synchronized void release(String lease) {
        leases.remove(lease);
    }

    synchronized void dispatch(WirelessRelay.Request request, Socket local) throws IOException {
        synchronized (health) {
            if (!live()) throw new WirelessRelay.Refused();
            WirelessRelay.writeRequest(request, local.getOutputStream());
        }
    }

    synchronized void retire() {
        retired = true;
        if (epoch != 0) health.disconnected(epoch);
        close(local);
        close(socket);
        local = null;
        socket = null;
    }

    private static void close(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) {
            // The retired epoch cannot dispatch, even if close fails.
        }
    }

    static boolean validLease(String lease) {
        return lease != null && lease.matches("[0-9a-f]{32}");
    }

    static boolean enabled(Boolean stored) {
        return Boolean.TRUE.equals(stored);
    }

    static int nextDelay(int seconds) {
        return seconds <= 0 ? 1 : Math.min(15, seconds) * 2;
    }
}
