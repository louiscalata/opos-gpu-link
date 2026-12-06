package os.opos.launcher;

import android.content.Intent;
import android.net.Uri;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.KeyManagerFactory;
import java.security.KeyStore;

public final class WirelessClientProtocolTest {
    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();
    private static final String PIN = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private static final String CHALLENGE = "AAAAAAAAAAAAAAAAAAAAAA";
    private static final String QR = "opos-gpulink://pair?v=1&h=192.168.1.8&p=47867&fp="
            + PIN + "&c=" + CHALLENGE + "&e=200";
    private static final String OK = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n"
            + "X-Link-Mac: " + "a".repeat(64) + "\r\n\r\n{}";

    public static void main(String[] args) throws Exception {
        parser();
        ipv6Literals();
        ipv6DoesNotResolve();
        pairingLaunch();
        lifecycle();
        relay();
        workRelay();
        pairingFrames();
        tlsSession();
        System.out.println("WirelessClientProtocolTest: OK");
    }

    private static void parser() throws Exception {
        WirelessPairing.Invitation invitation = WirelessPairing.parse(QR, 199);
        eq(invitation, WirelessPairing.manual("192.168.1.8", "47867", PIN, CHALLENGE, "200", 199));
        for (String invalid : new String[] {
                QR.replace("v=1", "v=2"), QR.replace("192.168.1.8", "127.0.0.1"),
                QR.replace("192.168.1.8", "8.8.8.8"), QR.replace("192.168.1.8", "fe80::1%wlan0"),
                QR.replace("192.168.1.8", "::ffff:192.168.1.8"), QR.replace("192.168.1.8", "computer.local"),
                QR.replace("47867", "65536"), QR.replace(PIN, PIN + "="),
                QR.replace(CHALLENGE, CHALLENGE.substring(1)), QR.replace(PIN, PIN.substring(1) + "B"),
                QR.replace("200", "0200"), QR + "&e=400", QR + "#fragment" }) {
            rejects(IllegalArgumentException.class, () -> WirelessPairing.parse(invalid, 199));
        }
        rejects(IllegalArgumentException.class, () -> WirelessPairing.parse(QR, 200));
        eq("fd00:0:0:0:0:0:0:1", WirelessPairing.parse(QR.replace("192.168.1.8", "fd00::1"), 199)
                .peer().address().getHostAddress());
        InetAddress local = InetAddress.getByName("192.168.1.7");
        check(WirelessPairing.onLink(local, 24, invitation.peer().address()));
        check(!WirelessPairing.onLink(local, 24, InetAddress.getByName("192.168.2.8")));
        check(!WirelessPairing.onLink(local, 24, InetAddress.getByName("192.168.1.255")));
        eq("358641", WirelessPairing.code(invitation, new byte[32]));
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        WirelessPairing.preface(wire, new byte[] {1, 2, 3});
        check(java.util.Arrays.equals(wire.toByteArray(), join(WirelessPairing.ascii("OPOS-WL-CERT 1 3\n"),
                new byte[] {1, 2, 3})));
    }

    private static void ipv6Literals() throws Exception {
        HexFormat hex = HexFormat.of();
        for (String host : new String[] {
                "a:", ":", "::::", "dead:beef:", "1:2:3", "fd00::1::2", "fd00:1:2:3:4:5:6:7:8",
                "fd000::1", "fd00:0000:0000:0000:0000:0000:0000:00001", "fd00:::1", "fd00:1:",
                "[fd00::1]", "fd00::1%wlan0", "fd00::192.168.1.8", "::ffff:c0a8:108",
                "fd00:1:2:3:4:5:6::7", "2001:db8::1", "::1" }) {
            rejects(IllegalArgumentException.class,
                    () -> WirelessPairing.parse(QR.replace("192.168.1.8", host), 199));
        }
        for (String host : new String[] {
                "fd00:0000:0000:0000:0000:0000:0000:00001", "fd00:1:2:3:4:5:6:00001",
                "a:", "::::", "fd00::1::2", "fd00:1:2:3:4:5:6:7:8" }) {
            rejects(IllegalArgumentException.class, () -> WirelessPairing.ipv6Bytes(host));
        }
        for (String[] literal : new String[][] {
                {"fd00::1", "fd000000000000000000000000000001"},
                {"FD00::1", "fd000000000000000000000000000001"},
                {"fdab:cdef:1234::5", "fdabcdef123400000000000000000005"},
                {"fd00:abcd:0002:0034:0567:8978:bcde:000f", "fd00abcd0002003405678978bcde000f"},
                {"fd00:1:2:3:4:5:6::", "fd000001000200030004000500060000"} }) {
            var address = WirelessPairing.parse(QR.replace("192.168.1.8", literal[0]), 199).peer().address();
            eq(literal[1], hex.formatHex(address.getAddress()));
        }
        for (String[] literal : new String[][] {
                {"2001:db8::1", "20010db8000000000000000000000001"},
                {"::1", "00000000000000000000000000000001"} }) {
            byte[] bytes = WirelessPairing.ipv6Bytes(literal[0]);
            eq(literal[1], hex.formatHex(bytes));
            var address = InetAddress.getByAddress(bytes);
            check(!WirelessPairing.eligible(address));
        }
    }

