// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.function.LongSupplier;

public final class PlayLinkRangeRefusalTest {
    private static final byte[] EMPTY = new byte[0];
    private static final byte[] KEY = new byte[LinkProto.KEY_BYTES];
    private static final String COMPUTER = LinkProto.pc_id(KEY);
    private static final String MODELS = "/v1/models";
    private static final String MODEL = MODELS + "/" + "a".repeat(64);
    private static final String RANGE = "bytes=0-1 ";

    public static void main(String[] args) throws Exception {
        var core = new PlayLinkServiceCore(id -> COMPUTER.equals(id) ? KEY : null,
                () -> 0, byte[]::new, "OPOS phone");
        var prefix = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
        var owner = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(prefix));
        List<byte[]> writes = new ArrayList<>();
        var tls = new PlayLinkListener.TlsPort() {
            public void begin(PlayLinkListener.SocketPort socket, String[] protocols, Callback callback) {
                callback.complete(true);
            }

            public void write(PlayLinkListener.SocketPort socket, byte[] response,
                              LongSupplier remaining, Runnable complete) {
                writes.add(response);
                complete.run();
            }
        };
        var pending = new PlayLinkListener.PendingEnrolment() {
            public boolean claim(PlayLinkListener.SocketPort socket) {
                throw new AssertionError("Unexpected enrolment");
            }

            public void release(PlayLinkListener.SocketPort socket) { }
            public void evict() { }
            public void stop() { }
        };
        var listener = new PlayLinkListener(() -> 0, () -> { }, tls, new PlayLinkRequests(core),
                owner, prefix, pending, PlayLinkListener.REVEAL_MS);

        byte[] nonce = new byte[LinkProto.NONCE_BYTES];
        String modelAuth = signedHeaders(core, MODEL, nonce);
        // Change only the wire Range, keeping the MAC and nonce used by the next request.
        byte[] changed = send(listener, owner, writes, MODEL, RANGE.trim(), modelAuth);
        checkReply(changed, "401 Unauthorized", EMPTY, null);
        checkModelReply(send(listener, owner, writes, MODEL, RANGE, modelAuth), nonce);

        nonce[0]++;
        checkModelReply(send(listener, owner, writes, MODELS, RANGE, signedHeaders(core, MODELS, nonce)), nonce);

        nonce[0]++;
        String work = "/v1/work?wait=0";
        checkReply(send(listener, owner, writes, work, RANGE, signedHeaders(core, work, nonce)),
                "401 Unauthorized", EMPTY, null);
        checkReply(send(listener, owner, writes, "/v1/hello", RANGE, ""),
                "400 Bad Request", LinkProto.error_reply("request"), null);
        listener.stop();
        System.out.println("PlayLinkRangeRefusalTest: OK");
    }

    private static String signedHeaders(PlayLinkServiceCore core, String target, byte[] nonce) {
        String mac = LinkProto.request_mac(KEY, core.epoch(COMPUTER), "GET", target, RANGE, nonce, EMPTY);
        return "X-Link-Nonce: " + HexFormat.of().formatHex(nonce) + "\r\nX-Link-Mac: " + mac + "\r\n";
    }

    private static byte[] send(PlayLinkListener listener, PeerAdmission.Interface owner,
                               List<byte[]> writes, String target, String range, String auth) throws Exception {
        var socket = PlayLinkListenerTest.readySocket(listener, owner);
        var request = "GET " + target + " HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                + "X-Link-Pc: " + COMPUTER + "\r\nX-Link-Proto: " + LinkProto.PROTO + "\r\n"
                + "Range: " + range + "\r\n" + auth + "\r\n";
        writes.clear();
        listener.read(socket, request.getBytes(StandardCharsets.US_ASCII));
        check(socket.closed, target + " connection stayed open");
        check(writes.size() == 1, target + " expected exactly one write, got " + writes.size());
        return writes.get(0);
    }

    private static void checkModelReply(byte[] response, byte[] nonce) {
        byte[] error = LinkProto.error_reply("model");
        checkReply(response, "404 Not Found", error, LinkProto.reply_mac(KEY, nonce, 404, "", error));
    }

    private static void checkReply(byte[] response, String status, byte[] expectedBody, String mac) {
        String wire = new String(response, StandardCharsets.ISO_8859_1);
        int split = wire.indexOf("\r\n\r\n");
        check(split >= 0, "Missing HTTP header terminator");
        List<String> headers = Arrays.asList(wire.substring(0, split).split("\r\n"));
        check(headers.get(0).equals("HTTP/1.1 " + status), "Expected " + status + ", got " + headers.get(0));
        byte[] body = Arrays.copyOfRange(response, split + "\r\n\r\n".length(), response.length);
        check(Arrays.equals(body, expectedBody), status + " unexpected body bytes");
        check(headers.contains("Content-Length: " + body.length), status + " incorrect body length");
        List<String> macHeaders = headers.stream().filter(line -> line.startsWith("X-Link-Mac:")).toList();
        check(macHeaders.equals(mac == null ? List.of() : List.of("X-Link-Mac: " + mac)),
                status + " unexpected reply MAC");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
