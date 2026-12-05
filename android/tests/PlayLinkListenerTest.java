package os.opos.launcher;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

public final class PlayLinkListenerTest {
    private static final class Socket implements PlayLinkListener.SocketPort {
        final InetAddress peer;
        final InetSocketAddress local;
        boolean closed;
        Socket(String peer) throws Exception {
            this.peer = InetAddress.getByName(peer);
            local = new InetSocketAddress("192.168.1.2", 8767);
        }
        public InetAddress peer() { return peer; }
        public int peerScope() { return 0; }
        public InetSocketAddress local() { return local; }
        public void close() { closed = true; }
    }

    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }

    public static void main(String[] args) throws Exception {
        long[] now = {0};
        boolean[] acceptClosed = {false};
        List<PlayLinkListener.TlsPort.Callback> handshakes = new ArrayList<>();
        List<String> received = new ArrayList<>();
        PlayLinkListener.PendingEnrolment pending = new PlayLinkListener.PendingEnrolment() {
            PlayLinkListener.SocketPort holder;
            public boolean claim(PlayLinkListener.SocketPort socket) {
                if (holder != null) return false;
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
        PlayLinkListener listener = new PlayLinkListener(() -> now[0], () -> acceptClosed[0] = true,
                (socket, protocols, callback) -> {
                    check(protocols.length == 1 && protocols[0].equals("TLSv1.3"));
                    handshakes.add(callback);
        }, (socket, method, target, headers, body) -> { received.add(method + " " + target); return target.equals("/v1/enrol"); }, owner, prefix, pending, now[0] + 100 * PlayLinkListener.REQUEST_MS);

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
                (socket, method, target, headers, body) -> true, owner, prefix, pending, now[0] + PlayLinkListener.REQUEST_MS);
        Socket sequence = new Socket("192.168.1.4");
        continuing.accepted(sequence, interfaces);
        continuing.read(sequence, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        continuing.npIssued(sequence);
        now[0]++;
        check(continuing.revealReceived(sequence));
        check(!continuing.revealReceived(sequence));
        continuing.read(sequence, "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes());
        check(!sequence.closed);
        now[0] += PlayLinkListener.REQUEST_MS;
        continuing.read(sequence, "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes());
        check(sequence.closed);
        continuing.stop();

        PlayLinkListener revealWindow = new PlayLinkListener(() -> now[0], () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> true, owner, prefix, pending,
                now[0] + PlayLinkListener.REVEAL_MS);
        Socket lateReveal = new Socket("192.168.1.4");
        revealWindow.accepted(lateReveal, interfaces);
        revealWindow.read(lateReveal, ("POST /v1/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "Content-Type: application/json\r\nContent-Length: 2\r\n\r\n{}").getBytes());
        revealWindow.npIssued(lateReveal);
        now[0] += PlayLinkListener.REVEAL_MS;
        check(!revealWindow.revealReceived(lateReveal) && lateReveal.closed);
        revealWindow.stop();

        Socket open = new Socket("192.168.1.4");
        listener.accepted(open, interfaces);
        listener.stop();
        check(open.closed && acceptClosed[0] && listener.activeCount() == 0);
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch resume = new java.util.concurrent.CountDownLatch(1);
        PlayLinkListener blocking = new PlayLinkListener(() -> now[0], () -> { },
                (socket, protocols, callback) -> callback.complete(true),
                (socket, method, target, headers, body) -> {
                    entered.countDown();
                    try { resume.await(); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    return false;
                }, owner, prefix, pending, now[0] + 100 * PlayLinkListener.REQUEST_MS);
        Socket blocked = new Socket("192.168.1.4");
        blocking.accepted(blocked, interfaces);
        Thread reader = new Thread(() -> blocking.read(blocked,
                "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n\r\n".getBytes()));
        reader.start();
        check(entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
        now[0] += 1_000;
        blocking.poll(interfaces);
        check(!blocked.closed);
        blocking.outputStarted(blocked);
        blocking.outputStarted(blocked);
        now[0] += PlayLinkListener.WRITE_MS;
        blocking.poll(interfaces);
        check(blocked.closed && blocking.activeCount() == 0);
        resume.countDown();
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
                }, now[0] + PlayLinkListener.REQUEST_MS);
        Socket first = new Socket("192.168.1.4");
        Socket second = new Socket("192.168.1.5");
        throwing.accepted(first, interfaces);
        throwing.accepted(second, interfaces);
        try { throwing.stop(); throw new AssertionError(); } catch (IllegalStateException expected) { }
        check(first.closed && second.closed && lastClosed[0] && throwing.activeCount() == 0);
        System.out.println("PlayLinkListenerTest: OK");
    }
}
