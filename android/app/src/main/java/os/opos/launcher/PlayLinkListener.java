package os.opos.launcher;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongSupplier;

/** Transport boundary. Its owner serializes accept, TLS callbacks, reads, polls, and stop. */
final class PlayLinkListener {
    // phone-service/src/opos/gpu_link_server.py: HEADER_SECONDS, BODY_SECONDS,
    // LINE_BYTES, HEADER_BYTES, HEADER_LINES, MAX_CONNECTIONS.
    static final long HANDSHAKE_MS = 5_000;
    static final long REQUEST_MS = 10_000;
    // phone-service/src/opos/gpu_link_server.py: WRITE_SECONDS.
    static final long WRITE_MS = 10_000;
    // gpu_link_proto.py: _WORK and _LANE_WORK allow wait=20; gpu_link_server.py: WRITE_SECONDS.
    static final long HANDLER_AND_WRITE_MS = 20_000 + WRITE_MS;
    static final long HEADER_MS = 5_000;
    static final int MAX_CONNECTIONS = 12;
    static final int MAX_LINE = 2_000;
    static final int MAX_HEADERS = 8_000;
    static final int MAX_FIELDS = 40;
    // The reference allows up to 8192 bytes of text body (gpu_link.py body_limit).
    static final int MAX_BODY = 8_192;
    // Chosen defaults where the design gives no numeric cap; bounded by the reference's 12 connections.
    static final int MAX_HANDSHAKES = 3;
    // Chosen default: preserve slots for other peers within the reference's 12 total connections.
    static final int MAX_PER_PEER = 5;
    // .design.md, Owner-opened pairing: five seconds from Np issuance.
    static final long REVEAL_MS = PairingState.REVEAL_MILLIS;

    private static final String PLAY_ENROL = "/v1/play/enrol";

    interface Clock { long now(); }
    interface AcceptPort { void close(); }
    interface SocketPort {
        InetAddress peer();
        int peerScope();
        InetSocketAddress local();
        default boolean hasBufferedInput() { return false; }
        void close();
    }
    interface TlsPort {
        void begin(SocketPort socket, String[] protocols, Callback callback);
        default void write(SocketPort socket, byte[] response, LongSupplier remaining, Runnable complete)
                throws IOException {
            throw new IOException("TLS response output unavailable");
        }
        interface Callback { void complete(boolean success); }
    }
    interface Requests { boolean received(SocketPort socket, String method, String target,
                                          Map<String, String> headers, byte[] body, ResponseWriter writer); }
    interface ResponseWriter {
        void write(byte[] response) throws IOException;
        default void npIssued(long deadline) throws IOException {
            throw new IOException("Enrolment challenge output unavailable");
        }
        default void writeEnrolment(byte[] response, boolean decline) throws IOException {
            throw new IOException("Enrolment response output unavailable");
        }
        default void abort() { }
    }
    interface PendingEnrolment {
        boolean claim(SocketPort socket);
        void release(SocketPort socket);
        default boolean windowOpen() { return true; }
        void evict();
        void stop();
    }

    private final Clock clock;
    private final AcceptPort acceptPort;
    private final TlsPort tls;
    private final Requests requests;
    private final PeerAdmission.Interface owner;
    private final PeerAdmission.Prefix local;
    private final PendingEnrolment pending;
    // .design.md, Owner-opened pairing: the owner configures PAIR_WINDOW_DURATION.
    private final long pairWindowDuration;
    private long windowDeadline = Long.MIN_VALUE;
    private final Map<SocketPort, Connection> active = new HashMap<>();
    private boolean stopped;
    private SocketPort pendingSocket;
    private long revealDeadline = Long.MAX_VALUE;
    private long npDeadline = Long.MAX_VALUE;
    private boolean npSent;

    PlayLinkListener(Clock clock, AcceptPort acceptPort, TlsPort tls, Requests requests,
                     PeerAdmission.Interface owner, PeerAdmission.Prefix local,
                     PendingEnrolment pending, long pairWindowDuration) {
        this.clock = clock;
        this.acceptPort = acceptPort;
        this.tls = tls;
        this.requests = requests;
        this.owner = owner;
        this.local = local;
        this.pending = pending;
        if (pairWindowDuration <= 0 || pairWindowDuration == Long.MAX_VALUE)
            throw new IllegalArgumentException("finite positive pairing duration required");
        this.pairWindowDuration = pairWindowDuration;
    }

