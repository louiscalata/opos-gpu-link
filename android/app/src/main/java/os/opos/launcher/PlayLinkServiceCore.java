// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.IntFunction;

/** Signed request state for the Play link. The listener and route handlers are separate pieces. */
final class PlayLinkServiceCore {
    interface Keys {
        byte[] find(String computerId);
        default String label(String computerId) { return null; }
    }

    static final class Reply {
        final int status;
        final byte[] body;
        final String mac;
        final Runnable sent;
        final Runnable failed;
        final BooleanSupplier canDeliver;

        Reply(int status, byte[] body, String mac) {
            this(status, body, mac, null, null, null);
        }

        Reply(int status, byte[] body, String mac, Runnable sent, Runnable failed, BooleanSupplier canDeliver) {
            this.status = status;
            this.body = body;
            this.mac = mac;
            this.sent = sent;
            this.failed = failed;
            this.canDeliver = canDeliver;
        }
    }

    private static final class Bucket {
        double left;
        double last;

        Bucket(double left, double last) {
            this.left = left;
            this.last = last;
        }
    }

    private static final class Computer {
        byte[] epoch;
        double lastSigned = Double.NEGATIVE_INFINITY;
        final Set<String> nonces = new HashSet<>();
        final Map<String, Bucket> buckets = new HashMap<>();
        final LinkedHashMap<String, History> history = new LinkedHashMap<>();
    }

    private record History(Map<String, Object> post, int acked) {}

    private static final int DISPATCH = -1;
    private static final int HISTORY_LIMIT = 64; // gpu_link.py: HISTORY_LIMIT

    private final Keys keys;
    private final PlayLinkWork work;
    private final PlayLinkText text;
    private final PlayLinkTick tick;
    private final DoubleSupplier clock;
    private final IntFunction<byte[]> random;
    private final String label;
    private final Map<String, Computer> computers = new HashMap<>();
    private final Map<String, Bucket> publicBuckets = new HashMap<>();
    private final Set<String> cleanup = new HashSet<>();

    PlayLinkServiceCore(Keys keys, DoubleSupplier clock, IntFunction<byte[]> random, String label) {
        this(keys, clock, random, label, null, null, null);
    }

    PlayLinkServiceCore(Keys keys, DoubleSupplier clock, IntFunction<byte[]> random, String label,
                        PlayLinkWork work, PlayLinkText text, PlayLinkTick tick) {
        if (!LinkProto.valid_label(label)) throw new IllegalArgumentException("label");
        this.keys = keys;
        this.work = work;
        this.text = text;
        this.tick = tick;
        this.clock = clock;
        this.random = random;
        this.label = label;
    }

    byte[] epoch(String computerId) {
        byte[] key = keys.find(computerId);
        if (key == null || !LinkProto.pc_id(key).equals(computerId)) return null;
        synchronized (this) {
            return cleanup.contains(computerId) ? null
                    : computers.computeIfAbsent(computerId, ignored -> newComputer()).epoch.clone();
        }
    }

    synchronized void resetSessions() {
        computers.keySet().retainAll(cleanup);
        publicBuckets.clear();
    }

    synchronized boolean live(String computerId) {
        Computer state = computers.get(computerId);
        return state != null && !cleanup.contains(computerId)
                && clock.getAsDouble() - state.lastSigned < PlayLinkTick.LINK_SECONDS;
    }

    private synchronized boolean active(String id, Computer expected) {
        return expected != null && computers.get(id) == expected && !cleanup.contains(id);
    }

    private Computer newComputer() {
        Computer computer = new Computer();
        computer.epoch = freshEpoch();
        return computer;
    }

    private byte[] freshEpoch() {
        byte[] value = random.apply(LinkProto.EPOCH_BYTES);
        if (value == null || value.length != LinkProto.EPOCH_BYTES) throw new IllegalStateException("epoch");
        return value.clone();
    }

    // Revoke the key in Keys before calling forget.
    void forget(String computerId) {
        synchronized (this) {
            if (!cleanup.add(computerId)) return;
            computers.put(computerId, new Computer());
        }
        if (work != null) work.invalidate(computerId);
        retryCleanup();
    }

