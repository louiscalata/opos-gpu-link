// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.DoubleSupplier;
import java.util.function.IntFunction;

/** Signed request state for the Play link. The listener and route handlers are separate pieces. */
final class PlayLinkServiceCore {
    interface Keys { byte[] find(String computerId); }

    static final class Reply {
        final int status;
        final byte[] body;
        final String mac;

        Reply(int status, byte[] body, String mac) {
            this.status = status;
            this.body = body;
            this.mac = mac;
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
        final Set<String> nonces = new HashSet<>();
        final Map<String, Bucket> buckets = new HashMap<>();
        final LinkedHashMap<String, History> history = new LinkedHashMap<>();
    }

    private record History(Map<String, Object> post, int acked) {}

    private static final int HISTORY_LIMIT = 64; // gpu_link.py: HISTORY_LIMIT

    private final Keys keys;
    private final DoubleSupplier clock;
    private final IntFunction<byte[]> random;
    private final String label;
    private final Map<String, Computer> computers = new HashMap<>();
    private final Map<String, Bucket> publicBuckets = new HashMap<>();
    private byte[] epoch;
    private volatile long generation;

    PlayLinkServiceCore(Keys keys, DoubleSupplier clock, IntFunction<byte[]> random, String label) {
        if (!LinkProto.valid_label(label)) throw new IllegalArgumentException("label");
        this.keys = keys;
        this.clock = clock;
        this.random = random;
        this.label = label;
        epoch = freshEpoch();
    }

    synchronized byte[] epoch() { return epoch.clone(); }

    private byte[] freshEpoch() {
        byte[] value = random.apply(LinkProto.EPOCH_BYTES);
        if (value == null || value.length != LinkProto.EPOCH_BYTES) throw new IllegalStateException("epoch");
        return value.clone();
    }

    // Revoke the key in Keys before calling forget.
    synchronized void forget(String computerId) {
        generation++;
        if (computers.remove(computerId) == null) return;
        epoch = freshEpoch();
        for (Computer computer : computers.values()) computer.nonces.clear();
    }

    synchronized void remember(String computerId, String id, byte[] body, int acked) {
        Map<String, Object> post = LinkProto.parse_text(body);
        Computer state = computers.computeIfAbsent(computerId, ignored -> new Computer());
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
        long observedGeneration = generation;
        byte[] found = null;
        Map<String, String> names = null;
        if (headers != null) {
            names = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() == null) return new Reply(401, new byte[0], null);
                names.put(header.getKey(), header.getValue());
            }
        }
        if (method != null && target != null && headers != null && !unsigned(method, target)) {
            String id = names.get("X-Link-Pc");
            if (LinkProto.unhex(id, LinkProto.PC_ID_BYTES) != null) found = keys.find(id);
        }
        return handleLocked(method, target, names, body, found, observedGeneration);
    }

    private synchronized Reply handleLocked(String method, String target, Map<String, String> headers,
                                            byte[] body, byte[] found, long observedGeneration) {
        if (method == null || target == null || headers == null) return new Reply(401, new byte[0], null);
        if (observedGeneration != generation) return new Reply(401, new byte[0], null);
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
        if (!publicRoute) {
            nonce = LinkProto.unhex(headers.get("X-Link-Nonce"), LinkProto.NONCE_BYTES);
            if (LinkProto.unhex(computerId, LinkProto.PC_ID_BYTES) == null || nonce == null
                    || LinkProto.unhex(headers.get("X-Link-Mac"), 32) == null)
                return new Reply(401, new byte[0], null);
            key = found;
            if (key == null || key.length != LinkProto.KEY_BYTES || !LinkProto.pc_id(key).equals(computerId))
                return new Reply(401, new byte[0], null);
            String expected;
            try {
                expected = LinkProto.request_mac(key, epoch, method, target,
                        range == null ? "" : range, nonce, body);
            } catch (LinkProto.ProtoError invalid) {
                return new Reply(401, new byte[0], null);
            }
            if (!LinkProto.same_mac(headers.get("X-Link-Mac"), expected))
                return new Reply(401, new byte[0], null);
            state = computers.computeIfAbsent(computerId, ignored -> new Computer());
            String nonceText = headers.get("X-Link-Nonce");
            if (state.nonces.contains(nonceText)) return new Reply(401, new byte[0], null);
            if (state.nonces.size() >= LinkProto.NONCES_PER_PC) {
                epoch = freshEpoch();
                for (Computer computer : computers.values()) computer.nonces.clear();
                return new Reply(401, new byte[0], null);
            }
            state.nonces.add(nonceText);
        }

        Reply reply;
        try {
            String route = modelRoute ? "model" : (String) LinkProto.parse_target(method, target).get(0);
            if (route.equals("hello")) {
                // gpu_link.py _dispatch: ten hello tokens per second.
                reply = token(publicBuckets, "hello", 10)
                        ? new Reply(200, LinkProto.hello_body(label, epoch,
                                String.valueOf(LinkProto.PROTO).equals(headers.get("X-Link-Proto"))
                                        ? LinkProto.PROTO : LinkProto.LEGACY_PROTO), null)
                        : error(429, "rate");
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
                    reply = error(404, "lease");
                }
            } else {
                // Routes belonging to later pieces have the Python parse-target refusal shape.
                reply = error(400, "request");
            }
        } catch (LinkProto.ProtoError invalid) {
            reply = error(invalid.code.equals("too_long") ? 413 : 400, invalid.code);
        }
        return publicRoute ? reply : new Reply(reply.status, reply.body,
                LinkProto.reply_mac(key, nonce, reply.status, "", reply.body));
    }
}
