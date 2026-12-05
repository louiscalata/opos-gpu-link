package os.opos.launcher;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Transport boundary. Its owner serializes accept, TLS callbacks, reads, polls, and stop. */
final class PlayLinkListener {
    // phone-service/src/opos/gpu_link_server.py: HEADER_SECONDS, BODY_SECONDS,
    // LINE_BYTES, HEADER_BYTES, HEADER_LINES, MAX_CONNECTIONS.
    static final long HANDSHAKE_MS = 5_000;
    static final long REQUEST_MS = 10_000;
    static final long HEADER_MS = 5_000;
    static final int MAX_CONNECTIONS = 12;
    static final int MAX_LINE = 2_000;
    static final int MAX_HEADERS = 8_000;
    static final int MAX_FIELDS = 40;
    // The reference allows up to 8192 bytes of text body (gpu_link.py body_limit).
    static final int MAX_BODY = 8_192;
    // Chosen defaults where the design gives no numeric cap; bounded by the reference's 12 connections.
    static final int MAX_HANDSHAKES = 3;
    static final int MAX_PER_PEER = 3;
    // .design.md, Owner-opened pairing: five seconds from Np issuance.
    static final long REVEAL_MS = 5_000;

    interface Clock { long now(); }
    interface AcceptPort { void close(); }
    interface SocketPort {
        InetAddress peer();
        int peerScope();
        InetSocketAddress local();
        void close();
    }
    interface TlsPort {
        void begin(SocketPort socket, String[] protocols, Callback callback);
        interface Callback { void complete(boolean success); }
    }
    interface Requests { void received(SocketPort socket, String method, String target,
                                       Map<String, String> headers, byte[] body); }
    interface PendingEnrolment {
        boolean claim(SocketPort socket, long revealDeadline);
        void release(SocketPort socket);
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
    private final Map<SocketPort, Connection> active = new HashMap<>();
    private boolean stopped;

