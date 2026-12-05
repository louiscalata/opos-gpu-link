package os.opos.launcher;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class PlayLinkListenerTest {
    private static final class Socket implements PlayLinkListener.SocketPort {
        final InetAddress peer;
        final InetSocketAddress local;
        boolean closed;
        final CountDownLatch closedSignal = new CountDownLatch(1);
        Socket(String peer) throws Exception {
            this.peer = InetAddress.getByName(peer);
            local = new InetSocketAddress("192.168.1.2", 8767);
        }
        public InetAddress peer() { return peer; }
        public int peerScope() { return 0; }
        public InetSocketAddress local() { return local; }
        public void close() { closed = true; closedSignal.countDown(); }
    }

    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }

    private static byte[] post(String target, String body) {
        return ("POST " + target + " HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: " + body.length() + "\r\n\r\n" + body)
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static void rejectsDeadline(PlayLinkListener listener, long deadline) {
        try {
            listener.openWindow(deadline);
            throw new AssertionError("accepted invalid pairing deadline");
        } catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) throws Exception {
        long[] now = {0};
        boolean[] acceptClosed = {false};
        List<PlayLinkListener.TlsPort.Callback> handshakes = new ArrayList<>();
        List<String> received = new ArrayList<>();
        PlayLinkListener.PendingEnrolment pending = new PlayLinkListener.PendingEnrolment() {
            PlayLinkListener.SocketPort holder;
            public boolean claim(PlayLinkListener.SocketPort socket) {
                if (holder != null && holder != socket) return false;
                holder = socket;
                return true;
            }
            public void release(PlayLinkListener.SocketPort socket) { if (holder == socket) holder = null; }
            public void evict() { holder = null; }
            public void stop() { holder = null; }
        };
        var prefix = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
        var owner = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(prefix));
        List<PeerAdmission.Interface> interfaces = List.of(owner);
        long windowDuration = 100 * PlayLinkListener.REQUEST_MS;
        byte[] commit = post("/v1/enrol", "{}");
        PlayLinkListener listener = new PlayLinkListener(() -> now[0], () -> acceptClosed[0] = true,
                (socket, protocols, callback) -> {
                    check(protocols.length == 1 && protocols[0].equals("TLSv1.3"));
                    handshakes.add(callback);
        }, (socket, method, target, headers, body) -> { received.add(method + " " + target); return target.equals("/v1/enrol"); }, owner, prefix, pending, windowDuration);

        Socket outside = new Socket("192.168.2.4");
        listener.accepted(outside, interfaces);
        check(outside.closed && handshakes.isEmpty());

        Socket stalled = new Socket("192.168.1.4");
        listener.accepted(stalled, interfaces);
        now[0] = PlayLinkListener.HANDSHAKE_MS;
        listener.poll(interfaces);
        check(stalled.closed);
        handshakes.get(0).complete(true);
        check(listener.activeCount() == 0);

        List<Socket> flood = new ArrayList<>();
        for (int i = 0; i < PlayLinkListener.MAX_HANDSHAKES; i++) {
            Socket socket = new Socket("192.168.1." + (4 + i));
            flood.add(socket);
            listener.accepted(socket, interfaces);
        }
        Socket excess = new Socket("192.168.1.4");
        listener.accepted(excess, interfaces);
        check(excess.closed && listener.activeCount() == PlayLinkListener.MAX_HANDSHAKES);

        for (int i = 0; i < flood.size(); i++) handshakes.get(i + 1).complete(true);
        Socket samePeer = new Socket("192.168.1.4");
        listener.accepted(samePeer, interfaces);
        check(!samePeer.closed && listener.activeCount() == PlayLinkListener.MAX_HANDSHAKES + 1);
        handshakes.get(handshakes.size() - 1).complete(true);
        Socket[] peers = new Socket[PlayLinkListener.MAX_PER_PEER - 2];
        for (int i = 0; i < peers.length; i++) {
            peers[i] = new Socket("192.168.1.4");
            listener.accepted(peers[i], interfaces);
            handshakes.get(handshakes.size() - 1).complete(true);
            check(!peers[i].closed);
        }
        Socket overPeerCap = new Socket("192.168.1.4");
        listener.accepted(overPeerCap, interfaces);
        check(overPeerCap.closed);

        var overlap = new PeerAdmission.Interface("bt0", PeerAdmission.Kind.OTHER, true,
                List.of(new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.9"), 24, 0)));
        listener.poll(List.of(owner, overlap));
        check(listener.activeCount() == 0 && flood.stream().allMatch(socket -> socket.closed));

        Socket badHost = new Socket("192.168.1.4");
        listener.accepted(badHost, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(badHost, "GET /v1/hello HTTP/1.1\r\nHost: example.local:8767\r\n\r\n".getBytes());
        check(badHost.closed && received.isEmpty());

        Socket valid = new Socket("192.168.1.4");
        listener.accepted(valid, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(valid, "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes());
        check(valid.closed && received.equals(List.of("GET /v1/hello")));

        Socket oversized = new Socket("192.168.1.4");
        listener.accepted(oversized, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(oversized, "POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\nContent-Length: 1025\r\n\r\n".getBytes());
        check(oversized.closed && received.size() == 1);

        rejectsDeadline(listener, now[0]);
        rejectsDeadline(listener, now[0] - 1);
        rejectsDeadline(listener, Long.MAX_VALUE);
        rejectsDeadline(listener, Long.MAX_VALUE - 1);
        Socket noWindow = new Socket("192.168.1.4");
        listener.accepted(noWindow, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(noWindow, commit);
        check(noWindow.closed && received.size() == 1);

        listener.openWindow(now[0] + windowDuration);
        Socket enrol = new Socket("192.168.1.4");
        listener.accepted(enrol, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(enrol, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        check(!enrol.closed && received.size() == 2);
        Socket contender = new Socket("192.168.1.8");
        listener.accepted(contender, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(contender, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        check(contender.closed && !enrol.closed);
        listener.npIssued(enrol);
        long firstDeadline = now[0] + PlayLinkListener.REVEAL_MS;
        now[0]++;
        listener.npIssued(enrol);
        now[0] = firstDeadline;
        check(!listener.revealReceived(enrol));
        check(enrol.closed);

        Socket evicted = new Socket("192.168.1.4");
        listener.accepted(evicted, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(evicted, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        check(!evicted.closed);
        listener.ownerEvict();
        check(evicted.closed);
        Socket afterEvict = new Socket("192.168.1.4");
        listener.accepted(afterEvict, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(afterEvict, commit);
        check(afterEvict.closed);

        listener.openWindow(now[0] + windowDuration);
        Socket beforeClose = new Socket("192.168.1.4");
        listener.accepted(beforeClose, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(beforeClose, commit);
        check(!beforeClose.closed);
        listener.closeWindow();
        check(beforeClose.closed);
        Socket afterClose = new Socket("192.168.1.4");
        listener.accepted(afterClose, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        int beforeRefusal = received.size();
        listener.read(afterClose, commit);
        check(afterClose.closed && received.size() == beforeRefusal);

        listener.openWindow(now[0] + windowDuration);
        Socket noNp = new Socket("192.168.1.4");
        listener.accepted(noNp, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(noNp, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        check(!noNp.closed);
        listener.read(noNp, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        check(noNp.closed);

        Socket noIssue = new Socket("192.168.1.4");
        listener.accepted(noIssue, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(noIssue, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        check(!noIssue.closed);
        now[0] += PlayLinkListener.REQUEST_MS;
        listener.poll(interfaces);
        check(noIssue.closed);

        Socket lateIssue = new Socket("192.168.1.4");
        listener.accepted(lateIssue, interfaces);
        handshakes.get(handshakes.size() - 1).complete(true);
        listener.read(lateIssue, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        now[0] += PlayLinkListener.REQUEST_MS;
        listener.npIssued(lateIssue);
        check(lateIssue.closed);

        PlayLinkListener continuing = new PlayLinkListener(() -> now[0], () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> true, owner, prefix, pending, windowDuration);
        continuing.openWindow(now[0] + windowDuration);
        Socket sequence = new Socket("192.168.1.4");
        continuing.accepted(sequence, interfaces);
        continuing.read(sequence, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        continuing.outputStarted(sequence);
        continuing.npIssued(sequence);
        now[0]++;
        check(continuing.revealReceived(sequence));
        check(!continuing.revealReceived(sequence));
        continuing.read(sequence, "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes());
        check(!sequence.closed);
        continuing.outputStarted(sequence);
        check(continuing.readRemaining(sequence) == PlayLinkListener.WRITE_MS);
        now[0] += PlayLinkListener.WRITE_MS;
        continuing.poll(interfaces);
        check(sequence.closed);
        continuing.stop();

        PlayLinkListener revealWindow = new PlayLinkListener(() -> now[0], () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> true, owner, prefix, pending, windowDuration);
        long windowEnd = now[0] + PlayLinkListener.REVEAL_MS;
        revealWindow.openWindow(windowEnd);
        Socket lateReveal = new Socket("192.168.1.4");
        revealWindow.accepted(lateReveal, interfaces);
        revealWindow.read(lateReveal, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        now[0]++;
        revealWindow.npIssued(lateReveal);
        now[0] = windowEnd;
        check(!revealWindow.revealReceived(lateReveal) && lateReveal.closed);
        Socket lateCommit = new Socket("192.168.1.4");
        revealWindow.accepted(lateCommit, interfaces);
        revealWindow.read(lateCommit, commit);
        check(lateCommit.closed);

        windowEnd = now[0] + PlayLinkListener.REVEAL_MS;
        revealWindow.openWindow(windowEnd);
        Socket windowLateNp = new Socket("192.168.1.4");
        revealWindow.accepted(windowLateNp, interfaces);
        revealWindow.read(windowLateNp, commit);
        check(!windowLateNp.closed);
        now[0] = windowEnd;
        revealWindow.npIssued(windowLateNp);
        check(windowLateNp.closed);
        revealWindow.stop();

        Socket open = new Socket("192.168.1.4");
        listener.accepted(open, interfaces);
        listener.stop();
        check(open.closed && acceptClosed[0] && listener.activeCount() == 0);
        CountDownLatch entered = new CountDownLatch(1);
        PlayLinkListener blocking = new PlayLinkListener(() -> now[0], () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> {
                    entered.countDown();
                    try { ((Socket) socket).closedSignal.await(); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    return false;
                }, owner, prefix, pending, windowDuration);
        Socket blocked = new Socket("192.168.1.4");
        blocking.accepted(blocked, interfaces);
        Thread reader = new Thread(() -> blocking.read(blocked,
                "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes()));
        reader.setDaemon(true);
        reader.start();
        check(entered.await(2, TimeUnit.SECONDS));
        now[0] += 1_000;
        blocking.poll(interfaces);
        check(!blocked.closed);
        blocking.outputStarted(blocked);
        blocking.outputStarted(blocked);
        now[0] += PlayLinkListener.WRITE_MS;
        blocking.poll(interfaces);
        check(blocked.closed && blocking.activeCount() == 0);
        reader.join(2_000);
        check(!reader.isAlive());
        boolean[] lastClosed = {false};
        PlayLinkListener throwing = new PlayLinkListener(() -> now[0], () -> { throw new IllegalStateException(); },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> false, owner, prefix,
                new PlayLinkListener.PendingEnrolment() {
                    public boolean claim(PlayLinkListener.SocketPort socket) { return true; }
                    public void release(PlayLinkListener.SocketPort socket) { throw new IllegalStateException(); }
                    public void evict() { }
                    public void stop() { lastClosed[0] = true; }
                }, windowDuration);
        Socket first = new Socket("192.168.1.4");
        Socket second = new Socket("192.168.1.5");
        throwing.accepted(first, interfaces);
        throwing.accepted(second, interfaces);
        now[0] += PlayLinkListener.HANDSHAKE_MS;
        throwing.poll(interfaces);
        check(first.closed && second.closed && throwing.activeCount() == 0);
        first = new Socket("192.168.1.4");
        second = new Socket("192.168.1.5");
        throwing.accepted(first, interfaces);
        throwing.accepted(second, interfaces);
        try { throwing.stop(); throw new AssertionError(); } catch (IllegalStateException expected) { }
        check(first.closed && second.closed && lastClosed[0] && throwing.activeCount() == 0);
        checkPostRoutes(owner, prefix, pending);
        checkHttpBoundaries(owner, prefix, pending);
        System.out.println("PlayLinkListenerTest: OK");
    }

    private static void checkHttpBoundaries(PeerAdmission.Interface owner, PeerAdmission.Prefix prefix,
                                            PlayLinkListener.PendingEnrolment pending) throws Exception {
        List<String> bodies = new ArrayList<>();
        var listener = new PlayLinkListener(() -> 0, () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> {
                    bodies.add(new String(body, StandardCharsets.US_ASCII));
                    return false;
                }, owner, prefix, pending, PlayLinkListener.REVEAL_MS);
        listener.openWindow(PlayLinkListener.REVEAL_MS);
        String run = "/v1/runs/0123456789abcdef0123456789abcdef/text";
        // gpu_link.py body_limit(): enrol 1024, status/advertise/lane status 2048, text 8192, GET zero.
        for (String target : List.of("/v1/enrol", "/v1/status", "/v1/advertise",
                "/v1/lanes/g1/status", "/v1/lanes/g2/status", "/v1/lanes/g3/status", run, "/v1/hello")) {
            int limit = switch (target) {
                case "/v1/enrol" -> 1_024;
                case "/v1/hello" -> 0;
                default -> target.equals(run) ? 8_192 : 2_048;
            };
            String method = target.equals("/v1/hello") ? "GET" : "POST";
            // gpu_link_server.py HEADER_BYTES is 8000.
            String body = "x".repeat(limit);
            checkBoundary(listener, owner, bodies, boundedRequest(method, target, body, 8_000), body, true);
            checkBoundary(listener, owner, bodies, boundedRequest(method, target, body + "x", 8_000), body, false);
            checkBoundary(listener, owner, bodies, boundedRequest(method, target, body, 8_001), body, false);
        }
        listener.stop();
    }

    private static byte[] boundedRequest(String method, String target, String body, int headerBytes) {
        // gpu_link_server.py _headers() counts the final CRLF in HEADER_BYTES.
        String fields = "Host: 192.168.1.2:8767\r\nContent-Type: application/json\r\n"
                + "Content-Length: " + body.length() + "\r\nX-Padding: ";
        String terminator = "\r\n\r\n";
        return (method + " " + target + " HTTP/1.1\r\n" + fields
                + "a".repeat(headerBytes - fields.length() - terminator.length()) + terminator + body)
                .getBytes(StandardCharsets.US_ASCII);
    }

    private static void checkBoundary(PlayLinkListener listener, PeerAdmission.Interface owner,
                                      List<String> bodies, byte[] request, String body, boolean accepted)
            throws Exception {
        var socket = new Socket("192.168.1.4");
        listener.accepted(socket, List.of(owner));
        int before = bodies.size();
        // Split the request before its last byte to cover a fragmented body or final header CRLF.
        listener.read(socket, Arrays.copyOf(request, request.length - 1));
        check(bodies.size() == before);
        if (accepted) check(!socket.closed);
        if (!socket.closed) listener.read(socket, new byte[] {request[request.length - 1]});
        check(socket.closed && bodies.size() == before + (accepted ? 1 : 0));
        if (accepted) check(bodies.get(before).equals(body));
    }

    private static void checkPostRoutes(PeerAdmission.Interface owner, PeerAdmission.Prefix prefix,
                                        PlayLinkListener.PendingEnrolment pending) throws Exception {
        List<String> submissions = new ArrayList<>();
        var listener = new PlayLinkListener(() -> 0, () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> {
                    submissions.add(target + " " + new String(body, java.nio.charset.StandardCharsets.US_ASCII));
                    return false;
                }, owner, prefix, pending, PlayLinkListener.REVEAL_MS);
        String run = "/v1/runs/0123456789abcdef0123456789abcdef/text";
        for (String target : List.of("/v1/status", "/v1/advertise", "/v1/lanes/g1/status",
                "/v1/lanes/g2/status", "/v1/lanes/g3/status", run)) {
            Socket socket = new Socket("192.168.1.4");
            listener.accepted(socket, List.of(owner));
            int before = submissions.size();
            listener.read(socket, post(target, "{}"));
            check(socket.closed && submissions.size() == before + 1
                    && submissions.get(before).equals(target + " {}"));
        }
        for (String target : List.of("/v1/lane/g1/status", "/v1/lanes/g4/status",
                "/v1/lanes/g1/status?x=1", "/v1/lanes/g1/status/", "/v1/text/0123456789abcdef0123456789abcdef",
                run.replace("abcdef", "ABCDEF"), run.replace("0123", ""), run + "/extra")) {
            Socket socket = new Socket("192.168.1.4");
            listener.accepted(socket, List.of(owner));
            int before = submissions.size();
            listener.read(socket, post(target, "{}"));
            check(socket.closed && submissions.size() == before);
        }
        listener.stop();
    }
}
