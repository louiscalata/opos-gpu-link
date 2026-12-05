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
    private static String noMetrics(String lease, String extra) {
        return "{\"state\":\"busy\",\"lease\":\"" + lease
                + "\",\"copied\":null,\"total\":null,\"gpu\":null,\"tokens\":null,\"tps\":null,\"error\":null" + extra + "}";
    }

    public static void main(String[] args) throws Exception {
        final boolean[] fault = {false};
        AnswerStore.Sink sink = record -> { if (fault[0]) { fault[0] = false; throw new IOException("write"); } };
        final int[] ids = {0};
        AnswerStore store = new AnswerStore(sink, () -> 1000L, () -> String.format("%012x", ++ids[0]));
        AnswerHost host = new AnswerHost(() -> store);
        final int[] leaseIds = {0};
        LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++leaseIds[0]));
        LinkLanes scoped = new LinkLanes(() -> String.format("%032x", ++leaseIds[0]));
        PlayLinkText separate = new PlayLinkText(host, scoped, () -> 1.0);
        String firstScoped = scoped.offer("computer-a", "gpu", "missing-a").id;
        String secondScoped = scoped.offer("computer-b", "gpu", "missing-b").id;
        eq(true, separate.bind("computer-a", "gpu", firstScoped, "Model A", "Computer A"));
        eq(true, separate.bind("computer-b", "gpu", secondScoped, "Model B", "Computer B"));
        separate.forget("computer-a");
        eq(true, scoped.lease("computer-a", "gpu") == null);
        eq(secondScoped, scoped.lease("computer-b", "gpu").id);
        final double[] now = {1.0};
        PlayLinkText route = new PlayLinkText(host, lanes, () -> now[0]);
        AnswerStore.Answer answer = store.ask("gpu", "Question", "Model", null);
        store.begin(answer.id, null);
        String id = lanes.offer("gpu", answer.id).id;
        route.bind("computer-a", "gpu", id, "Model", "Computer A");
        eq(false, route.bind("computer-b", "gpu", id, "Other", "Computer B"));
        eq(false, route.bind("computer-b", "gpu", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "Other", "Computer B"));
        eq(404, route.text("computer-b", id, raw(post(0, "A", false))).status());
        eq(404, route.text("computer-a", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", raw(post(0, "A", false))).status());
        eq(404, route.status("computer-a", "g1", raw(status(id, "busy", null, "")), 2).status());
        eq(400, route.text("computer-a", id, raw("{}" )).status());
        eq(413, route.text("computer-a", id, new byte[LinkProto.TEXT_BODY_LIMIT + 1]).status());
        fault[0] = true;
        eq(500, route.text("computer-a", id, raw(post(0, "A", true))).status());
        eq(id, lanes.lease("gpu").id);
        eq(200, route.text("computer-a", id, raw(post(0, "A", false))).status());
        PlayLinkText.Result empty = route.text("computer-a", id, raw(post(1, "", false)));
        eq(400, empty.status());
        eq("text", empty.error());
        eq(409, route.text("computer-a", id, raw(post(3, "X", false))).status());
        eq("{\"stored\":1}", body(route.text("computer-a", id, raw(post(3, "X", false)))));
        eq(200, route.status("computer-a", "gpu", raw(status(id, "busy", null, ",\"lead_label\":\"Lead\"")), 2).status());
        eq("Lead", route.leadLabel("computer-a"));
        eq(4L, store.get(answer.id).tokens);
        eq(2L, store.get(answer.id).tps);
        eq("Computer A", store.get(answer.id).where);
        eq(200, route.status("computer-a", "gpu", raw(status(id, "busy", null, "")), 2).status());
        eq("Lead", route.leadLabel("computer-a"));
        eq(200, route.status("computer-a", "gpu", raw(status(id, "busy", null, "")), 1).status());
        eq(null == route.leadLabel("computer-a"), true);
        eq(200, route.text("computer-a", id, raw(post(1, "B", true))).status());
        eq(404, route.text("computer-b", id, raw(post(1, "B", true))).status());
        eq(200, route.text("computer-a", id, raw(post(1, "B", true))).status());
        eq(404, route.text("computer-a", id, raw(post(1, "C", true))).status());
        eq("done", store.get(answer.id).state);
        AnswerStore.Answer second = store.ask("gpu", "Again", "Model", null);
        store.begin(second.id, null);
        String next = lanes.offer("gpu", second.id).id;
        route.bind("computer-a", "gpu", next, "Model", "Computer A");
        eq(200, route.status("computer-a", "gpu", raw(status(next, "error", "failed", "")), 2).status());
        eq("failed", store.get(second.id).state);
        eq(4L, store.get(second.id).tokens);
        eq(404, route.text("computer-a", next, raw(post(0, "late", false))).status());
        eq(404, route.status("computer-a", "gpu", raw(status(next, "idle", null, "")), 2).status());
        AnswerStore.Answer third = store.ask("gpu", "Third", "Model", null);
        store.begin(third.id, null);
        String cancelId = lanes.offer("gpu", third.id).id;
        route.bind("computer-a", "gpu", cancelId, "Model", "Computer A");
        route.cancelled("computer-a", "gpu", cancelId);
        store.cancel(third.id);
        eq(200, route.status("computer-a", "gpu", raw(status(cancelId, "idle", null, "")), 2).status());
        eq(new String(LinkProto.status_reply(java.util.HexFormat.of().parseHex(cancelId), 2), StandardCharsets.UTF_8),
                body(route.status("computer-a", "gpu", raw(status(cancelId, "idle", null, "")), 2)));
        eq(404, route.status("computer-b", "gpu", raw(status(cancelId, "idle", null, "")), 2).status());
        eq(404, route.text("computer-a", cancelId, raw(post(0, "late", false))).status());

        AnswerStore.Answer fourth = store.ask("gpu", "Fourth", "Model", null);
        store.begin(fourth.id, null);
        String live = lanes.offer("gpu", fourth.id).id;
        eq(true, route.bind("computer-a", "gpu", live, "Model", "Computer A"));
        eq(200, route.status("computer-a", "gpu", raw(noMetrics(live, ",\"lead_label\":\"New model\"")), 2).status());
        eq("New model", store.get(fourth.id).model);
        now[0] = 2.0;
        eq(200, route.status("computer-a", "gpu", raw(status(live, "busy", null, ",\"lead_label\":\"Mid\"")), 2).status());
        now[0] = 2.1;
        eq(200, route.status("computer-a", "gpu", raw(status(live, "busy", null, ",\"lead_label\":\"Held\"")), 2).status());
        eq("Mid", store.get(fourth.id).model);
        now[0] = 3.0;
        eq(200, route.status("computer-a", "gpu", raw(status(live, "busy", null, ",\"lead_label\":\"Later\"")), 2).status());
        eq("Later", store.get(fourth.id).model);
        long laterRev = store.get(fourth.id).rev;
        now[0] = 4.2;
        eq(200, route.status("computer-a", "gpu", raw(status(live, "busy", null, ",\"lead_label\":\"Later\"")), 2).status());
        eq(laterRev, store.get(fourth.id).rev);
        now[0] = 4.5;
        eq(200, route.status("computer-a", "gpu", raw(status(live, "busy", null, ",\"lead_label\":\"After unchanged\"")), 2).status());
        eq("After unchanged", store.get(fourth.id).model);
        eq(200, route.status("computer-a", "gpu", raw(noMetrics(live, "")), 2).status());
        eq("After unchanged", route.leadLabel("computer-a"));
        eq("{\"cancel\":null,\"proto\":2}", body(route.status("computer-a", "gpu", raw(noMetrics(live, "")), 2)));
        eq(400, route.status("computer-a", "gpu", raw(status(live, "busy", null, "")
                .replace("\"tokens\":4", "\"tokens\":9223372036854775808")), 2).status());
        lanes.drop("gpu", live);
        eq(404, route.status("computer-a", "gpu", raw(noMetrics(live, "")), 2).status());
        eq(4.5, route.lastStatus("computer-a", "gpu"));
        lanes.stop();
        eq(500, route.status("computer-a", "gpu", raw(noMetrics(live, "")), 2).status());
        lanes.resume(true);
        eq(404, route.status("computer-a", "gpu", raw(noMetrics(live, "")), 2).status());
        store.cancel(fourth.id);

        AnswerStore.Answer ended = store.ask("gpu", "Ended", "Model", null);
        store.begin(ended.id, null);
        String endedLease = lanes.offer("gpu", ended.id).id;
        route.bind("computer-a", "gpu", endedLease, "Model", "Computer A");
        store.cancel(ended.id);
        eq(404, route.text("computer-a", endedLease, raw(post(0, "A", false))).status());
        eq(404, route.status("computer-a", "gpu", raw(status(endedLease, "error", "failed", "")), 2).status());
        lanes.drop("gpu", endedLease);

        AnswerStore.Answer retry = store.ask("gpu", "Retry note", "Model", null);
        store.begin(retry.id, null);
        String retryLease = lanes.offer("gpu", retry.id).id;
        route.bind("computer-a", "gpu", retryLease, "Model", "Computer A");
        fault[0] = true;
        eq(200, route.status("computer-a", "gpu", raw(status(retryLease, "busy", null,
                ",\"lead_label\":\"Retried model\"")), 2).status());
        eq("Model", store.get(retry.id).model);
        eq(200, route.text("computer-a", retryLease, raw(post(0, "A", true))).status());
        eq("Retried model", store.get(retry.id).model);
        eq(4L, store.get(retry.id).tokens);

        AnswerStore.Answer tooLong = store.ask("gpu", "Length", "Model", null);
        store.begin(tooLong.id, null);
        String longLease = lanes.offer("gpu", tooLong.id).id;
        route.bind("computer-a", "gpu", longLease, "Model", "Computer A");
        String chunk = "x".repeat(AnswerText.MAX_ANSWER_BYTES / 2);
        eq(200, route.text("computer-a", longLease, raw(post(0, chunk, false))).status());
        eq(200, route.text("computer-a", longLease, raw(post(chunk.length(), chunk, false))).status());
        PlayLinkText.Result overflow = route.text("computer-a", longLease, raw(post(chunk.length() * 2L, "x", false)));
        eq(413, overflow.status());
        eq("{\"stored\":" + AnswerText.MAX_ANSWER_BYTES + "}", body(overflow));
        route.forget("computer-a");
        eq("cancelled", store.get(tooLong.id).state);

        AnswerStore.Answer stale = store.ask("gpu", "Stale", "Model", null);
        store.begin(stale.id, null);
        String staleLease = lanes.offer("gpu", stale.id).id;
        route.bind("computer-a", "gpu", staleLease, "Model", "Computer A");
        fault[0] = true;
        eq(200, route.status("computer-a", "gpu", raw(status(staleLease, "busy", null,
                ",\"lead_label\":\"Stale label\"")), 2).status());
        lanes.drop("gpu", staleLease);
        store.cancel(stale.id);
        String staleModel = store.get(stale.id).model;
        long staleRevision = store.get(stale.id).rev;
        AnswerStore.Answer replacement = store.ask("gpu", "Replacement", "Model", null);
        store.begin(replacement.id, null);
        String replacementLease = lanes.offer("gpu", replacement.id).id;
        route.bind("computer-a", "gpu", replacementLease, "Model", "Computer A");
        eq(200, route.text("computer-a", replacementLease, raw(post(0, "A", false))).status());
        eq("Model", store.get(replacement.id).model);
        eq(staleModel, store.get(stale.id).model);
        eq(staleRevision, store.get(stale.id).rev);
        fault[0] = true;
        try { route.forget("computer-a"); throw new AssertionError("expected write failure"); }
        catch (IOException expected) { eq(replacementLease, lanes.lease("gpu").id); }
        route.forget("computer-a");
        eq("cancelled", store.get(replacement.id).state);

        AnswerStore.Answer failing = store.ask("gpu", "Failure", "Model", null);
        store.begin(failing.id, null);
        String failingLease = lanes.offer("gpu", failing.id).id;
        route.bind("computer-a", "gpu", failingLease, "Model", "Computer A");
        fault[0] = true;
        eq(500, route.status("computer-a", "gpu", raw(status(failingLease, "error", "failed", "")), 2).status());
        eq(failingLease, lanes.lease("gpu").id);
        eq(200, route.status("computer-a", "gpu", raw(status(failingLease, "error", "failed", "")), 2).status());

        String first = null;
        String secondLease = null;
        for (int n = 0; n < 65; n++) {
            AnswerStore.Answer item = store.ask("gpu", "History " + n, "Model", null);
            store.begin(item.id, null);
            String lease = lanes.offer("gpu", item.id).id;
            route.bind("computer-a", "gpu", lease, "Model", "Computer A");
            if (first == null) first = lease;
            else if (secondLease == null) secondLease = lease;
            eq(200, route.text("computer-a", lease, raw(post(0, "A", true))).status());
        }
        eq(404, route.text("computer-a", first, raw(post(0, "A", true))).status());
        eq(200, route.text("computer-a", secondLease, raw(post(0, "A", true))).status());
        AnswerStore.Answer other = store.ask("g1", "Other", "Model", null);
        store.begin(other.id, null);
        String otherLease = lanes.offer("g1", other.id).id;
        route.bind("computer-b", "g1", otherLease, "Model", "Computer B");
        eq(200, route.text("computer-b", otherLease, raw(post(0, "B", true))).status());
        AnswerStore.Answer active = store.ask("g1", "Active", "Model", null);
        store.begin(active.id, null);
        String activeLease = lanes.offer("g1", active.id).id;
        route.bind("computer-b", "g1", activeLease, "Model", "Computer B");
        route.forget("computer-a");
        eq(404, route.text("computer-a", secondLease, raw(post(0, "A", true))).status());
        eq(200, route.text("computer-b", otherLease, raw(post(0, "B", true))).status());
        eq(activeLease, lanes.lease("g1").id);
        route.forget("computer-b");
        eq("cancelled", store.get(active.id).state);
        AnswerStore.Answer paused = store.ask("gpu", "Paused", "Model", null);
        store.begin(paused.id, null);
        String pausedLease = lanes.offer("gpu", paused.id).id;
        route.bind("computer-a", "gpu", pausedLease, "Model", "Computer A");
        store.pause(paused.id);
        route.forget("computer-a");
        eq("cancelled", store.get(paused.id).state);
        AnswerStore.Answer recovering = store.ask("gpu", "Recover", "Model", null);
        store.begin(recovering.id, null);
        String recoveryLease = lanes.offer("gpu", recovering.id).id;
        route.bind("computer-a", "gpu", recoveryLease, "Model", "Computer A");
        lanes.stop();
        lanes.resume(true);
        eq(404, route.text("computer-a", recoveryLease, raw(post(0, "late", false))).status());
        eq(null == lanes.lease("gpu"), true);
        store.cancel(recovering.id);
        eq(null == route.lastStatus("computer-a", "gpu"), true);
        System.out.println("PlayLinkTextTest: OK");
    }
}
