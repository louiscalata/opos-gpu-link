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
    private static double now;
    private static int random;
    private static PlayLinkServiceCore core;

    public static void main(String[] args) {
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
        System.out.println("PlayLinkServiceCoreTest: OK");
    }

    private static void check(boolean truth) { if (!truth) throw new AssertionError(); }

    private static String hex(byte[] value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    private static Map<String, String> headers(byte[] key, int number, String method, String target,
                                                byte[] body, String range) {
        byte[] nonce = new byte[12];
        nonce[0] = (byte) (number >>> 24);
        nonce[1] = (byte) (number >>> 16);
        nonce[2] = (byte) (number >>> 8);
        nonce[3] = (byte) number;
        Map<String, String> h = new HashMap<>();
        h.put("X-Link-Pc", LinkProto.pc_id(key));
        h.put("X-Link-Nonce", hex(nonce));
        h.put("X-Link-Mac", LinkProto.request_mac(key, core.epoch(), method, target,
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
        Map<String, String> first = headers(KEY, 3, "GET", MODEL, EMPTY, null);
        check(core.handle("GET", MODEL, first, EMPTY).status == 404);
        check(core.handle("GET", MODEL, first, EMPTY).status == 401);
        for (int i = 4; i <= LinkProto.NONCES_PER_PC + 1; i++)
            check(core.handle("GET", MODEL, headers(KEY, i, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
        byte[] old = core.epoch();
        check(core.handle("GET", MODEL, headers(KEY, 4098, "GET", MODEL, EMPTY, null), EMPTY).status == 401);
        check(!Arrays.equals(old, core.epoch()));
        check(core.handle("GET", MODEL, headers(KEY, 4099, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
        check(core.handle("GET", MODEL, headers(OTHER, 3, "GET", MODEL, EMPTY, null), EMPTY).status == 404);
    }

    private static void rateAndHistory() {
        String route = "/v1/runs/" + "a".repeat(32) + "/text";
        for (int i = 1; i <= 4; i++)
            check(core.handle("POST", route, headers(KEY, 5000 + i, "POST", route, EMPTY, null), EMPTY).status == 400);
        check(core.handle("POST", route, headers(KEY, 5005, "POST", route, EMPTY, null), EMPTY).status == 429);
        now = 1;
        check(core.handle("POST", route, headers(KEY, 5006, "POST", route, EMPTY, null), EMPTY).status == 400);
        PlayLinkServiceCore.Reply reply = new PlayLinkServiceCore.Reply(200, EMPTY, null);
        core.remember(LinkProto.pc_id(KEY), "lease", reply);
        check(core.replay(LinkProto.pc_id(KEY), "lease") == reply);
        check(core.replay(LinkProto.pc_id(OTHER), "lease") == null);
    }

    private static void refusals() {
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
    }
}