    synchronized void openWindow(long deadline) {
        if (stopped) throw new IllegalStateException("listener stopped");
        long now = clock.now();
        long remaining = deadline - now;
        if (deadline == Long.MAX_VALUE || deadline <= now || remaining <= 0 || remaining > pairWindowDuration)
            throw new IllegalArgumentException("deadline must be within the configured pairing duration");
        closeWindow();
        windowDeadline = deadline;
    }

    synchronized void closeWindow() {
        windowDeadline = Long.MIN_VALUE;
        if (pendingSocket != null) close(pendingSocket);
    }

    synchronized void accepted(SocketPort socket, List<PeerAdmission.Interface> interfaces) {
        if (stopped || active.size() >= MAX_CONNECTIONS || handshakes() >= MAX_HANDSHAKES
                || peerCount(socket.peer()) >= MAX_PER_PEER || socket.local() == null
                || local == null || !socket.local().getAddress().equals(local.address())
                || !PeerAdmission.admit(socket.peer(), socket.peerScope(), owner, local, interfaces)) {
            socket.close();
            return;
        }
        Connection connection = new Connection(socket, clock.now());
        active.put(socket, connection);
        try {
            tls.begin(socket, PlayTlsPolicy.PROTOCOLS.clone(), success -> {
                synchronized (PlayLinkListener.this) {
                    if (active.get(socket) != connection) return;
                    if (!success || clock.now() >= connection.handshakeDeadline) close(socket);
                    else {
                        connection.ready = true;
                        connection.requestDeadline = clock.now() + REQUEST_MS;
                        connection.headerDeadline = Math.min(connection.requestDeadline, clock.now() + HEADER_MS);
                    }
                }
            });
        } catch (RuntimeException failure) {
            close(socket);
        }
    }

    void read(SocketPort socket, byte[] bytes) {
        read(socket, bytes, Runnable::run);
    }

    void read(SocketPort socket, byte[] bytes, Executor handlers) {
        Request request;
        synchronized (this) { request = readLocked(socket, bytes); }
        if (request == null) return;
        try {
            handlers.execute(() -> dispatch(socket, request));
        } catch (RejectedExecutionException refused) {
            disconnected(socket);
        }
    }

    private void dispatch(SocketPort socket, Request request) {
        synchronized (this) {
            Connection connection = active.get(socket);
            if (connection == null || connection.request != request) return;
            if (expired(connection)) {
                close(socket);
                return;
            }
        }
        boolean retained = false;
        try {
            retained = requests.received(socket, request.method, request.target, request.headers, request.body,
                    new ResponseWriter() {
                        public void write(byte[] response) throws IOException {
                            writeResponse(socket, request, response, false);
                        }
                        public void npIssued(long deadline) throws IOException {
                            synchronized (PlayLinkListener.this) {
                                Connection connection = active.get(socket);
                                if (connection == null || connection.request != request) {
                                    throw new IOException("Challenge no longer writable");
                                }
                                PlayLinkListener.this.npIssued(socket, deadline);
                            }
                        }
                        public void writeEnrolment(byte[] response, boolean decline) throws IOException {
                            writeResponse(socket, request, response, decline);
                        }
                        public void abort() {
                            synchronized (PlayLinkListener.this) {
                                Connection connection = active.get(socket);
                                if (connection != null && connection.request == request) close(socket);
                            }
                        }
                    });
        } finally {
            synchronized (this) {
                Connection connection = active.get(socket);
                if (connection != null && connection.request == request
                        && (!retained || socket != pendingSocket)) close(socket);
            }
        }
    }

    private void writeResponse(SocketPort socket, Request request, byte[] response,
                               boolean decline) throws IOException {
        if (response.length == 0) throw new IOException("Empty response");
        synchronized (this) {
            Connection connection = active.get(socket);
            if (connection == null || connection.request != request || connection.outputStarted
                    || expired(connection)) throw new IOException("Response no longer writable");
            outputStarted(socket);
        }
        try {
            tls.write(socket, response, () -> readRemaining(socket), () -> {
                synchronized (this) {
                    Connection connection = active.get(socket);
                    if (connection == null || connection.request != request) return;
                    if (decline) closeWindow();
                    else responseWritten(socket);
                }
            });
        } catch (IOException | RuntimeException failure) {
            disconnected(socket);
            throw failure;
        }
    }