    void retryCleanup() {
        Map<String, Computer> pending = new HashMap<>();
        synchronized (this) {
            for (String id : cleanup) pending.put(id, computers.get(id));
        }
        for (Map.Entry<String, Computer> entry : pending.entrySet()) {
            String id = entry.getKey();
            Computer state = entry.getValue();
            synchronized (state) {
                synchronized (this) {
                    if (!cleanup.contains(id) || computers.get(id) != state) continue;
                }
                try {
                    if (text != null) text.forget(id);
                    if (work != null) work.clear(id);
                    synchronized (this) {
                        cleanup.remove(id);
                        computers.remove(id);
                    }
                } catch (java.io.IOException pendingWrite) { /* Retry on maintenance. */ }
            }
        }
    }

    synchronized void remember(String computerId, String id, byte[] body, int acked) {
        Map<String, Object> post = LinkProto.parse_text(body);
        Computer state = computers.computeIfAbsent(computerId, ignored -> newComputer());
        state.history.put(id, new History(post, acked));
        while (state.history.size() > HISTORY_LIMIT) state.history.remove(state.history.keySet().iterator().next());
    }

    synchronized byte[] replay(String computerId, String id, byte[] body) {
        Computer state = computers.get(computerId);
        History history = state == null ? null : state.history.get(id);
        if (history == null) return null;
        try {
            Map<String, Object> post = LinkProto.parse_text(body);
            if (!history.post.get("offset").equals(post.get("offset"))
                    || !Arrays.equals((byte[]) history.post.get("data"), (byte[]) post.get("data"))
                    || !history.post.get("done").equals(post.get("done"))
                    || !java.util.Objects.equals(history.post.get("finish"), post.get("finish"))) return null;
        } catch (LinkProto.ProtoError invalid) {
            return null;
        }
        return LinkProto.text_reply(history.acked);
    }

    private boolean token(Map<String, Bucket> buckets, String name, int rate) {
        double now = clock.getAsDouble();
        Bucket bucket = buckets.computeIfAbsent(name, ignored -> new Bucket(rate, now));
        bucket.left = Math.min(rate, bucket.left + Math.max(0, now - bucket.last) * rate);
        bucket.last = now;
        if (bucket.left < 1) return false;
        bucket.left--;
        return true;
    }

    private static Reply error(int status, String code) {
        return new Reply(status, LinkProto.error_reply(code), null);
    }

    private static boolean unsigned(String method, String target) {
        return method.equals("GET") && target.equals("/v1/hello")
                || method.equals("POST") && target.equals("/v1/enrol");
    }

    private static int bodyLimit(String method, String target) {
        try {
            String route = (String) LinkProto.parse_target(method, target).get(0);
            return switch (route) {
                case "enrol" -> LinkProto.ENROL_BODY_LIMIT;
                case "status", "lane_status", "advertise" -> LinkProto.STATUS_BODY_LIMIT;
                case "text" -> LinkProto.TEXT_BODY_LIMIT;
                default -> 0;
            };
        } catch (LinkProto.ProtoError invalid) {
            return 0;
        }
    }

