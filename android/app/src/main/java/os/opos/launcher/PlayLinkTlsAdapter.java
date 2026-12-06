package os.opos.launcher;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;

final class PlayLinkTlsAdapter implements PlayLinkListener.TlsPort, AutoCloseable {
    private final ExecutorService handshakes;
    private final Supplier<SSLEngine> engines;

    PlayLinkTlsAdapter(SSLContext context) {
        // gpu_link_server.py MAX_CONNECTIONS bounds the queue; the listener caps concurrent handshakes.
        this(context::createSSLEngine, new ThreadPoolExecutor(
                PlayLinkListener.MAX_HANDSHAKES, PlayLinkListener.MAX_HANDSHAKES,
                0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
                new ThreadPoolExecutor.AbortPolicy()));
    }

    PlayLinkTlsAdapter(Supplier<SSLEngine> engines, ExecutorService handshakes) {
        this.engines = engines;
        this.handshakes = handshakes;
    }

    Port port(Socket socket, ScheduledExecutorService timers) {
        return new Port(socket, new PlayTlsTransport(socket, engines.get()), timers);
    }

    @Override public void begin(PlayLinkListener.SocketPort socket, String[] protocols, Callback callback) {
        var port = (Port) socket;
        handshakes.execute(() -> {
            if (port.closed) return;
            boolean ok = false;
            try {
                port.socket.setSoTimeout((int) PlayLinkListener.HANDSHAKE_MS);
                port.transport.handshake();
                ok = true;
            } catch (IOException | RuntimeException ignored) {
                port.transport.close();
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

    @Override public void write(PlayLinkListener.SocketPort socket, byte[] response, LongSupplier remaining,
                                Runnable complete) throws IOException {
        var port = (Port) socket;
        port.transport.write(response, remaining, port.timers, complete);
    }

    @Override public void close() {
        handshakes.shutdownNow();
    }

    static final class Port implements PlayLinkListener.SocketPort {
        private final Socket socket;
        private final ScheduledExecutorService timers;
        final PlayTlsTransport transport;
        volatile boolean closed;
        volatile boolean handshakeOk;
        volatile ScheduledFuture<?> deadline;
        final CountDownLatch handshake = new CountDownLatch(1);
        Port(Socket socket, PlayTlsTransport transport, ScheduledExecutorService timers) {
            this.socket = socket;
            this.transport = transport;
            this.timers = timers;
        }
        public InetAddress peer() { return socket.getInetAddress(); }
        public int peerScope() {
            return peer() instanceof Inet6Address address ? address.getScopeId() : 0;
        }
        public InetSocketAddress local() { return (InetSocketAddress) socket.getLocalSocketAddress(); }
        public boolean hasBufferedInput() { return transport.hasBufferedInput(); }
        public void close() {
            closed = true;
            handshake.countDown();
            if (deadline != null) deadline.cancel(false);
            transport.close();
        }
    }
}
