package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HandshakeCompletedListener;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

public final class PlayLinkSocketRunnerTest {
    public static void main(String[] args) throws IOException {
        try (var server = new Server()) {
            var tls = new PlayLinkTlsAdapter();
            var fixture = new Fixture(server, tls);
            try (var runner = new PlayLinkSocketRunner(server, fixture::interfaces, fixture.listener, tls)) {
                check(!server.isBound(), "assembly left the transport unbound");
            }
            check(server.isClosed() && fixture.stopped, "ordinary assembly shuts down");
        }
        checkHandshakeScheduling();
        checkQueueExpiry();
        checkPollRecoveryAndShutdown();
        checkStopRace();
        checkLateHandshakeCompletion();
        System.out.println("PlayLinkSocketRunnerTest: OK");
    }

    private static void checkHandshakeScheduling() throws IOException {
        try (var test = new Harness()) {
            var socket = test.accept();
            check(socket.protocols == null && test.handshakes.jobs.size() == 1
                    && test.readers.jobs.size() == 1, "handshake and read must be scheduled");
            check(test.timers.expiry.delayMillis == PlayLinkListener.HANDSHAKE_MS,
                    "handshake timer includes time in the executor queue");
            test.handshakes.jobs.remove().run();
            check(List.of(socket.protocols).equals(List.of("TLSv1.3")) && socket.handshakes == 1
                    && socket.timeout == PlayLinkListener.HANDSHAKE_MS && test.timers.expiry.isCancelled(),
                    "TLS policy applied and deadline cancelled on completion");
            test.readers.jobs.remove().run();
            check(test.fixture.requests == 1 && socket.isClosed(), "read dispatched after TLS");
        }
    }

    private static void checkQueueExpiry() throws IOException {
        try (var test = new Harness()) {
            var socket = test.accept();
            test.fixture.now += PlayLinkListener.HANDSHAKE_MS;
            test.timers.expiry.run();
            check(socket.isClosed() && test.fixture.listener.activeCount() == 0, "queued socket expired");
            test.handshakes.jobs.remove().run();
            test.readers.jobs.remove().run();
            check(socket.handshakes == 0 && test.fixture.requests == 0, "expired tasks did no socket I/O");
        }
    }

    private static void checkPollRecoveryAndShutdown() throws IOException {
        try (var test = new Harness()) {
            var first = test.accept();
            test.fixture.interfacesUnavailable = true;
            test.timers.poll.run();
            check(first.isClosed() && !test.server.isClosed(), "failed interface poll closes active sockets");
            test.fixture.interfacesUnavailable = false;
            test.timers.poll.run();
            var next = test.accept();
            test.handshakes.jobs.remove().run(); // Expired first socket.
            test.handshakes.jobs.remove().run();
            test.readers.jobs.remove().run();
            test.readers.jobs.remove().run();
            check(next.isClosed() && test.fixture.requests == 1, "next request succeeds after poll recovery");

            var queued = test.accept();
            test.runner.close();
            check(queued.isClosed() && test.server.isClosed() && test.fixture.stopped,
                    "stop closes accept transport and admitted sockets");
            check(test.handshakes.isShutdown() && test.readers.isShutdown() && test.timers.isShutdown()
                    && test.handshakes.jobs.isEmpty() && test.readers.jobs.isEmpty(),
                    "stop shuts down all executors and drains queued work");
        }
    }

    private static void checkStopRace() throws IOException {
        try (var test = new Harness()) {
            // Close after admission but before the deadline can be submitted.
            var executing = new ArrayList<Runnable>();
            test.timers.beforeSchedule = () -> {
                executing.add(test.handshakes.jobs.remove());
                test.runner.close();
            };
            var socket = new Client();
            test.server.incoming.add(socket);
            test.runner.serve();
            check(socket.isClosed() && test.fixture.listener.activeCount() == 0 && test.readers.jobs.isEmpty(),
                    "stop during deadline submission closes the socket and exits serve");
            executing.get(0).run();
            check(socket.handshakes == 0 && test.fixture.requests == 0, "late task after stop did no I/O");
        }
    }

