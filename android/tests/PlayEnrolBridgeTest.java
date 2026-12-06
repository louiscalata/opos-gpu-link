// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

final class PlayEnrolBridgeTest {
    private static final long WINDOW = PlayLinkListener.REQUEST_MS;
    private static final Map<String, Map<String, String>> vectors = new HashMap<>();

    public static void main(String[] args) throws Exception {
        readVectors();
        happyPath();
        decline();
        refusedFrames();
        deadlines();
        evictAndStop();
        System.out.println("PlayEnrolBridgeTest: OK");
    }

    // gpu_link_network_mode.py enrol()/receive(): challenge, approval, confirmation, saved receipt.
    // The “Both records saved” row in .design.md:220 closes pairing after phone-ready verification.
    private static void happyPath() throws Exception {
        var link = new Link(true);
        link.challenge();
        link.reveal();
        check(link.writes.isEmpty(), "Reveal must wait for the owner");
        check(vector("display_code").get("out").equals(link.state.view().code), "vector code");
        byte[] request = link.state.view().requestId();
        byte[] stale = request.clone();
        stale[0] ^= 1;
        check(!link.bridge.approve(stale) && link.writes.isEmpty(), "stale approval");
        check(link.bridge.approve(request), "approve");
        link.reply("phone-approved", tag("phone-approved"));
        link.send("companion-confirm", tag("companion-confirm"));
        link.reply("phone-confirm", tag("phone-confirm"));
        check(link.saved.isEmpty(), "saved before companion-saved");
        link.send("companion-saved", tag("companion-saved"));
        link.reply("phone-ready", tag("phone-ready"));
        check(link.socket.closed && link.state.view().closed == PairingState.Closed.PAIRED, "phone-ready closes");
        check(link.saved.size() == 1 && link.state.view().computers.size() == 1, "one saved computer");
        check(Arrays.equals(link.saved.get(0).key(), key()), "saved vector material");
    }

    // Owner-opened pairing: displayed decline sends phone-declined on the same connection, then closes.
    private static void decline() throws Exception {
        var link = new Link(true);
        link.challenge();
        link.reveal();
        check(link.bridge.decline(link.state.view().requestId()), "decline");
        link.reply("phone-declined", tag("phone-declined"));
        check(link.socket.closed && link.state.view().closed == PairingState.Closed.DECLINED,
                "decline closes connection and window");
        check(link.saved.isEmpty(), "decline must never save");
    }

    // Owner-opened pairing table: closed window, malformed Commit, second Commit and invalid Reveal.
    private static void refusedFrames() throws Exception {
        var closed = new Link(false);
        closed.commit();
        closed.refused(0);
        var wrongOrder = new Link(true);
        wrongOrder.reveal();
        wrongOrder.refused(0);
        var wrongSize = new Link(true);
        wrongSize.send("commit", label(), new byte[PlayPair.SECRET_BYTES - 1]);
        wrongSize.refused(0);
        var wrongLabel = new Link(true);
        wrongLabel.send("commit", new byte[] {(byte) 0xff}, commitment());
        wrongLabel.refused(0);
        var repeated = new Link(true);
        repeated.challenge();
        repeated.commit();
        repeated.refused(1);
        var invalidReveal = new Link(true);
        invalidReveal.challenge();
        byte[] altered = key();
        altered[0] ^= 1;
        invalidReveal.send("reveal", altered, nonce());
        invalidReveal.refused(1);
        var badTag = new Link(true);
        badTag.challenge();
        badTag.reveal();
        check(badTag.bridge.approve(badTag.state.view().requestId()), "approve before invalid tag");
        badTag.reply("phone-approved", tag("phone-approved"));
        badTag.send("companion-confirm", tag("phone-declined"));
        badTag.refused(1);
    }

