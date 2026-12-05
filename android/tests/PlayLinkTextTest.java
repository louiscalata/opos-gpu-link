package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class PlayLinkTextTest {
    private static void eq(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static byte[] raw(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static String body(PlayLinkText.Result result) { return new String(result.body(), StandardCharsets.UTF_8); }
    private static String post(long offset, String text, boolean done) {
        return "{\"offset\":" + offset + ",\"text\":\"" + text + "\",\"done\":" + done
                + ",\"finish\":" + (done ? "\"stop\"" : "null") + "}";
    }
    private static String status(String lease, String state, String error, String extra) {
        return "{\"state\":\"" + state + "\",\"lease\":" + (lease == null ? "null" : "\"" + lease + "\"")
                + ",\"copied\":null,\"total\":null,\"gpu\":null,\"tokens\":4,\"tps\":2,\"error\":"
                + (error == null ? "null" : "\"" + error + "\"") + extra + "}";
    }

    public static void main(String[] args) throws Exception {
        final boolean[] fault = {false};
        AnswerStore.Sink sink = record -> { if (fault[0]) { fault[0] = false; throw new IOException("write"); } };
        final int[] ids = {0};
        AnswerStore store = new AnswerStore(sink, () -> 1000L, () -> String.format("%012x", ++ids[0]));
        AnswerHost host = new AnswerHost(() -> store);
        final int[] leaseIds = {0};
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++leaseIds[0]));
        PlayLinkText route = new PlayLinkText(host, lanes, () -> 1.0);
        AnswerStore.Answer answer = store.ask("gpu", "Question", "Model", null);
        store.begin(answer.id, null);
        String id = lanes.offer("gpu", answer.id).id;
        route.bind("computer-a", "gpu", "Model");
        eq(404, route.text("computer-b", id, raw(post(0, "A", false))).status());
        eq(404, route.text("computer-a", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", raw(post(0, "A", false))).status());
        eq(404, route.status("computer-a", "g1", raw(status(id, "busy", null, "")), 2).status());
        eq(400, route.text("computer-a", id, raw("{}" )).status());
        eq(413, route.text("computer-a", id, new byte[LinkProto.TEXT_BODY_LIMIT + 1]).status());
        fault[0] = true;
        eq(500, route.text("computer-a", id, raw(post(0, "A", true))).status());
        eq(id, lanes.lease("gpu").id);
        eq(200, route.text("computer-a", id, raw(post(0, "A", false))).status());
        eq(200, route.status("computer-a", "gpu", raw(status(id, "busy", null, ",\"lead_label\":\"Lead\"")), 2).status());
        eq("Lead", route.leadLabel("computer-a"));
        eq(4L, store.get(answer.id).tokens);
        eq(2L, store.get(answer.id).tps);
        eq(200, route.status("computer-a", "gpu", raw(status(id, "busy", null, "")), 2).status());
        eq("Lead", route.leadLabel("computer-a"));
        eq(200, route.status("computer-a", "gpu", raw(status(id, "busy", null, "")), 1).status());
        eq(null == route.leadLabel("computer-a"), true);
        eq(200, route.text("computer-a", id, raw(post(1, "B", true))).status());
        eq(200, route.text("computer-a", id, raw(post(1, "B", true))).status());
        eq(404, route.text("computer-a", id, raw(post(1, "C", true))).status());
        eq("done", store.get(answer.id).state);
        AnswerStore.Answer second = store.ask("gpu", "Again", "Model", null);
        store.begin(second.id, null);
        String next = lanes.offer("gpu", second.id).id;
        route.bind("computer-a", "gpu", "Model");
        eq(200, route.status("computer-a", "gpu", raw(status(next, "error", "failed", "")), 2).status());
        eq("failed", store.get(second.id).state);
        eq(404, route.text("computer-a", next, raw(post(0, "late", false))).status());
        AnswerStore.Answer third = store.ask("gpu", "Third", "Model", null);
        store.begin(third.id, null);
        String cancelId = lanes.offer("gpu", third.id).id;
        route.bind("computer-a", "gpu", "Model");
        route.cancelled("computer-a", "gpu", cancelId);
        eq(200, route.status("computer-a", "gpu", raw(status(cancelId, "idle", null, "")), 2).status());
        if (!body(route.status("computer-a", "gpu", raw(status(cancelId, "idle", null, "")), 2)).contains(cancelId))
            throw new AssertionError("cancel missing");
        eq(404, route.status("computer-b", "gpu", raw(status(cancelId, "idle", null, "")), 2).status());
        System.out.println("PlayLinkTextTest: OK");
    }
}
