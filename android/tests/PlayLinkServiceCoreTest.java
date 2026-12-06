// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

final class PlayLinkServiceCoreTest {
    private static final byte[] EMPTY = new byte[0];
    private static final byte[] KEY = new byte[32];
    private static final byte[] OTHER = new byte[32];
    private static final String MODEL = "/v1/models/" + "a".repeat(64);
    private static final byte[] POST = "{\"offset\":0,\"text\":\"ok\",\"done\":true,\"finish\":\"stop\"}"
            .getBytes(StandardCharsets.UTF_8);
    private static double now;
    private static int random;
    private static PlayLinkServiceCore core;

    public static void main(String[] args) throws Exception {
        Arrays.fill(KEY, (byte) 1);
        Arrays.fill(OTHER, (byte) 2);
        core = new PlayLinkServiceCore(id -> id.equals(LinkProto.pc_id(KEY)) ? KEY
                : id.equals(LinkProto.pc_id(OTHER)) ? OTHER : null, () -> now,
                length -> { byte[] value = new byte[length]; Arrays.fill(value, (byte) ++random); return value; },
                "OPOS phone");
        goodAndBad();
        replayAndRotation();
        rateAndHistory();
        refusals();
        forgetAndReplay();
        forgetDuringFirstLookup();
        helloAndFraming();
        linkedRoutes();
        overlappingDeliveries(true);
        overlappingDeliveries(false);
        System.out.println("PlayLinkServiceCoreTest: OK");
    }

    private static void check(boolean truth) { if (!truth) throw new AssertionError(); }