    PlayLinkListener(Clock clock, AcceptPort acceptPort, TlsPort tls, Requests requests,
                     PeerAdmission.Interface owner, PeerAdmission.Prefix local,
                     PendingEnrolment pending) {
        this.clock = clock;
        this.acceptPort = acceptPort;
        this.tls = tls;
        this.requests = requests;
        this.owner = owner;
        this.local = local;
        this.pending = pending;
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

    synchronized void read(SocketPort socket, byte[] bytes) {
        Connection connection = active.get(socket);
        if (connection == null || !connection.ready || bytes == null || expired(connection)) {
            close(socket);
            return;
        }
        if (bytes.length > MAX_LINE + MAX_HEADERS + MAX_BODY - connection.buffer.length) {
            close(socket);
            return;
        }
        byte[] joined = Arrays.copyOf(connection.buffer, connection.buffer.length + bytes.length);
        System.arraycopy(bytes, 0, joined, connection.buffer.length, bytes.length);
        connection.buffer = joined;
        parse(connection);
    }

    synchronized void poll(List<PeerAdmission.Interface> interfaces) {
        for (Connection connection : new ArrayList<>(active.values())) {
            if (PeerAdmission.closeOnPoll(owner, local, interfaces) || expired(connection))
                close(connection.socket);
        }
    }

    synchronized void stop() {
        if (stopped) return;
        stopped = true;
        acceptPort.close();
        for (SocketPort socket : new ArrayList<>(active.keySet())) close(socket);
        pending.stop();
    }

    synchronized void ownerEvict() { pending.evict(); }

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
    synchronized void disconnected(SocketPort socket) { close(socket); }

    private boolean expired(Connection connection) {
        long now = clock.now();
        return !connection.ready ? now >= connection.handshakeDeadline
                : now >= connection.requestDeadline || !connection.headersDone && now >= connection.headerDeadline;
    }

    private void parse(Connection connection) {
        byte[] buffer = connection.buffer;
        int lineEnd = findCrlf(buffer, 0);
        if (lineEnd < 0) {
            if (buffer.length >= MAX_LINE || hasBareLf(buffer, 0)) close(connection.socket);
            return;
        }
        if (lineEnd + 2 > MAX_LINE) { close(connection.socket); return; }
        String line = ascii(buffer, 0, lineEnd);
        if (line == null) { close(connection.socket); return; }
        String[] parts = line.split(" ", -1);
        if (parts.length != 3 || !(parts[0].equals("GET") || parts[0].equals("POST"))
                || !parts[1].startsWith("/") || !parts[2].equals("HTTP/1.1")) {
            close(connection.socket); return;
        }
        int pos = lineEnd + 2;
        Map<String, String> headers = new HashMap<>();
        List<String> hosts = new ArrayList<>();
        while (true) {
            if (pos - lineEnd - 2 > MAX_HEADERS) { close(connection.socket); return; }
            int end = findCrlf(buffer, pos);
            if (end < 0) {
                if (buffer.length - lineEnd - 2 >= MAX_HEADERS || hasBareLf(buffer, pos)) close(connection.socket);
                return;
            }
            if (end + 2 - lineEnd - 2 > MAX_HEADERS) { close(connection.socket); return; }
            if (end == pos) { pos += 2; break; }
            if (headers.size() >= MAX_FIELDS) { close(connection.socket); return; }
            String field = ascii(buffer, pos, end);
            if (field == null) { close(connection.socket); return; }
            int colon = field.indexOf(':');
            if (colon <= 0 || !field.substring(0, colon).matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")) {
                close(connection.socket); return;
            }
            String name = field.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
            String value = field.substring(colon + 1).replaceFirst("^ +", "");
            if (headers.putIfAbsent(name, value) != null) { close(connection.socket); return; }
            if (name.equals("host")) hosts.add(value);
            pos = end + 2;
        }
        connection.headersDone = true;
        if (HostHeaderValidator.validate(hosts, connection.socket.local()) != HostHeaderValidator.Reason.ACCEPTED
                || headers.containsKey("transfer-encoding")) { close(connection.socket); return; }
        String length = headers.get("content-length");
        if (parts[0].equals("POST") && length == null || length != null && !length.matches("0|[1-9][0-9]{0,8}")) {
            close(connection.socket); return;
        }
        int size = length == null ? 0 : Integer.parseInt(length);
        // phone-service/src/opos/gpu_link.py body_limit(): enrol 1024,
        // status/advertise/lane status 2048, text 8192, GET and unknown zero.
        int routeLimit = bodyLimit(parts[0], parts[1]);
        if (size > routeLimit || parts[0].equals("GET") && size != 0
                || buffer.length - pos > size) { close(connection.socket); return; }
        if (buffer.length - pos < size) return;
        if (parts[0].equals("POST") && parts[1].equals("/v1/enrol")) {
            if (!"application/json".equals(headers.get("content-type"))
                    || !pending.claim(connection.socket, clock.now() + REVEAL_MS)) {
                close(connection.socket); return;
            }
        }
        byte[] body = Arrays.copyOfRange(buffer, pos, pos + size);
        try {
            requests.received(connection.socket, parts[0], parts[1], headers, body);
        } finally {
            close(connection.socket);
        }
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
        if (target.equals("/v1/enrol")) return 1_024;
        if (target.equals("/v1/status") || target.equals("/v1/advertise")
                || target.startsWith("/v1/lane/") && target.endsWith("/status")) return 2_048;
        if (target.startsWith("/v1/text/")) return MAX_BODY;
        return 0;
    }

    private static String ascii(byte[] data, int from, int to) {
        for (int i = from; i < to; i++) if (data[i] < 32 || data[i] > 126) return null;
        return new String(data, from, to - from, StandardCharsets.US_ASCII);
    }

    private void close(SocketPort socket) {
        if (active.remove(socket) != null) {
            pending.release(socket);
            socket.close();
        }
    }

    private static final class Connection {
        final SocketPort socket;
        final long handshakeDeadline;
        long headerDeadline;
        long requestDeadline;
        boolean ready;
        boolean headersDone;
        byte[] buffer = new byte[0];
        Connection(SocketPort socket, long now) {
            this.socket = socket;
            this.handshakeDeadline = now + HANDSHAKE_MS;
        }
    }
}