    // Owner-opened pairing: the reveal deadline ends on valid Reveal, and comparison ends at window expiry.
    private static void deadlines() throws Exception {
        var late = new Link(true);
        late.delayedChallenge();
        late.now = PlayLinkListener.REVEAL_MS - 1;
        check(late.listener.readRemaining(late.socket) == 1, "listener window still open");
        check(late.state.view().slot == PairingState.Slot.AWAITING_REVEAL, "state window still open");
        late.now++;
        check(late.listener.readRemaining(late.socket) == 0, "listener expires at issuance deadline");
        check(late.state.view().slot == PairingState.Slot.FREE, "state expires at issuance deadline");
        late.now++;
        late.reveal();
        late.refused(1);

        var failed = new Link(true);
        failed.failWrite = true;
        failed.commit();
        failed.refused(1);

        var held = new Link(true);
        held.delayedChallenge();
        held.now = PlayLinkListener.REVEAL_MS - 1;
        held.reveal();
        check(held.state.view().slot == PairingState.Slot.SHOWING_CODE, "Reveal accepted before deadline");
        held.now++;
        held.listener.poll(List.of(held.owner));
        check(!held.socket.closed && held.writes.isEmpty(), "valid Reveal ends reveal timer");
        byte[] request = held.state.view().requestId();
        held.now = WINDOW;
        held.listener.poll(List.of(held.owner));
        check(!held.bridge.approve(request), "expired comparison approval");
        held.refused(1);
    }

    // Owner-opened pairing: Cancel frees the slot. Listener stop invalidates the pairing window.
    private static void evictAndStop() throws Exception {
        var evicted = new Link(true);
        evicted.challenge();
        evicted.reveal();
        byte[] request = evicted.state.view().requestId();
        evicted.listener.ownerEvict();
        check(!evicted.bridge.approve(request), "eviction drops Reveal writer");
        evicted.refused(1);
        check(evicted.state.view().closed == PairingState.Closed.CANCELLED, "cancel closes window");
        evicted.open();
        evicted.socket = PlayLinkListenerTest.readySocket(evicted.listener, evicted.owner);
        evicted.challenge();

        var stopped = new Link(true);
        stopped.challenge();
        stopped.reveal();
        request = stopped.state.view().requestId();
        stopped.listener.stop();
        check(!stopped.bridge.decline(request), "stop drops Reveal writer");
        stopped.refused(1);
        check(stopped.state.view().closed == PairingState.Closed.STOPPED, "stop closes window");
    }

    private static final class Link {
        final List<byte[]> writes = new ArrayList<>();
        final List<PairingState.Computer> saved = new ArrayList<>();
        final PairingState state;
        final PlayEnrolBridge bridge;
        final PeerAdmission.Interface owner;
        final PlayLinkListener listener;
        PlayLinkListenerTest.Socket socket;
        long now;
        boolean deferWrite;
        boolean failWrite;
        Runnable completion;

        Link(boolean open) throws Exception {
            var saver = new PairingState.Saver() {
                public void save(PairingState.Computer computer) { saved.add(computer); }
                public void forget(String id) { throw new AssertionError("unexpected forget"); }
                public void clear() { throw new AssertionError("unexpected clear"); }
            };
            state = new PairingState(List.of(), WINDOW, () -> now,
                    size -> size == PlayPair.REQUEST_ID_BYTES ? requestId() : phoneNonce(),
                    () -> true, new PlayPairChecks(hex(vector("commitment").get("cert_fp"))), saver);
            bridge = new PlayEnrolBridge(state);
            var prefix = new PeerAdmission.Prefix(InetAddress.getByName("192.168.1.2"), 24, 0);
            owner = new PeerAdmission.Interface("wlan0", PeerAdmission.Kind.WIFI, true, List.of(prefix));
            var tls = new PlayLinkListener.TlsPort() {
                public void begin(PlayLinkListener.SocketPort port, String[] protocols, Callback cb) {
                    cb.complete(true);
                }
                public void write(PlayLinkListener.SocketPort port, byte[] response,
                                  LongSupplier remaining, Runnable complete) throws IOException {
                    check(port == socket && !socket.closed && remaining.getAsLong() > 0, "reply socket");
                    if (failWrite) throw new IOException("Challenge write failed");
                    writes.add(response);
                    if (deferWrite) completion = complete;
                    else complete.run();
                }
            };
            var core = new PlayLinkServiceCore(id -> null, () -> now, byte[]::new, "OPOS phone");
            listener = new PlayLinkListener(() -> now, () -> { }, tls, new PlayLinkRequests(core, bridge),
                    owner, prefix, bridge, WINDOW);
            socket = PlayLinkListenerTest.readySocket(listener, owner);
            if (open) open();
        }

        void open() {
            check(state.openWindow() == PairingState.Open.OPENED, "open state window");
            listener.openWindow(now + WINDOW);
        }

