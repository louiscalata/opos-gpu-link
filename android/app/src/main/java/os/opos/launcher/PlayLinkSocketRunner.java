package os.opos.launcher;

import java.io.IOException;
import java.net.SocketException;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/** The service supplies interface polls and request handling before starting this adapter. */
final class PlayLinkSocketRunner implements AutoCloseable {
    interface Interfaces { List<PeerAdmission.Interface> current(); }
    private final SSLServerSocket server;
    private final Interfaces interfaces;
    private final PlayLinkListener listener;
    private final ExecutorService workers;
    private final ScheduledExecutorService timers;
    private final PlayLinkTlsAdapter tls;
    private final AtomicBoolean closed = new AtomicBoolean();

    PlayLinkSocketRunner(SSLServerSocket server, Interfaces interfaces, PlayLinkListener listener,
                         PlayLinkTlsAdapter tls) {
        // gpu_link_server.py MAX_CONNECTIONS; the design requires a bounded accept queue.
        this(server, interfaces, listener, tls, new ThreadPoolExecutor(
                PlayLinkListener.MAX_CONNECTIONS, PlayLinkListener.MAX_CONNECTIONS,
                0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
                new ThreadPoolExecutor.AbortPolicy()), Executors.newSingleThreadScheduledExecutor());
    }

    PlayLinkSocketRunner(SSLServerSocket server, Interfaces interfaces, PlayLinkListener listener,
                         PlayLinkTlsAdapter tls, ExecutorService workers, ScheduledExecutorService timers) {
        this.server = server;
        this.interfaces = interfaces;
        this.listener = listener;
        this.tls = tls;
        this.workers = workers;
        this.timers = timers;
        // .design.md: interface poll every two seconds.
        timers.scheduleAtFixedRate(() -> {
            if (closed.get()) return;
            try { listener.poll(interfaces.current()); }
            catch (RuntimeException failure) {
                try { listener.poll(null); }
                catch (RuntimeException ignored) {
                    close();
                }
            }
        }, 2, 2, TimeUnit.SECONDS);
    }

    void serve() throws IOException {
        while (!closed.get()) {
            SSLSocket socket;
            try { socket = (SSLSocket) server.accept(); }
            catch (SocketException exception) {
                if (closed.get()) return;
                throw exception;
            }
            var port = new PlayLinkTlsAdapter.Port(socket);
            try { listener.accepted(port, interfaces.current()); }
            catch (RuntimeException failure) { port.close(); continue; }
            if (port.closed) continue;
            try {
                port.deadline = timers.schedule(() -> listener.handshakeTimedOut(port),
                        PlayLinkListener.HANDSHAKE_MS, TimeUnit.MILLISECONDS);
                if (port.handshake.getCount() == 0) port.deadline.cancel(false);
                workers.execute(() -> read(port));
            } catch (RejectedExecutionException refused) {
                listener.disconnected(port);
            }
        }
    }

    private void read(PlayLinkTlsAdapter.Port port) {
        byte[] bytes = new byte[4096];
        try {
            if (!port.handshake.await(PlayLinkListener.HANDSHAKE_MS, TimeUnit.MILLISECONDS)) return;
            if (!port.handshakeOk || port.closed) return;
            while (!closed.get() && !port.closed) {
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

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try { server.close(); } catch (IOException ignored) { }
        try { listener.stop(); }
        finally {
            timers.shutdownNow();
            workers.shutdownNow();
            tls.close();
        }
    }
}
