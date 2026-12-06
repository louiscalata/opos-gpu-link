package os.opos.launcher;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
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

/** The service supplies interface polls and request handling before starting this adapter. */
final class PlayLinkSocketRunner implements AutoCloseable {
    interface Interfaces { List<PeerAdmission.Interface> current(); }
    private final ServerSocket server;
    private final Interfaces interfaces;
    private final PlayLinkListener listener;
    private final ExecutorService workers;
    private final ExecutorService handlers;
    private final ScheduledExecutorService timers;
    private final PlayLinkTlsAdapter tls;
    private final AtomicBoolean closed = new AtomicBoolean();

    PlayLinkSocketRunner(ServerSocket server, Interfaces interfaces, PlayLinkListener listener,
                         PlayLinkTlsAdapter tls) {
        // gpu_link_server.py MAX_CONNECTIONS; the design requires a bounded accept queue.
        this(server, interfaces, listener, tls, connectionWorkers(), connectionWorkers(),
                Executors.newSingleThreadScheduledExecutor());
    }

    static ExecutorService connectionWorkers() {
        return new ThreadPoolExecutor(PlayLinkListener.MAX_CONNECTIONS, PlayLinkListener.MAX_CONNECTIONS,
                0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(PlayLinkListener.MAX_CONNECTIONS),
                new ThreadPoolExecutor.AbortPolicy());
    }

    PlayLinkSocketRunner(ServerSocket server, Interfaces interfaces, PlayLinkListener listener,
                         PlayLinkTlsAdapter tls, ExecutorService workers, ExecutorService handlers,
                         ScheduledExecutorService timers) {
        this(server, interfaces, listener, tls, workers, handlers, timers, true);
    }

    PlayLinkSocketRunner(ServerSocket server, Interfaces interfaces, PlayLinkListener listener,
                         PlayLinkTlsAdapter tls, ExecutorService workers, ExecutorService handlers,
                         ScheduledExecutorService timers, boolean schedulePoll) {
        this.server = server;
        this.interfaces = interfaces;
        this.listener = listener;
        this.tls = tls;
        this.workers = workers;
        this.handlers = handlers;
        this.timers = timers;
        // .design.md: interface poll every two seconds.
        if (schedulePoll) timers.scheduleAtFixedRate(() -> {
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

    void poll(List<PeerAdmission.Interface> current) {
        if (!closed.get()) listener.poll(current);
    }

    void serve() throws IOException {
        while (!closed.get()) {
            Socket socket;
            try { socket = server.accept(); }
            catch (SocketException exception) {
                if (closed.get()) return;
                throw exception;
            }
            PlayLinkTlsAdapter.Port port;
            try { port = tls.port(socket, timers); }
            catch (RuntimeException failure) {
                try { socket.close(); } catch (IOException ignored) { }
                continue;
            }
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
                long remaining = listener.readRemaining(port);
                if (remaining == 0) { listener.disconnected(port); return; }
                int count;
                try {
                    count = port.transport.read(bytes, () -> listener.readRemaining(port),
                            size -> listener.read(port, java.util.Arrays.copyOf(bytes, size), handlers));
                }
                catch (java.net.SocketTimeoutException timeout) {
                    continue;
                }
                if (count < 0) break;
            }
        } catch (IOException | InterruptedException ignored) {
            // Closing a socket interrupts a blocked handshake or read.
        } finally {
            listener.disconnected(port);
        }
    }

    @Override public void close() { close(true); }

    void closeBinding() { close(false); }

    private void close(boolean stopPairing) {
        if (!closed.compareAndSet(false, true)) return;
        try { server.close(); } catch (IOException ignored) { }
        try { listener.stop(stopPairing); }
        finally {
            timers.shutdownNow();
            workers.shutdownNow();
            handlers.shutdownNow();
            tls.close();
        }
    }
}