    private static void ipv6DoesNotResolve() throws IOException {
        String source = Files.readString(Path.of("app/src/main/java/os/opos/launcher/WirelessPairing.java"));
        for (String method : new String[] {"getByName", "getAllByName", "getHostName"}) {
            if (source.contains(method)) throw new AssertionError("WirelessPairing calls resolver API: " + method);
        }
    }

    private static void pairingLaunch() throws Exception {
        var expected = WirelessPairing.parse(QR, 199);
        var fromScanner = new Intent(Intent.ACTION_VIEW, Uri.parse(QR));
        eq(expected, WirelessPairing.fromIntent(fromScanner, 199));
        eq(expected, WirelessPairing.fromIntent(fromScanner.addCategory(Intent.CATEGORY_BROWSABLE), 199));
        check(WirelessPairing.fromIntent(new Intent("other", Uri.parse(QR)), 199) == null);
        rejects(IllegalArgumentException.class,
                () -> WirelessPairing.fromIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(QR + "#extra")), 199));
    }

    private static void lifecycle() throws Exception {
        WirelessLinkHealth health = new WirelessLinkHealth();
        WirelessSession first = new WirelessSession(health);
        WirelessSession second = new WirelessSession(health);
        check(!WirelessSession.enabled(null) && !WirelessSession.enabled(false) && WirelessSession.enabled(true));
        check(!health.snapshot().healthy);
        first.authenticated();
        check(health.snapshot().healthy);
        String lease = "0".repeat(32);
        check(first.claim("gpu", "first", lease));
        check(first.permits(lease, "gpu"));
        check(!first.permits(lease, "g1"));
        first.retire();
        check(!health.snapshot().healthy);
        ComputerLinkState fallback = new ComputerLinkState(true, true, health.snapshot());
        eq(ComputerLinkState.Transport.WIFI, fallback.pauseTransport("gpu", "first"));
        eq(ComputerLinkState.Transport.USB, fallback.preferredTransport());
        second.authenticated();
        check(!second.claim("gpu", "first", lease));
        check(!first.permits(lease, "gpu"));
        check(second.claim("gpu", "retry", lease));
        WirelessSession replacement = new WirelessSession(health);
        replacement.authenticated();
        check(!second.permits(lease, "gpu"));
        try (Socket unused = new Socket()) {
            rejects(WirelessRelay.Refused.class, () -> second.dispatch(null, unused));
        }
        second.retire();
        check(health.snapshot().healthy);
        int delay = 0;
        for (int expected : new int[] {1, 2, 4, 8, 16, 30, 30}) {
            delay = WirelessSession.nextDelay(delay);
            eq(expected, delay);
        }
    }

    private static void relay() throws Exception {
        String request = "POST /v1/status HTTP/1.1\r\nHost: localhost\r\nContent-Length: 2\r\n\r\n{}";
        try (ServerSocket local = listener()) {
            FutureTask<Void> fake = run(() -> {
                try (Socket socket = local.accept()) {
                    String relayed = request.replace("\r\n\r\n", "\r\nX-Link-Relay: wireless\r\n\r\n");
                    eq(relayed, read(socket.getInputStream(), relayed.length()));
                    WirelessPairing.send(socket.getOutputStream(), OK);
                }
            });
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            exchange(request, response, () -> connect(local));
            fake.get(5, TimeUnit.SECONDS);
            eq(OK.replace("Connection: close\r\n", "").replace("\r\n\r\n", "\r\nConnection: keep-alive\r\n\r\n"),
                    response.toString(java.nio.charset.StandardCharsets.US_ASCII));
        }
        for (String invalid : new String[] {
                request.replace("/v1/status", "/v1/enrol"),
                request.replace("POST /v1/status", "GET /v1/app-control"),
                request.replace("/v1/status", "/v1/status?unknown=1"),
                request.replace("POST", "GET"),
                request.replace("Content-Length: 2", "Content-Length: 2049"),
                request.replace("Content-Length: 2", "Transfer-Encoding: chunked"),
                request.replace("Content-Length: 2", "Content-Length: 2\r\ncontent-length: 2"),
                request.replace("Host: localhost", "Host: localhost\r\nX-Link-Relay: usb"),
                request.replace("Host: localhost", "Host: " + "a".repeat(8000)),
                request.replace("Host: localhost", "Host: localhost\r\n"
                        + java.util.stream.IntStream.range(0, 40).mapToObj(i -> "X-" + i + ": y")
                                .collect(java.util.stream.Collectors.joining("\r\n"))),
                request.replace("/v1/status", "/" + "a".repeat(2000)) }) {
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            rejects(WirelessRelay.Refused.class, () -> exchange(invalid, response,
                    () -> { throw new AssertionError("Opened loopback on refused input"); }));
            eq("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                    response.toString(java.nio.charset.StandardCharsets.US_ASCII));
        }
    }

    private static void workRelay() throws Exception {
        String target = "/v1/work?wait=0&waiting=1";
        // This fixture comes from WirelessSession.send with synthetic signing inputs.
        String request = "GET " + target + " HTTP/1.1\r\n"
                + "Content-Length: 0\r\n"
                + "Host: 192.168.1.8:47867\r\n"
                + "Accept-Encoding: identity\r\n"
                + "Connection: keep-alive\r\n"
                + "X-Link-Proto: 2\r\n"
                + "X-Link-Pc: 66687aadf862bd77\r\n"
                + "X-Link-Nonce: 000000000000000000000000\r\n"
                + "X-Link-Mac: 40c5909a88ffee3aef56189a8bc451262b4431ddb63184440f6f21225f4c9636\r\n"
                + "\r\n";
        String body = "{\"lease\":\"00000000000000000000000000000000\","
                + "\"model_sha256\":\"0000000000000000000000000000000000000000000000000000000000000000\","
                + "\"question\":\"Question\","
                + "\"partial\":\"\"}";
        String reply = "HTTP/1.1 200 OK\r\nContent-Length: " + body.length()
                + "\r\nX-Link-Mac: 6136b32b1918c296eef2ad91cc675eaf65970e564fbbbcd08f6968b59e52695b\r\n\r\n" + body;
        try (ServerSocket local = listener()) {
            FutureTask<Void> backend = run(() -> {
                try (Socket socket = local.accept()) {
                    String relayed = request.replace("Host: 192.168.1.8:47867", "Host: localhost");
                    eq(relayed, read(socket.getInputStream(), relayed.length()));
                    WirelessPairing.send(socket.getOutputStream(), reply);
                }
            });
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            exchange(request, response, () -> connect(local));
            backend.get(5, TimeUnit.SECONDS);
            eq(reply.replace("\r\n\r\n", "\r\nConnection: keep-alive\r\n\r\n"),
                    response.toString(java.nio.charset.StandardCharsets.US_ASCII));
        }
        for (String old : new String[] {"/v1/work?wait=0", "/v1/lanes/g1/work?wait=0",
                "/v1/work?waiting=1&wait=0", "/v1/work?wait=0&waiting=1&extra=1"}) {
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            rejects(WirelessRelay.Refused.class, () -> exchange(request.replace(target, old), response,
                    () -> { throw new AssertionError("Opened loopback on refused work"); }));
            check(response.toString(java.nio.charset.StandardCharsets.US_ASCII).startsWith("HTTP/1.1 403 "));
        }
    }

    private static void pairingFrames() throws Exception {
        var invite = WirelessPairing.parse(QR.replace("e=200", "e=" + (System.currentTimeMillis() / 1000 + 120)), 0);
        var previous = WirelessPairing.peer("192.168.1.9", "47867", invite.peer().fingerprint());
        for (String response : new String[] {null, "", "OPOS-WL-REJECT 1\n", WirelessPairing.SAVED}) {
            boolean allow = response != null;
            try (ServerSocket companion = listener(); ServerSocket local = listener(); Socket phone = connect(companion)) {
                FutureTask<Void> backend = run(() -> {
                    for (String request : new String[] {
                            "GET /v1/hello HTTP/1.1\r\nHost: localhost\r\n\r\n",
                            "POST /v1/status HTTP/1.1\r\nHost: localhost\r\nContent-Length: 2\r\n"
                                    + "X-Link-Relay: wireless\r\n\r\n{}" }) {
                        try (Socket server = local.accept()) {
                            eq(request, read(server.getInputStream(), request.length()));
                            WirelessPairing.send(server.getOutputStream(), OK);
                        }
                    }
                });
                FutureTask<Void> peer = run(() -> {
                    try (Socket accepted = companion.accept()) {
                        InputStream in = accepted.getInputStream();
                        eq(WirelessPairing.enrol(invite), read(in, WirelessPairing.enrol(invite).length()));
                        for (String request : new String[] {
                                "GET /v1/hello HTTP/1.1\r\nHost: 192.168.1.8:47867\r\n\r\n",
                                "POST /v1/status HTTP/1.1\r\nHost: 192.168.1.8:47867\r\nContent-Length: 2\r\n\r\n{}" }) {
                            WirelessPairing.send(accepted.getOutputStream(), request);
                            check(read(in, OK.replace("close", "keep-alive").length()).endsWith("\r\n\r\n{}"));
                        }
                        WirelessPairing.send(accepted.getOutputStream(), WirelessPairing.CODE);
                        eq(WirelessPairing.confirm(allow), read(in, WirelessPairing.confirm(allow).length()));
                        if (allow && !response.isEmpty()) WirelessPairing.send(accepted.getOutputStream(), response);
                    }
                });
                var saved = previous;
                if (WirelessExchange.pair(phone, invite, new byte[32], () -> connect(local),
                        body -> body.length == 2, code -> {
                            eq("358641", code);
                            return allow;
                        })) {
                    saved = invite.peer();
                }
                eq(WirelessPairing.SAVED.equals(response) ? invite.peer() : previous, saved);
                peer.get(5, TimeUnit.SECONDS);
                backend.get(5, TimeUnit.SECONDS);
            }
        }
    }

    private static void tlsSession() throws Exception {
        WirelessTls.Identity server = identity();
        WirelessTls.Identity phone = identity();
        byte[] digest = PlayPair.certFingerprint(server.certificate().getEncoded());
        WirelessTls.Pin pin = new WirelessTls.Pin(digest);
        pin.checkServerTrusted(new X509Certificate[]{server.certificate()}, "EC");
        rejects(CertificateException.class, () -> pin.checkServerTrusted(new X509Certificate[]{phone.certificate()}, "EC"));

        KeyStore store = KeyStore.getInstance("PKCS12");
        char[] password = new char[0];
        store.load(null, password);
        store.setKeyEntry("server", server.key(), password, new X509Certificate[]{server.certificate()});
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        WirelessTls.Pin phonePin = new WirelessTls.Pin(PlayPair.certFingerprint(phone.certificate().getEncoded()));
        context.init(keys.getKeyManagers(), new javax.net.ssl.TrustManager[]{
                new javax.net.ssl.X509TrustManager() {
                    @Override public void checkClientTrusted(X509Certificate[] chain, String type)
                            throws CertificateException { phonePin.checkServerTrusted(chain, type); }
                    @Override public void checkServerTrusted(X509Certificate[] chain, String type)
                            throws CertificateException { throw new CertificateException(); }
                    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                }}, null);
        try (SSLServerSocket companion = (SSLServerSocket) context.getServerSocketFactory()
                .createServerSocket(0, 1, LOOPBACK); Socket raw = connect(companion);
                ServerSocket local = listener()) {
            companion.setNeedClientAuth(true);
            companion.setEnabledProtocols(new String[]{"TLSv1.3"});
            String hello = "GET /v1/hello HTTP/1.1\r\nHost: localhost\r\n\r\n";
            FutureTask<Void> backend = run(() -> {
                try (Socket socket = local.accept()) {
                    eq(hello, read(socket.getInputStream(), hello.length()));
                    WirelessPairing.send(socket.getOutputStream(), OK);
                }
            });
            FutureTask<Void> peer = run(() -> {
                try (SSLSocket socket = (SSLSocket) companion.accept()) {
                    socket.setSoTimeout(5000);
                    eq(WirelessPairing.SESSION, read(socket.getInputStream(), WirelessPairing.SESSION.length()));
                    WirelessPairing.send(socket.getOutputStream(), hello);
                    check(read(socket.getInputStream(), OK.replace("close", "keep-alive").length()).endsWith("{}"));
                    WirelessPairing.send(socket.getOutputStream(), "GET /no HTTP/1.1\r\nHost: localhost\r\n\r\n");
                    check(read(socket.getInputStream(), 22).startsWith("HTTP/1.1 403"));
                }
            });
            var peerPin = Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
            var address = WirelessPairing.peer("192.168.1.8", Integer.toString(companion.getLocalPort()), peerPin);
            WirelessLinkHealth health = new WirelessLinkHealth();
            WirelessSession session = new WirelessSession(health);
            try (SSLSocket tls = WirelessTls.connect(raw, address, phone)) {
                session.attach(tls);
                eq("TLSv1.3", tls.getSession().getProtocol());
                rejects(WirelessRelay.Refused.class, () -> WirelessExchange.serve(tls, session,
                        () -> connect(local), NO_POLICY));
                check(health.snapshot().healthy);
            } finally {
                session.retire();
            }
            check(!health.snapshot().healthy);
            peer.get(5, TimeUnit.SECONDS);
            backend.get(5, TimeUnit.SECONDS);
        }
    }

    // Build a small self-signed certificate from a fresh in-memory test key.
    private static WirelessTls.Identity identity() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        var pair = generator.generateKeyPair();
        var hex = HexFormat.of();
        byte[] ecSha256 = hex.parseHex("300a06082a8648ce3d040302");
        byte[] name = hex.parseHex("300c310a300806035504030c0178");
        byte[] validity = hex.parseHex("301e170d3030303130313030303030305a170d3439313233313233353935395a");
        byte[] tbs = der(48, hex.parseHex("020101"), ecSha256, name, validity, name, pair.getPublic().getEncoded());
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(pair.getPrivate());
        signature.update(tbs);
        byte[] wire = der(48, tbs, ecSha256, der(3, new byte[1], signature.sign()));
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(wire));
        return new WirelessTls.Identity() {
            @Override public java.security.PrivateKey key() { return pair.getPrivate(); }
            @Override public X509Certificate certificate() { return cert; }
        };
    }

    private static byte[] der(int tag, byte[]... values) {
        byte[] body = join(values);
        byte[] header;
        if (body.length < 128) header = new byte[]{(byte) tag, (byte) body.length};
        else if (body.length < 256) header = new byte[]{(byte) tag, (byte) 0x81, (byte) body.length};
        else header = new byte[]{(byte) tag, (byte) 0x82, (byte) (body.length >> 8), (byte) body.length};
        return join(header, body);
    }

    private static byte[] join(byte[]... values) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (byte[] value : values) bytes.writeBytes(value);
        return bytes.toByteArray();
    }

    private static final WirelessRelay.Policy NO_POLICY = new WirelessRelay.Policy() {
        @Override public void before(WirelessRelay.Request request) { }
        @Override public void replied(WirelessRelay.Request request, int status, boolean signed, byte[] body) { }
    };

    private static void exchange(String wire, ByteArrayOutputStream response, WirelessRelay.Target local)
            throws IOException {
        var in = new ByteArrayInputStream(WirelessPairing.ascii(wire));
        WirelessRelay.exchange(in, response, WirelessRelay.next(in, response), local, NO_POLICY);
    }

    private static ServerSocket listener() throws IOException {
        ServerSocket socket = new ServerSocket(0, 1, LOOPBACK);
        socket.setSoTimeout(5000);
        return socket;
    }

    private static Socket connect(ServerSocket listener) throws IOException {
        Socket socket = new Socket(LOOPBACK, listener.getLocalPort());
        socket.setSoTimeout(5000);
        return socket;
    }

    private static String read(InputStream in, int size) throws IOException {
        return new String(in.readNBytes(size), java.nio.charset.StandardCharsets.US_ASCII);
    }

    private interface Block { void run() throws Exception; }

    private static FutureTask<Void> run(Block block) {
        FutureTask<Void> task = new FutureTask<>(() -> { block.run(); return null; });
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.start();
        return task;
    }

    private static void rejects(Class<? extends Exception> type, Block block) throws Exception {
        try {
            block.run();
        } catch (Exception error) {
            if (type.isInstance(error)) return;
            throw error;
        }
        throw new AssertionError("Expected " + type.getSimpleName());
    }

    private static void check(boolean value) { if (!value) throw new AssertionError(); }

    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
