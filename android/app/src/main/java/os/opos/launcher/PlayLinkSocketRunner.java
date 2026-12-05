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
            PlayLinkListener.MAX_CONNECTIONS, PlayLinkListener.MAX_CONNECTIONS,
            0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
            new ThreadPoolExecutor.AbortPolicy());
    private final java.util.concurrent.ScheduledExecutorService timers =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    private final ThreadPoolExecutor handshakes = new ThreadPoolExecutor(
            PlayLinkListener.MAX_HANDSHAKES, PlayLinkListener.MAX_HANDSHAKES,
            0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
            new ThreadPoolExecutor.AbortPolicy());
    private volatile boolean closed;

    PlayLinkSocketRunner(SSLServerSocket server, Interfaces interfaces, PlayLinkListener listener) {
        this.server = server;
        this.interfaces = interfaces;
        this.listener = listener;
        // .design.md: interface poll every two seconds.
        timers.scheduleAtFixedRate(() -> {
            if (closed) return;
            try { listener.poll(interfaces.current()); }
            catch (RuntimeException failure) {
                try { listener.poll(null); }
                catch (RuntimeException ignored) {
                    try { listener.stop(); }
                    catch (RuntimeException stopFailure) { closed = true; }
                }
            }
        }, 2, 2, TimeUnit.SECONDS);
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
            try { listener.accepted(port, interfaces.current()); }
            catch (RuntimeException failure) { port.close(); continue; }
            if (port.closed) continue;
            port.deadline = timers.schedule(() -> {
                if (port.handshake.getCount() != 0) listener.disconnected(port);
            }, PlayLinkListener.HANDSHAKE_MS, TimeUnit.MILLISECONDS);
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
                if (listener.handedOff(port) && !listener.retainedEnrolment(port)) return;
                long remaining = listener.readRemaining(port);
                if (remaining == 0) { listener.disconnected(port); return; }
                port.socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, remaining));
                int count;
                try { count = port.socket.getInputStream().read(bytes); }
                catch (java.net.SocketTimeoutException timeout) {
                    continue;
                }
                if (count < 0) break;
                listener.read(port, java.util.Arrays.copyOf(bytes, count));
                if (listener.handedOff(port) && !listener.retainedEnrolment(port)) return;
            }
        } catch (IOException | InterruptedException ignored) {
            // Closing a socket interrupts a blocked handshake or read.
        } finally {
            if (!listener.handedOff(port) || listener.retainedEnrolment(port)) listener.disconnected(port);
        }
    }

    // gpu_link_server.py MAX_CONNECTIONS bounds admitted sockets; the handshake pool has
    // MAX_HANDSHAKES workers and a queue no larger than the connection cap.
    PlayLinkListener.TlsPort tlsFactory() {
        return (socket, protocols, callback) -> {
            Port port = (Port) socket;
            handshakes.execute(() -> {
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
                    if (port.deadline != null) port.deadline.cancel(false);
                    callback.complete(ok);
                    port.handshake.countDown();
                }
            });
        };
    }

    @Override public void close() {
        closed = true;
        try { server.close(); } catch (IOException ignored) { }
        listener.stop();
        timers.shutdownNow();
        workers.shutdownNow();
        handshakes.shutdownNow();
    }

    static final class Port implements PlayLinkListener.SocketPort {
        final SSLSocket socket;
        volatile boolean closed;
        volatile boolean handshakeOk;
        volatile java.util.concurrent.ScheduledFuture<?> deadline;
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
