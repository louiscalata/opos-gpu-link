package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;

public final class PlayLinkSocketRunnerTest {
    public static void main(String[] args) throws Exception {
        try (var server = new Server()) {
            var tls = new PlayLinkTlsAdapter(SSLContext.getDefault());
            var fixture = new Fixture(server, tls);
            try (var runner = new PlayLinkSocketRunner(server, fixture::interfaces, fixture.listener, tls)) {
                check(!server.isBound(), "assembly left the transport unbound");
            }
            check(server.isClosed() && fixture.stopped, "ordinary assembly shuts down");
        }
        checkHandshakeScheduling();
        checkQueuedRecordDuringResponse();
        checkBufferedRequestAtCompletion(true);
        checkBufferedRequestAtCompletion(false);
        checkCopiedHeaderAtCompletion();
        checkQueueExpiry();
        checkPollRecoveryAndShutdown();
        checkStopRace();
        checkLateHandshakeCompletion();
        System.out.println("PlayLinkSocketRunnerTest: OK");
    }

    private static void checkHandshakeScheduling() throws IOException {
        try (var test = new Harness()) {
            var socket = test.accept();
            check(socket.engine.protocols == null && test.handshakes.jobs.size() == 1
                    && test.readers.jobs.size() == 1, "handshake and read must be scheduled");
            check(test.timers.expiry.delayMillis == PlayLinkListener.HANDSHAKE_MS,
                    "handshake timer includes time in the executor queue");
            test.handshakes.jobs.remove().run();
            check(List.of(socket.engine.protocols).equals(List.of("TLSv1.3")) && socket.engine.handshakes == 1
                    && socket.timeout == PlayLinkListener.HANDSHAKE_MS && test.timers.expiry.isCancelled(),
                    "TLS policy applied and deadline cancelled on completion");
            test.readers.jobs.remove().run();
            check(test.fixture.requests == 1 && socket.isClosed(), "read dispatched after TLS");
        }
    }

    private static void checkQueuedRecordDuringResponse() throws Exception {
        try (var test = new Harness()) {
            byte[] commit = PlayEnrolFrameTest.message("commit", new byte[] {'x'}, PlayEnrolFrameTest.SECRET);
            byte[] reveal = PlayEnrolFrameTest.message("reveal", PlayEnrolFrameTest.SECRET, PlayEnrolFrameTest.SECRET);
            byte[] first = PlayTlsTransportTest.record(enrolment(commit));
            byte[] second = PlayTlsTransportTest.record(enrolment(reveal));
            byte[] handshake = PlayTlsTransportTest.record(new byte[0]);
            var socket = new Client(PlayTlsTransportTest.join(handshake, first, second));
            test.fixture.pairing = true;
            test.fixture.listener.openWindow(PlayLinkListener.REVEAL_MS);
            var writing = new CountDownLatch(1);
            var closed = new CountDownLatch(1);
            socket.onClose = closed::countDown;
            socket.output = new OutputStream() {
                @Override public void write(int value) throws IOException {
                    writing.countDown();
                    await(closed);
                    throw new SocketException("closed during response");
                }
            };
            var handler = new Thread(() -> socket.runHandler.run());
            socket.beforeRead = () -> {
                if (socket.source.available() != second.length) return;
                handler.start();
                await(writing);
                check(test.timers.expiry.delayMillis == PlayLinkListener.REVEAL_MS,
                        "response timer respects the pairing deadline");
            };
            test.accept(socket);
            test.handshakes.jobs.remove().run();
            test.readers.jobs.remove().run();
            handler.join(PlayLinkListener.WRITE_MS);
            check(!handler.isAlive() && socket.isClosed() && !test.fixture.responseCompleted && test.fixture.requests == 1
                    && test.fixture.listener.activeCount() == 0,
                    "queued record closes the connection while the first response is blocked");
        }
    }

    private static void checkBufferedRequestAtCompletion(boolean sameRecord) throws IOException {
        try (var test = new Harness()) {
            byte[] commit = PlayEnrolFrameTest.message("commit", new byte[] {'x'}, PlayEnrolFrameTest.SECRET);
            byte[] reveal = PlayEnrolFrameTest.message("reveal", PlayEnrolFrameTest.SECRET, PlayEnrolFrameTest.SECRET);
            byte[] request = enrolment(commit);
            byte[] next = enrolment(reveal);
            byte[] handshake = PlayTlsTransportTest.record(new byte[0]);
            byte[] records;
            if (sameRecord) {
                int chunkBytes = 4096; // PlayLinkSocketRunner read buffer.
                String header = "X-Pad: ";
                String end = "\r\n";
                String padding = header + "x".repeat(chunkBytes - request.length - header.length() - end.length()) + end;
                request = enrolment(commit, padding);
                check(request.length == chunkBytes, "commit ends at the delivery boundary");
                records = PlayTlsTransportTest.record(PlayTlsTransportTest.join(request, next));
            } else {
                records = PlayTlsTransportTest.join(PlayTlsTransportTest.record(request),
                        PlayTlsTransportTest.record(next));
            }
            var socket = new Client(PlayTlsTransportTest.join(handshake, records));
            test.fixture.pairing = true;
            test.fixture.listener.openWindow(PlayLinkListener.REVEAL_MS);
            Runnable finishResponse = () -> {
                check(!socket.isClosed(), "connection is open before response completion");
                socket.runHandler.run();
                check(test.fixture.responseCompleted && socket.isClosed()
                        && test.fixture.listener.activeCount() == 0,
                        "completed response closes the connection while the next request is buffered");
            };
            if (sameRecord) {
                test.handlers.afterExecute = finishResponse;
            } else {
                socket.afterUnwrap = () -> {
                    if (socket.source.available() == 0) finishResponse.run();
                };
            }
            test.accept(socket);
            test.handshakes.jobs.remove().run();
            test.readers.jobs.remove().run();
            check(test.fixture.responseCompleted && test.fixture.requests == 1 && test.handlers.jobs.isEmpty(),
                    "the buffered request never reaches a handler");
        }
    }

