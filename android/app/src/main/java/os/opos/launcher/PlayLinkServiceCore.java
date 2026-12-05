// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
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
        final LinkedHashMap<String, Reply> history = new LinkedHashMap<>();
    }

    private final Keys keys;
    private final DoubleSupplier clock;
    private final IntFunction<byte[]> random;
    private final String label;
    private final Map<String, Computer> computers = new HashMap<>();
    private final Map<String, Bucket> publicBuckets = new HashMap<>();
    private byte[] epoch;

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

    // gpu_link.py: HISTORY_LIMIT=64; gpu_link_proto.py: NONCES_PER_PC=4096.
    synchronized void remember(String computerId, String id, Reply reply) {
        Computer state = computers.computeIfAbsent(computerId, ignored -> new Computer());
        state.history.put(id, reply);
        while (state.history.size() > 64) state.history.remove(state.history.keySet().iterator().next());
    }

    synchronized Reply replay(String computerId, String id) {
        Computer state = computers.get(computerId);
        return state == null ? null : state.history.get(id);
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

    synchronized Reply handle(String method, String target, Map<String, String> headers, byte[] body) {
        if (method == null || target == null || headers == null) return new Reply(401, new byte[0], null);
        boolean publicRoute = unsigned(method, target);
        if (body == null) return publicRoute ? error(400, "request") : new Reply(401, new byte[0], null);
        if (body.length > bodyLimit(method, target))
            return publicRoute ? error(413, "too_long") : new Reply(401, new byte[0], null);
        String range = headers.get("Range");
        if (range != null && !(method.equals("GET") && target.matches("/v1/models/[0-9a-f]{64}")))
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
            key = keys.find(computerId);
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
            String route = (String) LinkProto.parse_target(method, target).get(0);
            if (route.equals("hello")) {
                // gpu_link.py _dispatch: ten hello tokens per second.
                reply = token(publicBuckets, "hello", 10)
                        ? new Reply(200, LinkProto.hello_body(label, epoch,
                                "2".equals(headers.get("X-Link-Proto")) ? 2 : 1), null)
                        : error(429, "rate");
            } else if (route.equals("model")) {
                reply = error(404, "model");
            } else if (route.equals("enrol")) {
                // Play enrolment is the owner-approved play-pair-v1 exchange, not the legacy JSON POST.
                reply = error(400, "request");
            } else if (route.equals("text")) {
                // gpu_link.py _text charges four tokens per second before parsing a text post.
                reply = token(state.buckets, "text", 4) ? error(400, "request") : error(429, "rate");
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
