// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.spec.SecretKeySpec;

final class PlayLinkRuntimeTest {
    private static final byte[] EMPTY = new byte[0];
    private static final String WORK = "/v1/lanes/g1/work?wait=0";
    private static final String LANE_STATUS = "/v1/lanes/g1/status";
    private static final String ADVERTISE = "/v1/advertise";
    private static final String STATUS = "/v1/status";
    private static final byte[] MODEL = utf8("{\"models\":[{\"id\":\"alpha\",\"label\":\"Alpha\","
            + "\"maker\":\"Maker\",\"gpu\":null}]}");
    private static final byte[] PARTIAL = utf8("{\"offset\":0,\"text\":\"partial\",\"done\":false,\"finish\":null}");
    private static final byte[] DONE = utf8("{\"offset\":0,\"text\":\"done\",\"done\":true,\"finish\":\"stop\"}");

    private static final class Phone {
        final Map<String, byte[]> saved = new LinkedHashMap<>();
        final AnswerStore store;
        final PlayLinkRuntime runtime;
        final PlayLink ui;
        double now = 1;
        boolean failRelease;
        int next;

        Phone(PairingFiles files) throws IOException {
            store = new AnswerStore(record -> {
                if (failRelease && "paused".equals(record.answer.state)
                        && "interrupted".equals(record.answer.error))
                    throw new IOException("write fault");
                saved.put(record.answer.id, AnswerRecordCodec.encode(record));
            }, () -> 1000, () -> String.format("%012x", ++next));
            LinkLanes lanes = new LinkLanes(() -> String.format("%032x", ++next));
            AnswerHost host = new AnswerHost(() -> store, lanes);
            SecureRandom random = new SecureRandom();
            runtime = new PlayLinkRuntime(files, host, lanes, () -> now, length -> {
                byte[] bytes = new byte[length];
                random.nextBytes(bytes);
                return bytes;
            }, "OPOS phone");
            ui = new PlayLink(host, "boot", "epoch");
            ui.attach(runtime);
        }
    }

    private static final class Companion {
        final byte[] key;
        final String id;
        byte[] epoch;
        int next;

        Companion(PairingState.Computer computer) {
            key = computer.key();
            id = computer.id();
        }

        void hello(Phone phone) {
            PlayLinkServiceCore.Reply reply = phone.runtime.core.handle("GET", "/v1/hello",
                    Map.of("X-Link-Pc", id, "X-Link-Proto", "2"), EMPTY);
            check(reply.status == 200 && reply.mac == null, "known hello");
            epoch = LinkProto.unhex(LinkProto.loads(reply.body, LinkProto.STATUS_BODY_LIMIT).get("epoch"),
                    LinkProto.EPOCH_BYTES);
            check(epoch != null, "hello epoch");
        }

        PlayLinkServiceCore.Reply send(Phone phone, String method, String path, byte[] body, int expected) {
            return send(phone, method, path, body, expected, ++next);
        }

        PlayLinkServiceCore.Reply send(Phone phone, String method, String path, byte[] body, int expected, int n) {
            String nonceText = String.format("%0" + (LinkProto.NONCE_BYTES * 2) + "x", n);
            byte[] nonce = LinkProto.unhex(nonceText, LinkProto.NONCE_BYTES);
            PlayLinkServiceCore.Reply reply = phone.runtime.core.handle(method, path,
                    Map.of("X-Link-Pc", id, "X-Link-Nonce", nonceText, "X-Link-Proto", "2",
                            "X-Link-Mac", LinkProto.request_mac(key, epoch, method, path, "", nonce, body),
                            "Content-Length", String.valueOf(body.length)), body);
            check(reply.status == expected, path + " expected " + expected + ", got " + reply.status);
            check(expected == 401 ? reply.mac == null && reply.body.length == 0
                    : LinkProto.reply_mac(key, nonce, reply.status, "", reply.body).equals(reply.mac), "reply MAC");
            return reply;
        }
    }