        void challenge() {
            commit();
            reply("challenge", requestId(), phoneNonce());
            check(state.view().slot == PairingState.Slot.AWAITING_REVEAL, "challenge slot");
            check(listener.readRemaining(socket) == PlayLinkListener.REVEAL_MS, "challenge issuance timer");
        }

        void delayedChallenge() {
            deferWrite = true;
            commit();
            reply("challenge", requestId(), phoneNonce());
            check(listener.readRemaining(socket) == PlayLinkListener.REVEAL_MS, "timer starts before TLS completion");
            now += 1_000;
            completion.run();
            check(listener.readRemaining(socket) == PlayLinkListener.REVEAL_MS - 1_000,
                    "TLS completion preserves the issuance deadline");
        }

        void commit() { send("commit", label(), commitment()); }
        void reveal() { send("reveal", key(), nonce()); }

        void send(String step, byte[]... fields) {
            byte[] body = frame(step, fields);
            var wire = new ByteArrayOutputStream();
            wire.writeBytes(ascii("POST /v1/play/enrol HTTP/1.1\r\nHost: 192.168.1.2:8767\r\n"
                    + "Content-Type: application/octet-stream\r\nContent-Length: " + body.length + "\r\n\r\n"));
            wire.writeBytes(body);
            listener.read(socket, wire.toByteArray());
        }

        void reply(String step, byte[]... fields) {
            check(writes.size() == 1, "one reply for " + step);
            byte[] response = writes.remove(0);
            String text = new String(response, StandardCharsets.ISO_8859_1);
            int split = text.indexOf("\r\n\r\n");
            check(split >= 0, "HTTP header terminator");
            String headers = text.substring(0, split + 2);
            byte[] expected = frame(step, fields);
            check(headers.startsWith("HTTP/1.1 200 OK\r\n"), "HTTP status");
            check(headers.contains("\r\nContent-Type: application/octet-stream\r\n"), "HTTP content type");
            check(headers.contains("\r\nContent-Length: " + expected.length + "\r\n"), "HTTP length");
            check(headers.contains("\r\nConnection: close\r\n") == step.equals("phone-declined"),
                    "reference client persistence rule");
            check(Arrays.equals(Arrays.copyOfRange(response, split + 4, response.length), expected),
                    "exact frame for " + step);
        }

        void refused(int units) {
            check(writes.isEmpty() && socket.closed, "close without reply");
            var view = state.view();
            check(view.slot == PairingState.Slot.FREE && view.unitsCharged == units && saved.isEmpty(),
                    "released attempt without refund or save");
        }
    }

    private static byte[] frame(String step, byte[]... fields) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(field(ascii("play-pair-v1")));
        out.writeBytes(field(ascii(step)));
        for (byte[] field : fields) out.writeBytes(field(field));
        return out.toByteArray();
    }

    private static byte[] field(byte[] value) {
        return ByteBuffer.allocate(Integer.BYTES + value.length).putInt(value.length).put(value).array();
    }

    private static void readVectors() throws Exception {
        // The first successful rows share a transcript, including the NFC label.
        for (String line : Files.readAllLines(Path.of("tests/fixtures/play-pair-vectors.tsv"))) {
            if (!line.contains("\t->\tout=")) continue;
            String[] columns = line.split("\t");
            var values = new HashMap<String, String>();
            for (String column : columns) {
                int split = column.indexOf('=');
                if (split >= 0) values.put(column.substring(0, split), column.substring(split + 1));
            }
            vectors.putIfAbsent(values.getOrDefault("step", columns[0]), values);
        }
    }

    private static Map<String, String> vector(String name) { return vectors.get(name); }
    private static byte[] ascii(String text) { return text.getBytes(StandardCharsets.US_ASCII); }
    private static byte[] hex(String value) { return HexFormat.of().parseHex(value); }
    private static byte[] label() { return hex(vector("commitment").get("label")); }
    private static byte[] key() { return hex(vector("commitment").get("key")); }
    private static byte[] nonce() { return hex(vector("commitment").get("nc")); }
    private static byte[] commitment() { return hex(vector("commitment").get("out")); }
    private static byte[] phoneNonce() { return hex(vector("phone-approved").get("np")); }
    private static byte[] requestId() { return hex(vector("phone-approved").get("request_id")); }
    private static byte[] tag(String step) { return hex(vector(step).get("out")); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