    private Request readLocked(SocketPort socket, byte[] bytes) {
        Connection connection = active.get(socket);
        if (connection == null || !connection.ready || bytes == null || expired(connection)) {
            close(socket);
            return null;
        }
        if (bytes.length == 0) return null;
        if (connection.handedOff) {
            if (!connection.responseWritten || socket != pendingSocket) {
                close(socket);
                return null;
            }
            connection.handedOff = false;
            connection.request = null;
            connection.outputStarted = false;
            connection.responseWritten = false;
            connection.requestDeadline = clock.now() + REQUEST_MS;
            connection.headerDeadline = Math.min(connection.requestDeadline, clock.now() + HEADER_MS);
            connection.headersDone = false;
        }
        if (bytes.length > MAX_LINE + MAX_HEADERS + MAX_BODY - connection.buffer.length) {
            close(socket);
            return null;
        }
        byte[] joined = Arrays.copyOf(connection.buffer, connection.buffer.length + bytes.length);
        System.arraycopy(bytes, 0, joined, connection.buffer.length, bytes.length);
        connection.buffer = joined;
        return parse(connection);
    }

    synchronized void expireWindow() {
        if (clock.now() >= windowDeadline) closeWindow();
    }

    synchronized void poll(List<PeerAdmission.Interface> interfaces) {
        expireWindow();
        for (Connection connection : new ArrayList<>(active.values())) {
            if (PeerAdmission.closeOnPoll(owner, local, interfaces) || expired(connection)) {
                try { close(connection.socket); }
                catch (RuntimeException ignored) {
                    // Cleanup of one socket must not prevent cleanup of the others.
                }
            }
        }
    }

    synchronized void stop() { stop(true); }

    synchronized void stop(boolean stopPairing) {
        if (stopped) return;
        stopped = true;
        windowDeadline = Long.MIN_VALUE;
        RuntimeException failure = null;
        try { acceptPort.close(); } catch (RuntimeException error) { failure = error; }
        for (SocketPort socket : new ArrayList<>(active.keySet())) {
            try { close(socket); } catch (RuntimeException error) { if (failure == null) failure = error; }
        }
        try { if (stopPairing) pending.stop(); } catch (RuntimeException error) { if (failure == null) failure = error; }
        if (failure != null) throw failure;
    }

    synchronized void ownerEvict() {
        windowDeadline = Long.MIN_VALUE;
        try { pending.evict(); }
        finally { closeWindow(); }
    }

    synchronized void npIssued(SocketPort socket) {
        npIssued(socket, clock.now() + REVEAL_MS);
    }

    private void npIssued(SocketPort socket, long deadline) {
        if (socket == pendingSocket && !npSent) {
            if (clock.now() >= Math.min(npDeadline, windowDeadline)) { close(socket); return; }
            npSent = true;
            revealDeadline = deadline;
        }
    }

    synchronized void outputStarted(SocketPort socket) {
        Connection connection = active.get(socket);
        if (connection != null && connection.handedOff && !connection.outputStarted) {
            connection.outputStarted = true;
            connection.requestDeadline = Math.min(connection.requestDeadline, clock.now() + WRITE_MS);
        }
    }

    /** Called after the writer finishes sending the entire response for this step. */
    synchronized void responseWritten(SocketPort socket) {
        Connection connection = active.get(socket);
        if (connection == null || socket != pendingSocket || !connection.outputStarted
                || connection.responseWritten) return;
        if (expired(connection)) {
            close(socket);
            return;
        }
        if (connection.nextStep == null) {
            closeWindow();
            return;
        }
        if (socket.hasBufferedInput()) {
            close(socket);
            return;
        }
        connection.responseWritten = true;
        connection.requestDeadline = windowDeadline;
    }

    synchronized long readRemaining(SocketPort socket) {
        Connection connection = active.get(socket);
        if (connection == null) return 0;
        long deadline = Math.min(connection.requestDeadline,
                connection.headersDone ? Long.MAX_VALUE : connection.headerDeadline);
        if (socket == pendingSocket) deadline = Math.min(deadline,
                Math.min(windowDeadline, npSent ? revealDeadline : npDeadline));
        return deadline == Long.MAX_VALUE ? REQUEST_MS : Math.max(0, deadline - clock.now());
    }

    private int handshakes() {
        int count = 0;
        for (Connection connection : active.values()) if (!connection.ready) count++;
        return count;
    }