    private static void linkedRoutes() throws Exception {
        int[] next = {0};
        AnswerStore store = new AnswerStore(record -> {}, () -> 1000L,
                () -> String.format("%012x", ++next[0]));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next[0]));
        AnswerHost host = new AnswerHost(() -> store, lanes);
        String a = LinkProto.pc_id(KEY);
        String b = LinkProto.pc_id(OTHER);
        java.util.Map<String, String> owners = new HashMap<>();
        PlayLinkWork.Source source = new PlayLinkWork.Source() {
            public boolean known(String id) { return id.equals(a) || id.equals(b); }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                AnswerStore.Answer answer = answers.current(pane);
                return answer != null && id.equals(owners.get(answer.id)) ? answer : null;
            }
        };
        PlayLinkWork work = new PlayLinkWork(host, source, lanes, () -> now);
        PlayLinkText text = new PlayLinkText(host, lanes, () -> now);
        java.util.Map<String, byte[]> saved = new HashMap<>();
        saved.put(a, KEY);
        saved.put(b, OTHER);
        PlayLinkServiceCore wired = new PlayLinkServiceCore(saved::get,
                () -> now, length -> new byte[length], "OPOS phone", work, text, null);
        AnswerStore.Answer answer = store.ask("gpu", "Question", "Model", null);
        owners.put(answer.id, a);
        String route = "/v1/work?wait=0";
        Map<String, String> ha = signedHeaders(wired, KEY, 8001, "GET", route, EMPTY);
        PlayLinkServiceCore.Reply offered = wired.handle("GET", route, ha, EMPTY);
        check(offered.status == 200);
        signed(offered, KEY, ha);
        String lease = lanes.lease(a, "gpu").id;
        String postRoute = "/v1/runs/" + lease + "/text";
        Map<String, String> hb = signedHeaders(wired, OTHER, 8002, "POST", postRoute, POST);
        check(wired.handle("POST", postRoute, hb, POST).status == 404);
        byte[] statusBody = ("{\"state\":\"busy\",\"lease\":\"" + lease
                + "\",\"copied\":null,\"total\":null,\"gpu\":null,\"tokens\":null,\"tps\":null,\"error\":null}")
                .getBytes(StandardCharsets.UTF_8);
        String statusRoute = "/v1/status";
        Map<String, String> bs = signedHeaders(wired, OTHER, 8004, "POST", statusRoute, statusBody);
        check(wired.handle("POST", statusRoute, bs, statusBody).status == 404);
        Map<String, String> as = signedHeaders(wired, KEY, 8005, "POST", statusRoute, statusBody);
        check(wired.handle("POST", statusRoute, as, statusBody).status == 200);
        byte[] lead = new String(statusBody, StandardCharsets.UTF_8).replace("\"error\":null}",
                "\"error\":null,\"lead_label\":\"Lead\"}").getBytes(StandardCharsets.UTF_8);
        Map<String, String> legacy = signedHeaders(wired, KEY, 8006, "POST", statusRoute, statusBody);
        PlayLinkServiceCore.Reply legacyReply = wired.handle("POST", statusRoute, legacy, statusBody);
        check(legacyReply.status == 200);
        check(Arrays.equals(legacyReply.body, LinkProto.status_reply(null, LinkProto.LEGACY_PROTO)));
        Map<String, String> legacyLead = signedHeaders(wired, KEY, 8007, "POST", statusRoute, lead);
        check(wired.handle("POST", statusRoute, legacyLead, lead).status == 400);
        String laneStatus = "/v1/lanes/g1/status";
        Map<String, String> laneLead = signedHeaders(wired, KEY, 8008, "POST", laneStatus, lead);
        laneLead.put("X-Link-Proto", String.valueOf(LinkProto.PROTO));
        check(wired.handle("POST", laneStatus, laneLead, lead).status == 400);
        Map<String, String> ht = signedHeaders(wired, KEY, 8003, "POST", postRoute, POST);
        check(wired.handle("POST", postRoute, ht, POST).status == 200);
        byte[] bEpoch = wired.epoch(b);
        byte[] oldEpoch = wired.epoch(a);
        saved.remove(a);
        wired.forget(a);
        check(Arrays.equals(bEpoch, wired.epoch(b)));
        Map<String, String> afterForget = headers(KEY, oldEpoch, 8009, "GET", route, EMPTY, null);
        check(unauthorized(wired.handle("GET", route, afterForget, EMPTY)));
        Map<String, String> kept = signedHeaders(wired, OTHER, 8010, "GET", route, EMPTY);
        check(wired.handle("GET", route, kept, EMPTY).status == 204);
    }

    private static void overlappingDeliveries(boolean replace) throws Exception {
        var preparing = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var lookups = new java.util.concurrent.atomic.AtomicInteger();
        var ids = new java.util.concurrent.atomic.AtomicInteger();
        String a = LinkProto.pc_id(KEY);
        String b = LinkProto.pc_id(OTHER);
        Map<String, byte[]> keys = new java.util.concurrent.ConcurrentHashMap<>();
        keys.put(a, KEY);
        keys.put(b, OTHER);
        AnswerStore store = new AnswerStore(record -> {}, () -> 0, () -> String.format("%012x", ids.incrementAndGet()));
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ids.incrementAndGet()));
        AnswerHost host = new AnswerHost(() -> store, lanes);
        PlayLinkWork work = new PlayLinkWork(host, new PlayLinkWork.Source() {
            public boolean known(String id) { return keys.containsKey(id); }
            public String model(String id, String pane) { return "0".repeat(64); }
            public AnswerStore.Answer current(String id, String pane, AnswerStore answers) {
                return b.equals(id) ? answers.current(pane) : null;
            }
        }, lanes, () -> now);
        PlayLinkServiceCore service = new PlayLinkServiceCore(new PlayLinkServiceCore.Keys() {
            public byte[] find(String id) { return keys.get(id); }
            public String label(String id) {
                if (lookups.getAndIncrement() == 0) {
                    preparing.countDown();
                    await(release);
                }
                return "Computer";
            }
        }, () -> now, length -> new byte[length], "OPOS phone", work, new PlayLinkText(host, lanes, () -> now), null);
        store.ask("gpu", "Question", "Model", null);
        String route = "/v1/work?wait=0";
        var pending = new java.util.concurrent.FutureTask<>(() -> service.handle("GET", route,
                signedHeaders(service, OTHER, 1, "GET", route, EMPTY), EMPTY));
        Thread request = new Thread(pending);
        request.start();
        try {
            await(preparing);
            String superseded = lanes.lease(b, "gpu").id;
            keys.remove(a);
            service.forget(a);
            PlayLinkServiceCore.Reply newer;
            if (replace) {
                Map<String, String> headers = signedHeaders(service, OTHER, 2, "GET", route, EMPTY);
                newer = service.handle("GET", route, headers, EMPTY);
                check(newer.status == 200);
                signed(newer, OTHER, headers);
            } else {
                release.countDown();
                newer = pending.get(5, java.util.concurrent.TimeUnit.SECONDS);
                check(newer.status == 200 && newer.mac != null);
            }
            String lease = (String) LinkProto.loads(newer.body, LinkProto.WORK_REPLY_LIMIT).get("lease");
            check(superseded.equals(lease) != replace && lease.equals(lanes.lease(b, "gpu").id));
            if (replace) {
                release.countDown();
                PlayLinkServiceCore.Reply stale = pending.get(5, java.util.concurrent.TimeUnit.SECONDS);
                check(stale.status == 404 && stale.mac != null);
                String old = "/v1/runs/" + superseded + "/text";
                check(service.handle("POST", old, signedHeaders(service, OTHER, 3, "POST", old, POST),
                        POST).status == 404);
            }
            String postRoute = "/v1/runs/" + lease + "/text";
            check(service.handle("POST", postRoute, signedHeaders(service, OTHER, 4, "POST", postRoute, POST),
                    POST).status == 200);
        } finally {
            release.countDown();
            request.join(5000);
        }
    }

    private static void await(java.util.concurrent.CountDownLatch latch) {
        try {
            check(latch.await(5, java.util.concurrent.TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    private static Map<String, String> signedHeaders(PlayLinkServiceCore target, byte[] key, int number,
                                                      String method, String route, byte[] body) {
        return headers(key, target.epoch(LinkProto.pc_id(key)), number, method, route, body, null);
    }

    private static String hex(byte[] value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    private static Map<String, String> headers(byte[] key, int number, String method, String target,
                                                byte[] body, String range) {
        return headers(key, core.epoch(LinkProto.pc_id(key)), number, method, target, body, range);
    }

    private static Map<String, String> headers(byte[] key, byte[] epoch, int number, String method,
                                                String target, byte[] body, String range) {
        byte[] nonce = new byte[12];
        nonce[0] = (byte) (number >>> 24);
        nonce[1] = (byte) (number >>> 16);
        nonce[2] = (byte) (number >>> 8);
        nonce[3] = (byte) number;
        Map<String, String> h = new HashMap<>();
        h.put("X-Link-Pc", LinkProto.pc_id(key));
        h.put("X-Link-Nonce", hex(nonce));
        h.put("X-Link-Mac", LinkProto.request_mac(key, epoch, method, target,
                range == null ? "" : range, nonce, body));
        if (range != null) h.put("Range", range);
        if (method.equals("POST")) h.put("Content-Length", Integer.toString(body.length));
        return h;
    }

    private static void signed(PlayLinkServiceCore.Reply reply, byte[] key, Map<String, String> headers) {
        check(reply.mac != null);
        check(LinkProto.same_mac(reply.mac, LinkProto.reply_mac(key,
                LinkProto.unhex(headers.get("X-Link-Nonce"), 12), reply.status, "", reply.body)));
    }

    private static void goodAndBad() {
        Map<String, String> h = headers(KEY, 1, "GET", MODEL, EMPTY, null);
        PlayLinkServiceCore.Reply result = core.handle("GET", MODEL, h, EMPTY);
        check(result.status == 404);
        signed(result, KEY, h);
        h = headers(KEY, 2, "GET", MODEL, EMPTY, null);
        h.put("X-Link-Mac", "0".repeat(64));
        check(core.handle("GET", MODEL, h, EMPTY).status == 401);
        h.put("X-Link-Pc", "0".repeat(16));
        check(core.handle("GET", MODEL, h, EMPTY).status == 401);
        check(core.handle("GET", MODEL, Map.of(), EMPTY).status == 401);
    }

    private static void replayAndRotation() {
        Map<String, String> other = headers(OTHER, 3, "GET", MODEL, EMPTY, null);
        check(core.handle("GET", MODEL, other, EMPTY).status == 404);
        check(core.handle("GET", MODEL, other, EMPTY).status == 401);
        Map<String, String> first = headers(KEY, 3, "GET", MODEL, EMPTY, null);
        check(core.handle("GET", MODEL, first, EMPTY).status == 404);
        check(core.handle("GET", MODEL, first, EMPTY).status == 401);
        for (int i = 4; i <= LinkProto.NONCES_PER_PC + 1; i++)
            check(core.handle("GET", MODEL, headers(KEY, i, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
        byte[] old = core.epoch(LinkProto.pc_id(KEY));
        byte[] otherEpoch = core.epoch(LinkProto.pc_id(OTHER));
        Map<String, String> oldRequest = headers(KEY, 4098, "GET", MODEL, EMPTY, null);
        check(unauthorized(core.handle("GET", MODEL, oldRequest, EMPTY)));
        check(!Arrays.equals(old, core.epoch(LinkProto.pc_id(KEY))));
        check(Arrays.equals(otherEpoch, core.epoch(LinkProto.pc_id(OTHER))));
        check(unauthorized(core.handle("GET", MODEL, oldRequest, EMPTY)));
        check(unauthorized(core.handle("GET", MODEL, other, EMPTY)));
        check(core.handle("GET", MODEL, headers(KEY, 4099, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
        check(core.handle("GET", MODEL, headers(OTHER, 4, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
    }

    private static void rateAndHistory() {
        String route = "/v1/runs/" + "a".repeat(32) + "/text";
        for (int i = 1; i <= 4; i++)
            check(core.handle("POST", route, headers(KEY, 5000 + i, "POST", route, POST, null), POST).status == 404);
        check(core.handle("POST", route, headers(KEY, 5005, "POST", route, EMPTY, null), EMPTY).status == 429);
        check(core.handle("POST", route, headers(OTHER, 5005, "POST", route, POST, null), POST).status == 404);
        now = 1;
        check(core.handle("POST", route, headers(KEY, 5006, "POST", route, POST, null), POST).status == 404);
        for (int i = 0; i <= 64; i++) core.remember(LinkProto.pc_id(KEY), "lease" + i, POST, i);
        check(core.replay(LinkProto.pc_id(KEY), "lease0", POST) == null);
        check(core.replay(LinkProto.pc_id(KEY), "lease64", POST) != null);
        check(Arrays.equals(core.replay(LinkProto.pc_id(KEY), "lease64", POST), LinkProto.text_reply(64)));
        for (String changed : new String[] {
                "{\"offset\":1,\"text\":\"ok\",\"done\":true,\"finish\":\"stop\"}",
                "{\"offset\":0,\"text\":\"no\",\"done\":true,\"finish\":\"stop\"}",
                "{\"offset\":0,\"text\":\"ok\",\"done\":false,\"finish\":null}",
                "{\"offset\":0,\"text\":\"ok\",\"done\":true,\"finish\":\"length\"}"
        }) {
            byte[] body = changed.getBytes(StandardCharsets.UTF_8);
            check(LinkProto.parse_text(body) != null);
            check(core.replay(LinkProto.pc_id(KEY), "lease64", body) == null);
        }
        byte[] equivalent = "{\"done\":true,\"finish\":\"stop\",\"text\":\"ok\",\"offset\":0}"
                .getBytes(StandardCharsets.UTF_8);
        check(Arrays.equals(core.replay(LinkProto.pc_id(KEY), "lease64", equivalent), LinkProto.text_reply(64)));
        check(core.replay(LinkProto.pc_id(KEY), "lease64", EMPTY) == null);
        check(core.replay(LinkProto.pc_id(OTHER), "lease64", POST) == null);
    }

    private static void refusals() {
        for (String target : new String[] {MODEL, "/v1/models"}) {
            for (String range : new String[] {null, "bytes=0-1"}) {
                Map<String, String> modelHeaders = headers(KEY, 6100 + target.length() + (range == null ? 0 : 1),
                        "GET", target, EMPTY, range);
                if (range != null) modelHeaders.put("range", modelHeaders.remove("Range"));
                PlayLinkServiceCore.Reply modelReply = core.handle("GET", target, modelHeaders, EMPTY);
                check(modelReply.status == 404 && Arrays.equals(modelReply.body, LinkProto.error_reply("model")));
                signed(modelReply, KEY, modelHeaders);
            }
        }
        Map<String, String> h = headers(KEY, 6000, "GET", MODEL, EMPTY, "bytes=0-1");
        PlayLinkServiceCore.Reply result = core.handle("GET", MODEL, h, EMPTY);
        check(result.status == 404 && new String(result.body, StandardCharsets.UTF_8).contains("model"));
        signed(result, KEY, h);
        check(core.handle("GET", "/v1/hello", Map.of("Range", "bytes=0-1"), EMPTY).status == 400);
        byte[] legacy = "{\"pc_label\":\"Office computer\",\"key\":\"".concat("0".repeat(64))
                .concat("\"}").getBytes(StandardCharsets.UTF_8);
        check(core.handle("POST", "/v1/enrol", Map.of(), legacy).status == 400);
        check(core.handle("POST", "/v1/enrol", Map.of(), new byte[1025]).status == 413);
        check(core.handle("GET", MODEL, headers(KEY, 6001, "GET", MODEL, EMPTY, null), null).status == 401);
        Map<String, String> framed = headers(KEY, 6200, "GET", MODEL, EMPTY, null);
        framed.put("transfer-encoding", "chunked");
        check(unauthorized(core.handle("GET", MODEL, framed, EMPTY)));
        Map<String, String> noLength = headers(KEY, 6201, "POST", "/v1/status", EMPTY, null);
        noLength.remove("Content-Length");
        check(unauthorized(core.handle("POST", "/v1/status", noLength, EMPTY)));
        Map<String, String> wrongRange = headers(KEY, 6202, "GET", "/v1/app-control", EMPTY, "bytes=0-1");
        check(unauthorized(core.handle("GET", "/v1/app-control", wrongRange, EMPTY)));
        Map<String, String> app = headers(KEY, 6203, "GET", "/v1/app-control", EMPTY, null);
        PlayLinkServiceCore.Reply appReply = core.handle("GET", "/v1/app-control", app, EMPTY);
        check(appReply.status == 400);
        signed(appReply, KEY, app);
    }

    private static boolean unauthorized(PlayLinkServiceCore.Reply reply) {
        return reply.status == 401 && reply.mac == null && reply.body.length == 0;
    }

    private static void forgetAndReplay() {
        String id = LinkProto.pc_id(KEY);
        core.remember(id, "forgotten", POST, 1);
        core.remember(LinkProto.pc_id(OTHER), "kept", POST, 1);
        Map<String, String> old = headers(KEY, 6300, "GET", MODEL, EMPTY, null);
        core.forget(id);
        check(core.replay(id, "forgotten", POST) == null);
        check(core.replay(LinkProto.pc_id(OTHER), "kept", POST) != null);
        check(unauthorized(core.handle("GET", MODEL, old, EMPTY)));
        check(core.handle("GET", MODEL, headers(KEY, 6300, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
    }

    private static void forgetDuringFirstLookup() {
        PlayLinkServiceCore[] holder = new PlayLinkServiceCore[1];
        boolean[] armed = {false};
        boolean[] revoked = {false};
        holder[0] = new PlayLinkServiceCore(id -> {
            if (armed[0] && !revoked[0]) {
                revoked[0] = true;
                holder[0].forget(id);
                return KEY; // The lookup started before the saved record was removed.
            }
            return KEY;
        }, () -> 0, length -> {
            byte[] bytes = new byte[length];
            java.util.Arrays.fill(bytes, (byte) 7);
            return bytes;
        }, "OPOS phone");
        byte[] epoch = holder[0].epoch(LinkProto.pc_id(KEY));
        Map<String, String> request = headers(KEY, epoch, 1, "GET", MODEL, EMPTY, null);
        PlayLinkServiceCore.Reply before = holder[0].handle("GET", MODEL, request, EMPTY);
        check(before.status != 401 && before.mac != null);
        request = headers(KEY, epoch, 2, "GET", MODEL, EMPTY, null);
        armed[0] = true;
        check(unauthorized(holder[0].handle("GET", MODEL, request, EMPTY)));
        check(revoked[0]);
    }

    private static void helloAndFraming() {
        PlayLinkServiceCore local = new PlayLinkServiceCore(id -> OTHER, () -> 0,
                length -> new byte[length], "OPOS phone");
        Map<String, String> mismatch = headers(OTHER, local.epoch(LinkProto.pc_id(OTHER)), 6400, "GET", MODEL, EMPTY, null);
        mismatch.put("X-Link-Pc", LinkProto.pc_id(KEY));
        check(unauthorized(local.handle("GET", MODEL, mismatch, EMPTY)));
        Map<String, String> nullName = new HashMap<>();
        nullName.put(null, "value");
        check(unauthorized(local.handle("GET", MODEL, nullName, EMPTY)));
        for (int i = 0; i < 10; i++) {
            PlayLinkServiceCore.Reply hello = local.handle("GET", "/v1/hello",
                    Map.of("X-Link-Proto", String.valueOf(LinkProto.PROTO),
                            "X-Link-Pc", LinkProto.pc_id(OTHER)), EMPTY);
            check(hello.status == 200 && hello.mac == null);
            check(Arrays.equals(hello.body, LinkProto.hello_body("OPOS phone", local.epoch(LinkProto.pc_id(OTHER)), LinkProto.PROTO)));
        }
        check(local.handle("GET", "/v1/hello", Map.of(), EMPTY).status == 401);
        Map<String, String> lower = headers(KEY, 6401, "POST", "/v1/status", EMPTY, null);
        lower.put("content-length", lower.remove("Content-Length"));
        check(core.handle("POST", "/v1/status", lower, EMPTY).status == 400);
        byte[] tooLarge = new byte[LinkProto.STATUS_BODY_LIMIT + 1];
        check(unauthorized(core.handle("POST", "/v1/status",
                headers(KEY, 6402, "POST", "/v1/status", tooLarge, null), tooLarge)));
    }
}