    private static void checkLateHandshakeCompletion() throws IOException {
        try (var test = new Harness()) {
            var socket = test.accept();
            socket.onHandshake = test.runner::close;
            test.handshakes.jobs.remove().run();
            check(socket.isClosed() && test.fixture.listener.activeCount() == 0 && test.fixture.requests == 0,
                    "late successful TLS callback cannot revive a stopped connection");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Fixture {
        final PlayLinkListener listener;
        final PeerAdmission.Interface owner;
        long now;
        int requests;
        boolean stopped;
        boolean interfacesUnavailable;

        Fixture(Server server, PlayLinkTlsAdapter tls) throws IOException {
            var prefix = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
            owner = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(prefix));
            listener = new PlayLinkListener(() -> now, server::close, tls, (socket, method, target, headers, body) -> {
                check(method.equals("GET") && target.equals("/v1/hello"), "unexpected request");
                requests++;
                return false;
            }, owner, prefix, new PlayLinkListener.PendingEnrolment() {
                public boolean claim(PlayLinkListener.SocketPort socket) { throw new AssertionError(); }
                public void release(PlayLinkListener.SocketPort socket) { }
                public void evict() { }
                public void stop() { stopped = true; }
            }, PlayLinkListener.REVEAL_MS);
        }

        List<PeerAdmission.Interface> interfaces() {
            if (interfacesUnavailable) throw new IllegalStateException("interfaces unavailable");
            return List.of(owner);
        }
    }

    private static final class Harness implements AutoCloseable {
        final Server server = new Server();
        final ManualExecutor handshakes = new ManualExecutor();
        final ManualExecutor readers = new ManualExecutor();
        final ManualExecutor timers = new ManualExecutor();
        final PlayLinkTlsAdapter tls = new PlayLinkTlsAdapter(handshakes);
        final Fixture fixture = new Fixture(server, tls);
        final PlayLinkSocketRunner runner =
                new PlayLinkSocketRunner(server, fixture::interfaces, fixture.listener, tls, readers, timers);

        Harness() throws IOException { }

        Client accept() throws IOException {
            var socket = new Client();
            server.incoming.add(socket);
            try {
                runner.serve();
                throw new AssertionError("serve returned with an open accept transport");
            } catch (EOFException drained) {
                return socket;
            }
        }

        public void close() { runner.close(); }
    }

    private static final class ManualExecutor extends ScheduledThreadPoolExecutor {
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        Runnable poll;
        Runnable beforeSchedule = () -> { };
        Timer expiry;

        ManualExecutor() { super(0); }

        @Override public void execute(Runnable task) {
            rejectIfStopped();
            jobs.add(task);
        }

        @Override public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
            beforeSchedule.run();
            rejectIfStopped();
            expiry = new Timer(task, unit.toMillis(delay));
            return expiry;
        }

        @Override public ScheduledFuture<?> scheduleAtFixedRate(
                Runnable task, long delay, long period, TimeUnit unit) {
            // .design.md specifies a two-second interface poll.
            check(unit.toSeconds(delay) == 2 && unit.toSeconds(period) == 2, "wrong poll cadence");
            var timer = new Timer(task, unit.toMillis(delay));
            poll = task;
            return timer;
        }

        @Override public List<Runnable> shutdownNow() {
            super.shutdownNow();
            var queued = new ArrayList<>(jobs);
            jobs.clear();
            return queued;
        }

        private void rejectIfStopped() {
            if (isShutdown()) throw new RejectedExecutionException();
        }
    }

    private static final class Timer extends FutureTask<Void> implements ScheduledFuture<Void> {
        final long delayMillis;

        Timer(Runnable task, long delayMillis) {
            super(task, null);
            this.delayMillis = delayMillis;
        }

        public long getDelay(TimeUnit unit) { return unit.convert(delayMillis, TimeUnit.MILLISECONDS); }
        public int compareTo(Delayed other) {
            return Long.compare(delayMillis, other.getDelay(TimeUnit.MILLISECONDS));
        }
    }