    public static void main(String[] args) throws Exception {
        Path path = Files.createTempDirectory("play-link-runtime");
        try {
            PairingFiles files = new PairingFiles(path, new GcmAead(new SecretKeySpec(new byte[16], "AES")),
                    AnswerFiles.CHANNEL_SYNC);
            PairingState.Computer first = new PairingState.Computer("First", new byte[32]);
            byte[] secondKey = new byte[32];
            secondKey[0] = 1;
            PairingState.Computer second = new PairingState.Computer("Second", secondKey);
            files.save(first);
            files.save(second);
            Phone phone = new Phone(files);
            Companion a = new Companion(first);
            Companion b = new Companion(second);
            Object link = ((Map<?, ?>) phone.ui.snapshot().get("gpu")).get("link");
            var rows = (java.util.List<?>) ((Map<?, ?>) link).get("computers");
            check(rows.size() == 2 && "First".equals(((Map<?, ?>) rows.get(0)).get("label"))
                    && "Second".equals(((Map<?, ?>) rows.get(1)).get("label")), "saved labels");
            reconnect(phone, a, b);
            routesAndActions(phone, a, b, files);
            Path unreadable = Files.createFile(path.resolve("not-a-directory"));
            try {
                new Phone(new PairingFiles(unreadable, null, AnswerFiles.CHANNEL_SYNC));
                throw new AssertionError("unreadable pairings opened a runtime");
            } catch (IOException expected) { }

        } finally {
            try (var paths = Files.walk(path)) {
                for (Path item : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(item);
            }
        }
        System.out.println("PlayLinkRuntimeTest: OK");
    }

    private static void reconnect(Phone phone, Companion a, Companion b) {
        a.hello(phone);
        b.hello(phone);
        check(phone.ui.post(Map.of("action", "ask", "panes", Arrays.asList("gpu"),
                "question", "Question")).status == 400, "hello alone keeps Ask off");
        a.send(phone, "POST", STATUS, status(null), 200);
        byte[] aEpoch = a.epoch.clone();
        byte[] bEpoch = b.epoch.clone();
        for (int i = 0; i < LinkProto.NONCES_PER_PC; i++) b.send(phone, "POST", STATUS, status(null), 200);
        b.send(phone, "POST", STATUS, status(null), 401);
        a.hello(phone);
        b.hello(phone);
        check(Arrays.equals(aEpoch, a.epoch) && !Arrays.equals(bEpoch, b.epoch), "isolated rollover");
        a.send(phone, "POST", STATUS, status(null), 401, 1);
        a.send(phone, "POST", STATUS, status(null), 200);
        b.send(phone, "POST", STATUS, status(null), 200);
    }

    private static void routesAndActions(Phone phone, Companion a, Companion b, PairingFiles files) throws IOException {
        check(!ready(phone, "gpu"), "GPU Ask needs a verified main model");
        a.send(phone, "POST", ADVERTISE, MODEL, 200);
        b.send(phone, "POST", ADVERTISE, MODEL, 200);
        check(phone.ui.post(Map.of("action", "ask", "panes", Arrays.asList("g1"),
                "question", "Question")).status == 200, "Ask");
        AnswerStore.Answer waiting = phone.store.current("g1");
        check(waiting.computerId == null, "queued without owner");
        String old = offer(phone, a, "");
        AnswerStore.Record reloaded = AnswerRecordCodec.decode(phone.saved.get(waiting.id));
        AnswerStore recovered = AnswerStore.load(record -> {}, () -> 1000, () -> waiting.id,
                Arrays.asList(AnswerStore.Saved.record(waiting.id, reloaded)));
        check(a.id.equals(recovered.current("g1").computerId), "persisted owner");
        check(phone.runtime.current(b.id, "g1", recovered) == null, "restored answer remains private");
        b.send(phone, "GET", WORK, EMPTY, 204);
        b.send(phone, "POST", text(old), DONE, 404);
        b.send(phone, "POST", LANE_STATUS, status(old), 404);
        a.send(phone, "POST", LANE_STATUS, status(old), 200);
        a.send(phone, "POST", text(old), PARTIAL, 200);
        phone.now += PlayLinkTick.LINK_SECONDS;
        phone.runtime.core.tick();
        check("paused".equals(phone.store.get(waiting.id).state), "tick pauses silent lease");
        check(!ready(phone, "gpu"), "stale request disables Ask");
        Map<String, Object> retry = Map.of("action", "retry", "pane", "g1", "id", waiting.id);
        check(phone.ui.post(retry).status == 400, "stale link disables Retry");
        b.send(phone, "GET", WORK, EMPTY, 204);
        String resumed = offer(phone, a, "partial");
        phone.failRelease = true;
        check(phone.ui.post(Map.of("action", "forget", "expect", a.id)).status == 200, "Forget");
        check(files.load().computers.size() == 1 && files.load().computers.get(0).id().equals(b.id),
                "only B remains saved");
        a.send(phone, "POST", text(resumed), DONE, 401);
        check(phone.runtime.core.handle("GET", "/v1/hello", Map.of("X-Link-Pc", a.id), EMPTY).status == 401,
                "forgotten hello refused");
        b.send(phone, "POST", text(resumed), DONE, 404);
        b.send(phone, "POST", LANE_STATUS, status(resumed), 404);
        b.send(phone, "GET", WORK, EMPTY, 204);
        check(a.id.equals(phone.store.get(waiting.id).computerId), "failed release stays unavailable");
        phone.failRelease = false;
        phone.runtime.core.tick();
        AnswerStore.Answer forgotten = phone.store.get(waiting.id);
        check("paused".equals(forgotten.state) && "interrupted".equals(forgotten.error)
                && "partial".equals(forgotten.text) && a.id.equals(forgotten.computerId),
                "Forget retains interrupted answer");
        check(PcPausePolicy.dateline(forgotten.pane, forgotten.state, forgotten.error)
                == R.string.gpu_interrupted, "forgotten answer displays interruption");
        check(PcPausePolicy.recoveryPrompt(forgotten.pane, forgotten.state, forgotten.error, false)
                == R.string.lane_resume_prompt, "forgotten answer points to Retry with the cable out");
        check(PcPausePolicy.recoveryPrompt(forgotten.pane, forgotten.state, null, false)
                == R.string.lane_reconnect_prompt, "ordinary cable pause still asks to reconnect");
        LaneHealth health = new LaneHealth();
        health.observeCable(true, 0);
        long pastRetryDelay = LaneHealth.PAUSED_WITH_CABLE_MS + LaneHealth.AUTO_AFTER_STUCK_MS;
        for (long now : new long[] {0, pastRetryDelay}) {
            LaneHealth.Verdict verdict = health.observe(forgotten.pane, forgotten.id, forgotten.state,
                    forgotten.error, forgotten.bytes, forgotten.text, forgotten.question, true, now);
            check(verdict.status == LaneHealth.Status.PAUSED && verdict.retryVisible
                    && !verdict.autoRetryDue, "forgotten answer requires manual Retry");
        }
        b.send(phone, "GET", WORK, EMPTY, 204);
        check(phone.ui.post(retry).status == 200, "explicit Retry releases interrupted turn");
        String retriedId = phone.store.current("g1").id;
        String replacement = offer(phone, b, "");
        b.send(phone, "POST", text(replacement), DONE, 200);
        check("done".equals(phone.store.get(retriedId).state), "B finished a newly leased turn");
        check(phone.ui.post(Map.of("action", "retry", "pane", "g1", "id", retriedId)).status == 200
                && phone.store.current("g1").computerId == null,
                "live Retry creates an unowned answer");
    }

    private static String offer(Phone phone, Companion computer, String partial) {
        PlayLinkServiceCore.Reply reply = computer.send(phone, "GET", WORK, EMPTY, 200);
        Map<String, Object> offer = LinkProto.loads(reply.body, LinkProto.WORK_REPLY_LIMIT);
        check("alpha".equals(offer.get("model_id")) && "Question".equals(offer.get("question"))
                && partial.equals(offer.get("partial")), "exact work body");
        reply.sent.run();
        return (String) offer.get("lease");
    }

    private static boolean ready(Phone phone, String pane) {
        try { return Boolean.TRUE.equals(((Map<?, ?>) phone.ui.snapshot().get(pane)).get("ready")); }
        catch (IOException failure) { throw new AssertionError(failure); }
    }

    private static String text(String lease) { return "/v1/runs/" + lease + "/text"; }

    private static byte[] status(String lease) {
        return utf8("{\"state\":\"ready\",\"lease\":" + (lease == null ? "null" : "\"" + lease + "\"")
                + ",\"copied\":null,\"total\":null,\"gpu\":null,\"tokens\":null,\"tps\":null,\"error\":null}");
    }

    private static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