    private static void checkCopiedHeaderAtCompletion() throws Exception {
        try (var test = new Harness()) {
            byte[] commit = PlayEnrolFrameTest.message("commit", new byte[] {'x'}, PlayEnrolFrameTest.SECRET);
            byte[] reveal = PlayEnrolFrameTest.message("reveal", PlayEnrolFrameTest.SECRET, PlayEnrolFrameTest.SECRET);
            byte[] next = PlayTlsTransportTest.record(enrolment(reveal));
            var socket = new Client(PlayTlsTransportTest.join(PlayTlsTransportTest.record(new byte[0]),
                    PlayTlsTransportTest.record(enrolment(commit)), next));
            test.fixture.pairing = true;
            test.fixture.listener.openWindow(PlayLinkListener.REVEAL_MS);
            var copied = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            socket.afterRead = () -> {
                if (socket.source.available() == next.length - PlayTlsTransport.HEADER_BYTES) {
                    copied.countDown();
                    await(resume);
                }
            };
            test.accept(socket);
            test.handshakes.jobs.remove().run();
            var reader = new FutureTask<Void>(test.readers.jobs.remove(), null);
            new Thread(reader).start();
            try {
                await(copied);
                var response = new FutureTask<Void>(socket.runHandler, null);
                var writer = new Thread(response);
                writer.start();
                long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PlayLinkListener.WRITE_MS);
                // Wait for completion to reach the reader's lock, or to pass it on the unfixed transport.
                while (!response.isDone() && writer.getState() != Thread.State.WAITING) {
                    check(System.nanoTime() < deadline, "writer did not reach response completion");
                    Thread.yield();
                }
                resume.countDown();
                response.get(PlayLinkListener.WRITE_MS, TimeUnit.MILLISECONDS);
                reader.get(PlayLinkListener.WRITE_MS, TimeUnit.MILLISECONDS);
                check(test.fixture.responseCompleted && socket.isClosed() && test.fixture.requests == 1
                        && test.handlers.jobs.isEmpty(), "a request with a copied TLS header must be rejected");
            } finally {
                resume.countDown();
            }
        }
    }

    private static byte[] enrolment(byte[] body) {
        return enrolment(body, "");
    }

    private static byte[] enrolment(byte[] body, String extraHeaders) {
        return PlayTlsTransportTest.join(("POST /v1/play/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/octet-stream\r\nContent-Length: " + body.length + "\r\n"
                + extraHeaders + "\r\n")
                .getBytes(StandardCharsets.US_ASCII), body);
    }

    private static void await(CountDownLatch latch) {
        try {
            check(latch.await(PlayLinkListener.WRITE_MS, TimeUnit.MILLISECONDS), "timed out waiting for test event");
        } catch (InterruptedException failure) {
            throw new AssertionError(failure);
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
            check(socket.engine.handshakes == 0 && test.fixture.requests == 0, "expired tasks did no socket I/O");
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
            check(socket.engine.handshakes == 0 && test.fixture.requests == 0, "late task after stop did no I/O");
        }
    }

    private static void checkLateHandshakeCompletion() throws IOException {
        try (var test = new Harness()) {
            var socket = test.accept();
            socket.engine.onHandshake = test.runner::close;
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
        boolean pairing;
        boolean responseCompleted;
        boolean interfacesUnavailable;

        Fixture(Server server, PlayLinkTlsAdapter tls) throws IOException {
            var prefix = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
            owner = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(prefix));
            listener = new PlayLinkListener(() -> now, server::close, tls, (socket, method, target, headers, body, writer) -> {
                if (pairing) {
                    requests++;
                    check(PlayEnrolFrame.parse(body).step() == PlayEnrolFrame.Step.COMMIT, "unexpected pairing step");
                    issueNp(socket);
                    try { writer.write(new byte[] {1}); }
                    catch (IOException expected) { return false; }
                    responseCompleted = true;
                    return true;
                }
                check(method.equals("GET") && target.equals("/v1/hello"), "unexpected request");
                requests++;
                return false;
            }, owner, prefix, new PlayLinkListener.PendingEnrolment() {
                public boolean claim(PlayLinkListener.SocketPort socket) { return pairing; }
                public void release(PlayLinkListener.SocketPort socket) { }
                public void evict() { }
                public void stop() { stopped = true; }
            }, PlayLinkListener.REVEAL_MS);
        }

        List<PeerAdmission.Interface> interfaces() {
            if (interfacesUnavailable) throw new IllegalStateException("interfaces unavailable");
            return List.of(owner);
        }

        private void issueNp(PlayLinkListener.SocketPort socket) {
            listener.npIssued(socket);
        }
    }

    private static final class Harness implements AutoCloseable {
        final Server server = new Server();
        final ManualExecutor handshakes = new ManualExecutor();
        final ManualExecutor readers = new ManualExecutor();
        final ManualExecutor handlers = new ManualExecutor();
        final ManualExecutor timers = new ManualExecutor();
        final PlayLinkTlsAdapter tls = new PlayLinkTlsAdapter(() -> server.lastAccepted.engine, handshakes);
        final Fixture fixture = new Fixture(server, tls);
        final PlayLinkSocketRunner runner =
                new PlayLinkSocketRunner(server, fixture::interfaces, fixture.listener, tls, readers, handlers, timers);

        Harness() throws IOException { }

        Client accept() throws IOException {
            return accept(new Client());
        }

        Client accept(Client socket) throws IOException {
            socket.runHandler = () -> handlers.jobs.remove().run();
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
        Runnable afterExecute = () -> { };
        Timer expiry;

        ManualExecutor() { super(0); }

        @Override public void execute(Runnable task) {
            rejectIfStopped();
            jobs.add(task);
            afterExecute.run();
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

    private static final class Server extends ServerSocket {
        final ArrayDeque<Client> incoming = new ArrayDeque<>();
        Client lastAccepted;

        Server() throws IOException { }

        @Override public Socket accept() throws IOException {
            if (isClosed()) throw new SocketException("closed");
            if (incoming.isEmpty()) throw new EOFException();
            lastAccepted = incoming.remove();
            return lastAccepted;
        }

        @Override public void close() {
            try {
                super.close();
            } catch (IOException failure) {
                throw new AssertionError(failure);
            }
        }

    }

    private static final class Client extends Socket {
        final InetAddress peer = new InetSocketAddress("192.168.1.4", 0).getAddress();
        final InetSocketAddress local = new InetSocketAddress("192.168.1.2", 8767);
        final PlayTlsTransportTest.Engine engine = new PlayTlsTransportTest.Engine(1) {
            @Override public SSLEngineResult unwrap(ByteBuffer source, ByteBuffer[] targets, int offset, int length)
                    throws SSLException {
                var result = super.unwrap(source, targets, offset, length);
                if (result.bytesProduced() > 0) afterUnwrap.run();
                return result;
            }

            @Override public javax.net.ssl.SSLEngineResult wrap(java.nio.ByteBuffer[] sources, int offset,
                                                               int length, java.nio.ByteBuffer dest) {
                int size = sources[offset].remaining();
                dest.put(sources[offset]);
                return new javax.net.ssl.SSLEngineResult(javax.net.ssl.SSLEngineResult.Status.OK,
                        getHandshakeStatus(), size, size);
            }
        };
        int timeout;
        final ByteArrayInputStream source;
        Runnable runHandler = () -> { };
        Runnable beforeRead = () -> { };
        Runnable afterRead = () -> { };
        Runnable afterUnwrap = () -> { };
        Runnable onClose = () -> { };
        OutputStream output = OutputStream.nullOutputStream();
        final InputStream input = new InputStream() {
            @Override public int read() { throw new AssertionError("expected bulk read"); }
            @Override public int read(byte[] bytes, int offset, int length) {
                beforeRead.run();
                if (source.available() == 0 && !isClosed()) runHandler.run();
                int count = source.read(bytes, offset, length);
                afterRead.run();
                return count;
            }
        };

        Client() {
            this(PlayTlsTransportTest.join(PlayTlsTransportTest.record(new byte[0]),
                    PlayTlsTransportTest.record(
                            "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n"
                                    .getBytes(StandardCharsets.US_ASCII))));
        }

        Client(byte[] input) { source = new ByteArrayInputStream(input); }

        @Override public OutputStream getOutputStream() { return output; }
        @Override public void close() throws IOException {
            super.close();
            onClose.run();
        }

        @Override public InetAddress getInetAddress() { return peer; }
        @Override public InetSocketAddress getLocalSocketAddress() { return local; }
        @Override public void setSoTimeout(int timeout) { this.timeout = timeout; }
        @Override public InputStream getInputStream() {
            check(!isClosed(), "read after close");
            return input;
        }
    }
}
