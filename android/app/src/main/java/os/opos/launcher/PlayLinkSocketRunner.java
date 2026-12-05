package os.opos.launcher;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** The service supplies interface polls and request handling before starting this adapter. */
final class PlayLinkSocketRunner implements AutoCloseable {
    interface Interfaces { List<PeerAdmission.Interface> current(); }
    private final SSLServerSocket server;
    private final Interfaces interfaces;
    private final PlayLinkListener listener;
    // gpu_link_server.py MAX_CONNECTIONS; the design requires a bounded accept queue.
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            PlayLinkListener.MAX_HANDSHAKES, PlayLinkListener.MAX_HANDSHAKES,
            0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
            new ThreadPoolExecutor.AbortPolicy());
    private volatile boolean closed;

    PlayLinkSocketRunner(SSLServerSocket server, Interfaces interfaces, PlayLinkListener listener) {
        this.server = server;
        this.interfaces = interfaces;
        this.listener = listener;
    }

    void serve() throws IOException {
        while (!closed) {
            SSLSocket socket;
            try { socket = (SSLSocket) server.accept(); }
            catch (SocketException exception) {
                if (closed) return;
                throw exception;
            }
            var port = new Port(socket);
            listener.accepted(port, interfaces.current());
            if (port.closed) continue;
            try {
                workers.execute(() -> read(port));
            } catch (java.util.concurrent.RejectedExecutionException refused) {
                listener.disconnected(port);
            }
        }
    }

    private void read(Port port) {
        byte[] bytes = new byte[4096];
        try {
            if (!port.handshake.await(PlayLinkListener.HANDSHAKE_MS, TimeUnit.MILLISECONDS)) return;
            if (!port.handshakeOk || port.closed) return;
            while (!closed && !port.closed) {
                port.socket.setSoTimeout(1000);
                int count;
                try { count = port.socket.getInputStream().read(bytes); }
                catch (java.net.SocketTimeoutException timeout) {
                    listener.poll(interfaces.current());
                    continue;
                }
                if (count < 0) break;
                listener.read(port, java.util.Arrays.copyOf(bytes, count));
            }
        } catch (IOException | InterruptedException ignored) {
            // Closing a socket interrupts a blocked handshake or read.
        } finally {
            listener.disconnected(port);
        }
    }

    static PlayLinkListener.TlsPort tlsFactory() {
        return (socket, protocols, callback) -> {
            Port port = (Port) socket;
            Thread thread = new Thread(() -> {
                boolean ok = false;
                try {
                    port.socket.setEnabledProtocols(protocols);
                    port.socket.setSoTimeout((int) PlayLinkListener.HANDSHAKE_MS);
                    port.socket.startHandshake();
                    ok = true;
                } catch (IOException ignored) {
                    port.close();
                } finally {
                    port.handshakeOk = ok;
                    callback.complete(ok);
                    port.handshake.countDown();
                }
            }, "play-link-tls");
            thread.start();
        };
    }

    @Override public void close() {
        closed = true;
        listener.stop();
        try { server.close(); } catch (IOException ignored) { }
        workers.shutdownNow();
    }

    static final class Port implements PlayLinkListener.SocketPort {
        final SSLSocket socket;
        volatile boolean closed;
        volatile boolean handshakeOk;
        final java.util.concurrent.CountDownLatch handshake = new java.util.concurrent.CountDownLatch(1);
        Port(SSLSocket socket) { this.socket = socket; }
        public java.net.InetAddress peer() { return socket.getInetAddress(); }
        public int peerScope() {
            return peer() instanceof java.net.Inet6Address address ? address.getScopeId() : 0;
        }
        public InetSocketAddress local() { return (InetSocketAddress) socket.getLocalSocketAddress(); }
        public void close() {
            closed = true;
            try { socket.close(); } catch (IOException ignored) { }
        }
    }
}