    Reply handle(String method, String target, Map<String, String> headers, byte[] body) {
        byte[] found = null;
        Map<String, String> names = null;
        if (headers != null) {
            names = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() == null) return new Reply(401, new byte[0], null);
                names.put(header.getKey(), header.getValue());
            }
        }
        String computerId = names == null ? null : names.get("X-Link-Pc");
        Computer observed;
        synchronized (this) {
            observed = computers.get(computerId);
            if ("GET".equals(method) && "/v1/hello".equals(target)
                    && LinkProto.unhex(computerId, LinkProto.PC_ID_BYTES) != null && !token(publicBuckets, "hello", 10)) // gpu_link.py _dispatch
                return error(429, "rate");
        }
        if (method != null && target != null && LinkProto.unhex(computerId, LinkProto.PC_ID_BYTES) != null
                && (!unsigned(method, target) || target.equals("/v1/hello"))) found = keys.find(computerId);
        byte[] currentKey = found == null ? null : keys.find(computerId);
        Reply prepared;
        Computer authenticated;
        synchronized (this) {
            if (computers.get(computerId) != observed && observed != null
                    || !Arrays.equals(found, currentKey))
                return new Reply(401, new byte[0], null);
            prepared = handleLocked(method, target, names, body, found);
            authenticated = computers.get(computerId);
        }
        if (prepared.status != DISPATCH) return prepared;
        byte[] nonce = LinkProto.unhex(names.get("X-Link-Nonce"), LinkProto.NONCE_BYTES);
        Reply result = dispatch(computerId, method, target, names, body, authenticated);
        if (!active(computerId, authenticated) || !Arrays.equals(found, keys.find(computerId))) {
            if (result.failed != null) result.failed.run();
            return new Reply(401, new byte[0], null);
        }
        return new Reply(result.status, result.body,
                LinkProto.reply_mac(found, nonce, result.status, "", result.body), result.sent, result.failed, result.canDeliver);
    }

    private Reply dispatch(String computerId, String method, String target, Map<String, String> headers,
                           byte[] body, Computer authenticated) {
        try {
            java.util.List<Object> parsed = LinkProto.parse_target(method, target);
            String route = (String) parsed.get(0);
            if ((route.equals("work") || route.equals("lane_work")) && work != null) {
                String pane = route.equals("work") ? "gpu" : (String) parsed.get(1);
                int wait = Math.toIntExact(((Number) parsed.get(parsed.size() - 1)).longValue());
                PlayLinkWork.Result result = work.work(computerId, pane, wait, () -> active(computerId, authenticated));
                if (result.status == 200 && text != null) {
                    String computerLabel = keys.label(computerId);
                    boolean bound;
                    synchronized (text) {
                        bound = active(computerId, authenticated)
                                && work.bind(text, computerId, pane, result, computerLabel);
                    }
                    if (!bound) {
                        if (result.failed != null) result.failed.run();
                        return error(404, "lease");
                    }
                }
                return new Reply(result.status, result.body, null, result.sent, result.failed,
                        result.lease == null ? null : () -> work.canDeliver(computerId, pane, result.lease));
            }
            if (text != null) {
                synchronized (text) {
                    if (!active(computerId, authenticated)) return new Reply(401, new byte[0], null);
                    if (route.equals("advertise")) {
                        PlayLinkText.Result result = text.advertise(computerId, body);
                        work.changed();
                        return new Reply(result.status(), result.body(), null);
                    }
                    if (route.equals("text")) {
                        PlayLinkText.Result result = text.text(computerId, hex((byte[]) parsed.get(1)), body);
                        return new Reply(result.status(), result.body(), null);
                    }
                    if (route.equals("status") || route.equals("lane_status")) {
                        String pane = route.equals("status") ? "gpu" : (String) parsed.get(1);
                        int version = String.valueOf(LinkProto.PROTO).equals(headers.get("X-Link-Proto"))
                                ? LinkProto.PROTO : LinkProto.LEGACY_PROTO;
                        Map<String, Object> status = LinkProto.parse_status(body);
                        if (status.containsKey("lead_label") && (route.equals("lane_status") || version < LinkProto.PROTO))
                            return error(400, "request");
                        PlayLinkText.Result result = text.status(computerId, pane, body, version);
                        return new Reply(result.status(), result.body(), null);
                    }
                }
            }
            return error(400, "request");
        } catch (ArithmeticException | LinkProto.ProtoError invalid) {
            return error(400, "request");
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte value : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return out.toString();
    }

    void tick() { retryCleanup(); if (tick != null) tick.tick(); }
    java.util.List<PlayLinkTick.Row> snapshot() {
        return tick == null ? java.util.Collections.emptyList() : tick.snapshot();
    }

    private synchronized Reply handleLocked(String method, String target, Map<String, String> headers,
                                            byte[] body, byte[] found) {
        if (method == null || target == null || headers == null) return new Reply(401, new byte[0], null);
        if (cleanup.contains(headers.get("X-Link-Pc"))) return new Reply(401, new byte[0], null);
        boolean publicRoute = unsigned(method, target);
        boolean modelRoute = method.equals("GET") && (target.equals("/v1/models")
                || target.matches("/v1/models/[0-9a-f]{64}"));
        if (body == null) return publicRoute ? error(400, "request") : new Reply(401, new byte[0], null);
        if (body.length > bodyLimit(method, target))
            return publicRoute ? error(413, "too_long") : new Reply(401, new byte[0], null);
        String range = headers.get("Range");
        if (range != null && !modelRoute)
            return publicRoute ? error(400, "request") : new Reply(401, new byte[0], null);
        if (!publicRoute && (headers.containsKey("Transfer-Encoding")
                || method.equals("POST") && !headers.containsKey("Content-Length")))
            return new Reply(401, new byte[0], null);

        byte[] key = null;
        byte[] nonce = null;
        String computerId = headers.get("X-Link-Pc");
        Computer state = null;
        if (publicRoute && target.equals("/v1/hello")) {
            if (found == null || !LinkProto.pc_id(found).equals(computerId))
                return new Reply(401, new byte[0], null);
        }
        if (!publicRoute) {
            nonce = LinkProto.unhex(headers.get("X-Link-Nonce"), LinkProto.NONCE_BYTES);
            if (LinkProto.unhex(computerId, LinkProto.PC_ID_BYTES) == null || nonce == null
                    || LinkProto.unhex(headers.get("X-Link-Mac"), 32) == null)
                return new Reply(401, new byte[0], null);
            key = found;
            if (key == null || key.length != LinkProto.KEY_BYTES || !LinkProto.pc_id(key).equals(computerId))
                return new Reply(401, new byte[0], null);
            state = computers.computeIfAbsent(computerId, ignored -> newComputer());
            String expected;
            try {
                expected = LinkProto.request_mac(key, state.epoch, method, target,
                        range == null ? "" : range, nonce, body);
            } catch (LinkProto.ProtoError invalid) {
                return new Reply(401, new byte[0], null);
            }
            if (!LinkProto.same_mac(headers.get("X-Link-Mac"), expected))
                return new Reply(401, new byte[0], null);
            String nonceText = headers.get("X-Link-Nonce");
            if (state.nonces.contains(nonceText)) return new Reply(401, new byte[0], null);
            if (state.nonces.size() >= LinkProto.NONCES_PER_PC) {
                state.epoch = freshEpoch();
                state.nonces.clear();
                return new Reply(401, new byte[0], null);
            }
            state.nonces.add(nonceText);
            state.lastSigned = clock.getAsDouble();
        }

        Reply reply;
        try {
            String route = modelRoute ? "model" : (String) LinkProto.parse_target(method, target).get(0);
            if (route.equals("hello")) {
                reply = new Reply(200, LinkProto.hello_body(label,
                                computers.computeIfAbsent(computerId, ignored -> newComputer()).epoch,
                                String.valueOf(LinkProto.PROTO).equals(headers.get("X-Link-Proto"))
                                        ? LinkProto.PROTO : LinkProto.LEGACY_PROTO), null);
            } else if (route.equals("model")) {
                reply = error(404, "model");
            } else if (route.equals("enrol")) {
                // Play enrolment is the owner-approved play-pair-v1 exchange, not the legacy JSON POST.
                reply = error(400, "request");
            } else if (route.equals("text")) {
                // gpu_link.py _text charges four tokens per second before parsing a text post.
                if (!token(state.buckets, "text", 4)) reply = error(429, "rate");
                else {
                    LinkProto.parse_text(body);
                    reply = text == null ? error(404, "lease") : new Reply(DISPATCH, new byte[0], null);
                }
            } else if (route.equals("advertise") && text != null && work != null) {
                // gpu_link.py _advertise: four tokens per second.
                reply = token(state.buckets, "advertise", 4)
                        ? new Reply(DISPATCH, new byte[0], null) : error(429, "rate");
            } else if ((route.equals("work") || route.equals("lane_work")
                    || route.equals("status") || route.equals("lane_status"))
                    && (route.equals("work") || route.equals("lane_work") ? work != null : text != null)) {
                reply = new Reply(DISPATCH, new byte[0], null);
            } else {
                // Routes belonging to later pieces have the Python parse-target refusal shape.
                reply = error(400, "request");
            }
        } catch (LinkProto.ProtoError invalid) {
            reply = error(invalid.code.equals("too_long") ? 413 : 400, invalid.code);
        }
        if (reply.status == DISPATCH) return reply;
        return publicRoute ? reply : new Reply(reply.status, reply.body,
                LinkProto.reply_mac(key, nonce, reply.status, "", reply.body));
    }
}