    private int peerCount(InetAddress peer) {
        int count = 0;
        for (Connection connection : active.values())
            if (connection.socket.peer().equals(peer)) count++;
        return count;
    }

    synchronized int activeCount() { return active.size(); }
    synchronized void handshakeTimedOut(SocketPort socket) {
        Connection connection = active.get(socket);
        if (connection != null && !connection.ready) close(socket);
    }

    synchronized void disconnected(SocketPort socket) { close(socket); }

    private boolean expired(Connection connection) {
        long now = clock.now();
        return !connection.ready ? now >= connection.handshakeDeadline
                : now >= connection.requestDeadline || !connection.headersDone && now >= connection.headerDeadline
                || connection.socket == pendingSocket
                && now >= Math.min(windowDeadline, npSent ? revealDeadline : npDeadline);
    }

    private Request parse(Connection connection) {
        byte[] buffer = connection.buffer;
        int lineEnd = findCrlf(buffer, 0);
        if (lineEnd < 0) {
            if (buffer.length >= MAX_LINE || hasBareLf(buffer, 0)) close(connection.socket);
            return null;
        }
        if (lineEnd + 2 > MAX_LINE) { close(connection.socket); return null; }
        String line = ascii(buffer, 0, lineEnd);
        if (line == null) { close(connection.socket); return null; }
        String[] parts = line.split(" ", -1);
        if (parts.length != 3 || !(parts[0].equals("GET") || parts[0].equals("POST"))
                || !parts[1].startsWith("/") || !parts[2].equals("HTTP/1.1")) {
            close(connection.socket); return null;
        }
        // gpu_link_network_mode.py: _send() uses only the Play enrolment route.
        boolean enrol = parts[0].equals("POST") && parts[1].equals(PLAY_ENROL);
        if (parts[1].equals("/v1/enrol") || parts[1].equals(PLAY_ENROL) && !enrol
                || connection.socket == pendingSocket && !enrol) {
            close(connection.socket);
            return null;
        }
        int pos = lineEnd + 2;
        Map<String, String> headers = new HashMap<>();
        List<String> hosts = new ArrayList<>();
        while (true) {
            if (pos - lineEnd - 2 > MAX_HEADERS) { close(connection.socket); return null; }
            int end = findCrlf(buffer, pos);
            if (end < 0) {
                if (buffer.length - lineEnd - 2 >= MAX_HEADERS || hasBareLf(buffer, pos)) close(connection.socket);
                return null;
            }
            if (end + 2 - lineEnd - 2 > MAX_HEADERS) { close(connection.socket); return null; }
            if (end == pos) { pos += 2; break; }
            if (headers.size() >= MAX_FIELDS) { close(connection.socket); return null; }
            String field = ascii(buffer, pos, end);
            if (field == null) { close(connection.socket); return null; }
            int colon = field.indexOf(':');
            if (colon <= 0 || !field.substring(0, colon).matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")) {
                close(connection.socket); return null;
            }
            String name = field.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
            String value = field.substring(colon + 1);
            // gpu_link_server.py _headers() retains trailing spaces in the signed Range value.
            value = name.equals("range") ? value.replaceFirst("^ +", "") : value.trim();
            if (headers.putIfAbsent(name, value) != null) { close(connection.socket); return null; }
            if (name.equals("host")) hosts.add(value);
            pos = end + 2;
        }
        connection.headersDone = true;
        if (HostHeaderValidator.validate(hosts, connection.socket.local()) != HostHeaderValidator.Reason.ACCEPTED
                || headers.containsKey("transfer-encoding") || enrol && headers.containsKey("range")) {
            close(connection.socket);
            return null;
        }
        String length = headers.get("content-length");
        if (parts[0].equals("POST") && length == null || length != null && !length.matches("0|[1-9][0-9]{0,8}")) {
            close(connection.socket); return null;
        }
        int size = length == null ? 0 : Integer.parseInt(length);
        // phone-service/src/opos/gpu_link.py body_limit(): enrol 1024,
        // status/advertise/lane status 2048, text 8192, GET and unknown zero.
        int routeLimit = bodyLimit(parts[0], parts[1]);
        if (size > routeLimit || parts[0].equals("GET") && size != 0
                || buffer.length - pos > size) { close(connection.socket); return null; }
        if (buffer.length - pos < size) return null;
        byte[] body = Arrays.copyOfRange(buffer, pos, pos + size);
        if (enrol && !acceptEnrolStep(connection, headers, body)) {
            close(connection.socket);
            return null;
        }
        connection.handedOff = true;
        connection.requestDeadline = enrol ? windowDeadline : clock.now() + HANDLER_AND_WRITE_MS;
        connection.buffer = new byte[0];
        connection.headersDone = true;
        connection.headerDeadline = Long.MAX_VALUE;
        connection.request = new Request(parts[0], parts[1], headers, body);
        return connection.request;
    }

