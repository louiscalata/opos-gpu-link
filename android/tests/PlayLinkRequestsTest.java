// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

final class PlayLinkRequestsTest {
    private static final byte[] EMPTY = new byte[0];
    private static final byte[] TEST_KEY = new byte[LinkProto.KEY_BYTES];
    private static final String COMPUTER = LinkProto.pc_id(TEST_KEY);

    public static void main(String[] args) {
        callbacks(false);
        callbacks(true);
        enrol();
        helloAndStatus();
        unknownRoute();
    }

    private static void callbacks(boolean fail) {
        List<String> events = new ArrayList<>();
        var reply = new PlayLinkServiceCore.Reply(204, EMPTY, null,
                () -> events.add("sent"), () -> events.add("failed"), null);
        PlayLinkRequests.writeReply(reply, response -> {
            check(events.isEmpty(), "Callback ran before the write");
            check(Arrays.equals(response, PlayLinkResponder.encode(reply)), "Writer received different bytes");
            events.add("write");
            if (fail) throw new IOException("write failed");
        });
        check(events.equals(List.of("write", fail ? "failed" : "sent")), "Write callback order");
    }

    private static void enrol() {
        var socket = new PlayLinkListener.SocketPort() {
            public InetAddress peer() { throw new AssertionError(); }
            public int peerScope() { throw new AssertionError(); }
            public InetSocketAddress local() { throw new AssertionError(); }
            public void close() { throw new AssertionError(); }
        };
        Map<String, String> headers = Map.of("X-Link-Pc", COMPUTER);
        PlayLinkListener.ResponseWriter writer = bytes -> { throw new AssertionError("Unexpected write"); };
        PlayLinkServiceCore core = core();
        var requests = new PlayLinkRequests(core, (port, actualHeaders, body, output) -> {
            check(port == socket && actualHeaders == headers && body == EMPTY && output == writer,
                    "Enrol handler received different arguments");
            return true;
        });
        String route = "/v1/play/enrol";
        check(requests.received(socket, "POST", route, headers, EMPTY, writer), "Enrol retention lost");
        check(!new PlayLinkRequests(core).received(socket, "POST", route, headers, EMPTY, writer),
                "Default enrol retained the connection");
    }

    private static void helloAndStatus() {
        var requests = new PlayLinkRequests(core());
        String version = String.valueOf(LinkProto.PROTO);
        byte[] hello = response(requests, "GET", "/v1/hello",
                Map.of("X-Link-Pc", COMPUTER, "X-Link-Proto", version), EMPTY);
        byte[] expectedEpoch = new byte[LinkProto.EPOCH_BYTES];
        byte[] expectedHello = LinkProto.hello_body("OPOS phone", expectedEpoch, LinkProto.PROTO);
        check(Arrays.equals(hello, PlayLinkResponder.encode(
                new PlayLinkServiceCore.Reply(200, expectedHello, null))), "Unsigned hello response");
        byte[] helloBody = new String(hello, StandardCharsets.UTF_8).split("\r\n\r\n", 2)[1]
                .getBytes(StandardCharsets.UTF_8);
        byte[] epoch = LinkProto.unhex(LinkProto.loads(helloBody, helloBody.length).get("epoch"),
                LinkProto.EPOCH_BYTES);
        String route = "/v1/status";
        byte[] body = ("{\"state\":\"idle\",\"lease\":null,\"copied\":null,\"total\":null,"
                + "\"gpu\":null,\"tokens\":null,\"tps\":null,\"error\":null}").getBytes(StandardCharsets.UTF_8);
        byte[] nonce = new byte[LinkProto.NONCE_BYTES];
        byte[] status = response(requests, "POST", route, Map.of(
                "X-Link-Pc", COMPUTER,
                "X-Link-Proto", version,
                "Content-Length", String.valueOf(body.length),
                "X-Link-Nonce", HexFormat.of().formatHex(nonce),
                "X-Link-Mac", LinkProto.request_mac(TEST_KEY, epoch, "POST", route, "", nonce, body)), body);
        byte[] expected = LinkProto.status_reply(null, LinkProto.PROTO);
        String mac = LinkProto.reply_mac(TEST_KEY, nonce, 200, "", expected);
        check(Arrays.equals(status, PlayLinkResponder.encode(
                new PlayLinkServiceCore.Reply(200, expected, mac))), "Signed status response");
    }

    private static void unknownRoute() {
        String route = "/v1/unknown";
        byte[] nonce = new byte[LinkProto.NONCE_BYTES];
        PlayLinkServiceCore reference = core();
        Map<String, String> headers = Map.of("X-Link-Pc", COMPUTER,
                "X-Link-Nonce", HexFormat.of().formatHex(nonce),
                "X-Link-Mac", LinkProto.request_mac(TEST_KEY, reference.epoch(COMPUTER),
                        "GET", route, "", nonce, EMPTY));
        // Separate cores keep the same signed request from being rejected as a replay.
        PlayLinkServiceCore.Reply expected = reference.handle("GET", route, headers, EMPTY);
        check(expected.status == 400 && expected.mac != null, "Core did not sign the route refusal");
        byte[] actual = response(new PlayLinkRequests(core()), "GET", route, headers, EMPTY);
        check(Arrays.equals(actual, PlayLinkResponder.encode(expected)), "Core route refusal changed");
    }

    private static PlayLinkServiceCore core() {
        LinkLanes lanes = new LinkLanes(() -> { throw new AssertionError("Unexpected lease allocation"); });
        AnswerHost host = new AnswerHost(() -> { throw new AssertionError("Unexpected answer store access"); }, lanes);
        return new PlayLinkServiceCore(id -> COMPUTER.equals(id) ? TEST_KEY : null,
                () -> 0, byte[]::new, "OPOS phone", null, new PlayLinkText(host, lanes, () -> 0), null);
    }

    private static byte[] response(PlayLinkRequests requests, String method, String route,
                                   Map<String, String> headers, byte[] body) {
        AtomicReference<byte[]> written = new AtomicReference<>();
        check(!requests.received(null, method, route, headers, body,
                bytes -> check(written.compareAndSet(null, bytes), "Response written more than once")),
                "Signed route retained the connection");
        check(written.get() != null, "Response missing");
        return written.get();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
