package os.opos.launcher;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

final class PlayLinkTlsAdapter implements PlayLinkListener.TlsPort, AutoCloseable {
    private final ExecutorService handshakes;

    PlayLinkTlsAdapter() {
        // gpu_link_server.py MAX_CONNECTIONS bounds the queue; the listener caps concurrent handshakes.
        this(new ThreadPoolExecutor(
                PlayLinkListener.MAX_HANDSHAKES, PlayLinkListener.MAX_HANDSHAKES,
                0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
                new ThreadPoolExecutor.AbortPolicy()));
    }

    PlayLinkTlsAdapter(ExecutorService handshakes) {
        this.handshakes = handshakes;
    }

    @Override public void begin(PlayLinkListener.SocketPort socket, String[] protocols, Callback callback) {
        var port = (Port) socket;
        handshakes.execute(() -> {
            if (port.closed) return;
            boolean ok = false;
            try {
                port.socket.setEnabledProtocols(protocols);
                port.socket.setSoTimeout((int) PlayLinkListener.HANDSHAKE_MS);
                port.socket.startHandshake();
                ok = true;
            } catch (IOException ignored) {
                // The listener closes the connection when the handshake fails.
            } finally {
                try {
                    callback.complete(ok);
                    port.handshakeOk = ok;
                } finally {
                    port.handshake.countDown();
                    if (port.deadline != null) port.deadline.cancel(false);
                }
            }
        });
    }

    @Override public void close() {
        handshakes.shutdownNow();
    }

    static final class Port implements PlayLinkListener.SocketPort {
        final SSLSocket socket;
        volatile boolean closed;
        volatile boolean handshakeOk;
        volatile ScheduledFuture<?> deadline;
        final CountDownLatch handshake = new CountDownLatch(1);
        Port(SSLSocket socket) { this.socket = socket; }
        public InetAddress peer() { return socket.getInetAddress(); }
        public int peerScope() {
            return peer() instanceof Inet6Address address ? address.getScopeId() : 0;
        }
        public InetSocketAddress local() { return (InetSocketAddress) socket.getLocalSocketAddress(); }
        public void close() {
            closed = true;
            handshake.countDown();
            if (deadline != null) deadline.cancel(false);
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}