    private boolean acceptEnrolStep(Connection connection, Map<String, String> headers, byte[] body) {
        if (!"application/octet-stream".equals(headers.get("content-type"))
                || clock.now() >= windowDeadline) return false;
        PlayEnrolFrame.Parsed frame = PlayEnrolFrame.parse(body);
        if (frame == null || frame.step() != connection.nextStep) return false;
        SocketPort socket = connection.socket;
        if (frame.step() == PlayEnrolFrame.Step.COMMIT) {
            if (pendingSocket != null || !pending.claim(socket)) return false;
            pendingSocket = socket;
            // gpu_link_server.py BODY_SECONDS bounds a handler that never issues Np.
            npDeadline = clock.now() + REQUEST_MS;
        } else if (socket != pendingSocket) {
            return false;
        }
        switch (frame.step()) {
            case COMMIT -> connection.nextStep = PlayEnrolFrame.Step.REVEAL;
            case REVEAL -> {
                if (!npSent || clock.now() >= Math.min(revealDeadline, windowDeadline)) return false;
                revealDeadline = Long.MAX_VALUE;
                connection.nextStep = PlayEnrolFrame.Step.COMPANION_CONFIRM;
            }
            case COMPANION_CONFIRM -> connection.nextStep = PlayEnrolFrame.Step.COMPANION_SAVED;
            case COMPANION_SAVED -> connection.nextStep = null;
        }
        return true;
    }

    private static int findCrlf(byte[] data, int from) {
        for (int i = from; i + 1 < data.length; i++)
            if (data[i] == '\r' && data[i + 1] == '\n') return i;
        return -1;
    }

    private static boolean hasBareLf(byte[] data, int from) {
        for (int i = from; i < data.length; i++)
            if (data[i] == '\n' && (i == 0 || data[i - 1] != '\r')) return true;
        return false;
    }

    private static int bodyLimit(String method, String target) {
        if (!method.equals("POST")) return 0;
        if (target.equals(PLAY_ENROL)) return PlayEnrolFrame.MAX_BODY;
        // companion/src/opos/gpu_link_proto.py: parse_target(), _LANE_STATUS, _TEXT.
        if (target.equals("/v1/status") || target.equals("/v1/advertise")
                || target.matches("/v1/lanes/g[1-3]/status")) return 2_048;
        if (target.matches("/v1/runs/[0-9a-f]{32}/text")) return MAX_BODY;
        return 0;
    }

    private static String ascii(byte[] data, int from, int to) {
        for (int i = from; i < to; i++) if (data[i] < 32 || data[i] > 126) return null;
        return new String(data, from, to - from, StandardCharsets.US_ASCII);
    }

    private void close(SocketPort socket) {
        if (active.remove(socket) != null) {
            if (socket == pendingSocket) {
                pendingSocket = null;
                revealDeadline = Long.MAX_VALUE;
                npDeadline = Long.MAX_VALUE;
                npSent = false;
            }
            try {
                pending.release(socket);
                if (pendingSocket == null && !pending.windowOpen()) windowDeadline = Long.MIN_VALUE;
            }
            finally { socket.close(); }
        }
    }

    private static final class Request {
        final String method, target;
        final Map<String, String> headers;
        final byte[] body;
        Request(String method, String target, Map<String, String> headers, byte[] body) {
            this.method = method; this.target = target; this.headers = headers; this.body = body;
        }
    }

    private static final class Connection {
        final SocketPort socket;
        final long handshakeDeadline;
        long headerDeadline;
        long requestDeadline;
        boolean ready;
        boolean handedOff;
        boolean headersDone;
        boolean outputStarted;
        boolean responseWritten;
        Request request;
        PlayEnrolFrame.Step nextStep = PlayEnrolFrame.Step.COMMIT;
        byte[] buffer = new byte[0];
        Connection(SocketPort socket, long now) {
            this.socket = socket;
            this.handshakeDeadline = now + HANDSHAKE_MS;
        }
    }
}