    private static final class Server extends SSLServerSocket {
        final ArrayDeque<Client> incoming = new ArrayDeque<>();

        Server() throws IOException { }

        @Override public Socket accept() throws IOException {
            if (isClosed()) throw new SocketException("closed");
            if (incoming.isEmpty()) throw new EOFException();
            return incoming.remove();
        }

        @Override public void close() {
            try {
                super.close();
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        }

        public String[] getEnabledCipherSuites() { throw new UnsupportedOperationException(); }
        public void setEnabledCipherSuites(String[] suites) { throw new UnsupportedOperationException(); }
        public String[] getSupportedCipherSuites() { throw new UnsupportedOperationException(); }
        public String[] getSupportedProtocols() { throw new UnsupportedOperationException(); }
        public String[] getEnabledProtocols() { throw new UnsupportedOperationException(); }
        public void setEnabledProtocols(String[] protocols) { throw new UnsupportedOperationException(); }
        public void setNeedClientAuth(boolean need) { throw new UnsupportedOperationException(); }
        public boolean getNeedClientAuth() { throw new UnsupportedOperationException(); }
        public void setWantClientAuth(boolean want) { throw new UnsupportedOperationException(); }
        public boolean getWantClientAuth() { throw new UnsupportedOperationException(); }
        public void setUseClientMode(boolean mode) { throw new UnsupportedOperationException(); }
        public boolean getUseClientMode() { throw new UnsupportedOperationException(); }
        public void setEnableSessionCreation(boolean enabled) { throw new UnsupportedOperationException(); }
        public boolean getEnableSessionCreation() { throw new UnsupportedOperationException(); }
    }

    private static final class Client extends SSLSocket {
        final InetAddress peer = new InetSocketAddress("192.168.1.4", 0).getAddress();
        final InetSocketAddress local = new InetSocketAddress("192.168.1.2", 8767);
        String[] protocols;
        int timeout;
        int handshakes;
        Runnable onHandshake = () -> { };

        @Override public InetAddress getInetAddress() { return peer; }
        @Override public InetSocketAddress getLocalSocketAddress() { return local; }
        @Override public void setSoTimeout(int timeout) { this.timeout = timeout; }
        @Override public void startHandshake() {
            check(!isClosed(), "handshake attempted on closed socket");
            handshakes++;
            onHandshake.run();
        }

        @Override public InputStream getInputStream() {
            check(handshakes == 1 && !isClosed(), "read before TLS completion or after close");
            return new ByteArrayInputStream(
                    "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        }

        public String[] getSupportedCipherSuites() { throw new UnsupportedOperationException(); }
        public String[] getEnabledCipherSuites() { throw new UnsupportedOperationException(); }
        public void setEnabledCipherSuites(String[] suites) { throw new UnsupportedOperationException(); }
        public String[] getSupportedProtocols() { throw new UnsupportedOperationException(); }
        public String[] getEnabledProtocols() { return protocols; }
        public void setEnabledProtocols(String[] protocols) { this.protocols = protocols; }
        public SSLSession getSession() { throw new UnsupportedOperationException(); }
        public void addHandshakeCompletedListener(HandshakeCompletedListener listener) { throw new UnsupportedOperationException(); }
        public void removeHandshakeCompletedListener(HandshakeCompletedListener listener) { throw new UnsupportedOperationException(); }
        public void setUseClientMode(boolean mode) { throw new UnsupportedOperationException(); }
        public boolean getUseClientMode() { throw new UnsupportedOperationException(); }
        public void setNeedClientAuth(boolean need) { throw new UnsupportedOperationException(); }
        public boolean getNeedClientAuth() { throw new UnsupportedOperationException(); }
        public void setWantClientAuth(boolean want) { throw new UnsupportedOperationException(); }
        public boolean getWantClientAuth() { throw new UnsupportedOperationException(); }
        public void setEnableSessionCreation(boolean enabled) { throw new UnsupportedOperationException(); }
        public boolean getEnableSessionCreation() { throw new UnsupportedOperationException(); }
    }
}
