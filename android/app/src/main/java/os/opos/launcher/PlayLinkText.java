// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.DoubleSupplier;

/** Text and status posts for leases owned by an authenticated computer. */
final class PlayLinkText {
    record Result(int status, String error, byte[] body) {}

    private record Key(String computer, String pane) {}
    private record Finished(Map<String, Object> post, long acked, boolean cancelled) {}
    private static final class Pending {
        final String answerId;
        String model;
        String where;
        Long tokens;
        Number tps;
        Double noted;
        Pending(String answerId) { this.answerId = answerId; }
    }
    // gpu_link.py HISTORY_LIMIT and _remember.
    private static final int HISTORY_LIMIT = 64;
    private final AnswerHost host;
    private final LinkLanes lanes;
    private final DoubleSupplier clock;
    private final Map<Key, String> owners = new HashMap<>();
    private final Map<String, LinkedHashMap<String, Finished>> history = new HashMap<>();
    private final Map<Key, Double> lastStatus = new HashMap<>();
    private final Map<Key, String> labels = new HashMap<>();
    private final Map<Key, String> modelLabels = new HashMap<>();
    private final Map<Key, String> computerLabels = new HashMap<>();
    private final Map<Key, Pending> pending = new HashMap<>();

    private final boolean scopedOnly;
    private final Map<Key, Map<String, Object>> statuses = new HashMap<>();
    private final Map<String, List<Object>> advertisements = new ConcurrentHashMap<>();

    PlayLinkText(AnswerHost host, LinkLanes lanes, DoubleSupplier clock) {
        this(host, lanes, clock, false);
    }

    PlayLinkText(AnswerHost host, LinkLanes lanes, DoubleSupplier clock, boolean scopedOnly) {
        this.host = host;
        this.lanes = lanes;
        this.clock = clock;
        this.scopedOnly = scopedOnly;
    }

    private LinkLanes.Lease lease(String computer, String pane) {
        LinkLanes.Lease scoped = lanes.lease(computer, pane);
        return scoped == null && !scopedOnly ? lanes.lease(pane) : scoped;
    }

    private boolean drop(String computer, String pane, String id) {
        return lanes.drop(computer, pane, id) || !scopedOnly && lanes.drop(pane, id);
    }

    synchronized boolean bind(String computer, String pane, String leaseId, String modelLabel, String computerLabel) {
        if (!LinkLanes.PANES.contains(pane)) throw new IllegalArgumentException("pane");
        LinkLanes.Lease lease = lease(computer, pane);
        if (lease == null || !lease.id.equals(leaseId)) return false;
        if (lanes.lease(computer, pane) == null) {
            for (Map.Entry<Key, String> entry : owners.entrySet())
                if (entry.getKey().pane.equals(pane) && leaseId.equals(entry.getValue())) return false;
        }
        owners.put(new Key(computer, pane), leaseId);
        modelLabels.put(new Key(computer, pane), modelLabel);
        computerLabels.put(new Key(computer, pane), computerLabel);
        return true;
    }

    synchronized void forget(String computer) throws IOException {
        if (scopedOnly) {
            host.beginUse();
            try { host.store().releaseComputer(computer); }
            finally { host.endUse(); }
        }
        advertisements.remove(computer);
        for (String pane : LinkLanes.PANES) {
            Key key = new Key(computer, pane);
            LinkLanes.Lease scoped = lanes.lease(computer, pane);
            if (!scopedOnly && scoped == null && owners.containsKey(key)) scoped = lanes.lease(pane);
            if (scoped != null) {
                LinkLanes.Lease ownedLease = scoped;
                lanes.run(pane, () -> {
                    host.beginUse();
                    try {
                        LinkLanes.Lease lease = lease(computer, pane);
                        if (lease != null && lease.id.equals(ownedLease.id)) {
                            AnswerStore store = host.store();
                            AnswerStore.Answer answer = store.get(lease.answerId);
                            if (!scopedOnly && answer != null && !AnswerStore.FINAL.contains(answer.state))
                                store.cancel(lease.answerId);
                            drop(computer, pane, ownedLease.id);
                        }
                        return null;
                    } finally { host.endUse(); }
                });
            }
            owners.remove(key);
            lastStatus.remove(key);
            statuses.remove(key);
            labels.remove(key);
            modelLabels.remove(key);
            computerLabels.remove(key);
            pending.remove(key);
        }
        history.remove(computer);
    }

    private void remember(String computer, String leaseId, Finished value) {
        LinkedHashMap<String, Finished> entries = history.computeIfAbsent(computer, ignored -> new LinkedHashMap<>());
        entries.put(leaseId, value);
        while (entries.size() > HISTORY_LIMIT) entries.remove(entries.keySet().iterator().next());
    }

    private Finished finished(String computer, String leaseId) {
        Map<String, Finished> entries = history.get(computer);
        return entries == null ? null : entries.get(leaseId);
    }

    synchronized void cancelled(String computer, String pane, String leaseId) {
        Key key = new Key(computer, pane);
        if (Objects.equals(owners.get(key), leaseId) && drop(computer, pane, leaseId)) {
            owners.remove(key);
            pending.remove(key);
            remember(computer, leaseId, new Finished(null, 0, true));
        }
    }

    synchronized void cancelled(AnswerStore.Answer answer) {
        if (answer.computerId == null) return;
        LinkLanes.Lease lease = lease(answer.computerId, answer.pane);
        if (lease != null && lease.answerId.equals(answer.id)) cancelled(answer.computerId, answer.pane, lease.id);
    }

    synchronized Result text(String computer, String leaseId, byte[] body) {
        Map<String, Object> post;
        try { post = LinkProto.parse_text(body); }
        catch (LinkProto.ProtoError invalid) { return error(invalid.code.equals("too_long") ? 413 : 400, invalid.code); }
        String pane = ownedPane(computer, leaseId);
        if (pane == null) {
            Finished old = finished(computer, leaseId);
            if (old != null && !old.cancelled && samePost(old.post, post))
                return ok(LinkProto.text_reply(old.acked));
            return error(404, "lease");
        }
        try {
            return lanes.run(pane, () -> {
                host.beginUse();
                try {
                    AnswerStore store = host.store();
                    synchronized (store) {
                        LinkLanes.Lease lease = lease(computer, pane);
                        if (lease == null || !lease.id.equals(leaseId)) return error(404, "lease");
                        boolean done = (Boolean) post.get("done");
                        try {
                            AnswerStore.Answer answer = store.append(lease.answerId, ((Number) post.get("offset")).longValue(),
                                    (byte[]) post.get("data"), done, (String) post.get("finish"));
                            note(store, new Key(computer, pane), lease.answerId, done);
                            if (done) {
                                drop(computer, pane, leaseId);
                                owners.remove(new Key(computer, pane));
                                pending.remove(new Key(computer, pane));
                                remember(computer, leaseId, new Finished(post, answer.bytes, false));
                            }
                            return ok(LinkProto.text_reply(answer.bytes));
                        } catch (IOException | AnswerStore.AnswerException failure) {
                            if (failure instanceof AnswerStore.AnswerException invalid) {
                                return switch (invalid.kind) {
                                    case "OffsetError" -> new Result(409, null, LinkProto.stored_reply(Long.parseLong(invalid.detail)));
                                    case "TooLongError" -> new Result(413, null, LinkProto.stored_reply(Long.parseLong(invalid.detail)));
                                    case "TextError" -> error(400, "text");
                                    default -> answerError(invalid);
                                };
                            }
                            return error(500, "state");
                        }
                    }
                } finally { host.endUse(); }
            });
        } catch (IOException stopped) { return error(500, "state"); }
    }

    synchronized Result status(String computer, String pane, byte[] body, int version) {
        if (!LinkLanes.PANES.contains(pane) || version != LinkProto.LEGACY_PROTO && version != LinkProto.PROTO)
            return error(400, "request");
        Map<String, Object> status;
        try { status = LinkProto.parse_status(body); }
        catch (LinkProto.ProtoError invalid) { return error(invalid.code.equals("too_long") ? 413 : 400, invalid.code); }
        Number rawTokens = (Number) status.get("tokens");
        if (rawTokens instanceof BigInteger big && big.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0)
            return error(400, "request");
        Key key = new Key(computer, pane);
        String leaseId = status.get("lease") == null ? null : hex((byte[]) status.get("lease"));
        lastStatus.put(key, clock.getAsDouble()); // gpu_link.py _record_status records even an unknown lease.
        String current = owners.get(key);
        Finished old = finished(computer, leaseId);
        if (leaseId != null && !leaseId.equals(current) && old == null) return error(404, "lease");
        if (leaseId != null && leaseId.equals(current)) {
            try {
                Result result = lanes.run(pane, () -> {
                    host.beginUse();
                    try {
                        AnswerStore store = host.store();
                        synchronized (store) {
                            LinkLanes.Lease lease = lease(computer, pane);
                            if (lease == null || !lease.id.equals(leaseId)) return error(404, "lease");
                            Pending speed = pending.get(key);
                            if (speed == null || !speed.answerId.equals(lease.answerId)) {
                                speed = new Pending(lease.answerId);
                                pending.put(key, speed);
                            }
                            if (rawTokens != null) speed.tokens = rawTokens.longValue();
                            if (status.get("tps") != null) speed.tps = (Number) status.get("tps");
                            speed.model = pane.equals("gpu") ? effectiveLabel(status, version, key) : modelLabels.get(key);
                            speed.where = computerLabels.get(key);
                            if ("error".equals(status.get("state"))) {
                                try { store.fail(lease.answerId, (String) status.get("error")); }
                                catch (AnswerStore.AnswerException invalid) { return answerError(invalid); }
                                note(store, key, lease.answerId, true);
                                drop(computer, pane, leaseId);
                                owners.remove(key);
                                pending.remove(key);
                            } else note(store, key, lease.answerId, false);
                            return null;
                        }
                    } finally { host.endUse(); }
                });
                if (result != null) return result;
            } catch (IOException failure) { return error(500, "state"); }
        }
        statuses.put(key, status);
        if (pane.equals("gpu") && (status.containsKey("lead_label") || version == LinkProto.LEGACY_PROTO))
            labels.put(key, (String) status.get("lead_label"));
        byte[] cancel = old != null && old.cancelled ? (byte[]) status.get("lease") : null;
        return ok(LinkProto.status_reply(cancel, version));
    }

    Result advertise(String computer, byte[] body) {
        List<Object> models = LinkProto.parse_advertise(body);
        advertisements.put(computer, models);
        return ok(LinkProto.dumps(Collections.singletonMap("accepted", models.size())));
    }

    Map<?, ?> model(String computer, String pane) {
        int index = LinkLanes.PANES.indexOf(pane) - 1;
        List<Object> models = advertisements.get(computer);
        return models == null || index < 0 || index >= models.size() ? Collections.emptyMap() : (Map<?, ?>) models.get(index);
    }

    synchronized Map<String, Object> displayStatus(String computer, String pane) {
        Map<String, Object> status = statuses.get(new Key(computer, pane));
        return status == null ? Collections.emptyMap() : status;
    }

    synchronized Double lastStatus(String computer, String pane) { return lastStatus.get(new Key(computer, pane)); }
    synchronized String leadLabel(String computer) { return labels.get(new Key(computer, "gpu")); }

    private String effectiveLabel(Map<String, Object> status, int version, Key key) {
        String label = (String) (status.containsKey("lead_label") || version == LinkProto.LEGACY_PROTO
                ? status.get("lead_label") : labels.get(key));
        return label == null ? modelLabels.get(key) : label;
    }

    private void note(AnswerStore store, Key key, String answerId, boolean finalNote) {
        Pending speed = pending.get(key);
        if (speed == null || !speed.answerId.equals(answerId)) return;
        double now = clock.getAsDouble();
        // gpu_link.py _note_speed: one second between ordinary writes, retry failures, flush on completion.
        if (!finalNote && speed.noted != null && now - speed.noted < 1) return;
        try {
            AnswerStore.Answer answer = store.get(speed.answerId);
            if (answer == null) return;
            if (!Objects.equals(answer.model, speed.model) || !Objects.equals(answer.where, speed.where)
                    || speed.tokens != null && !Objects.equals(answer.tokens, speed.tokens)
                    || speed.tps != null && !Objects.equals(answer.tps, speed.tps)) {
                store.note(speed.answerId, speed.model, speed.where, speed.tokens, speed.tps);
                if (speed.tokens != null || speed.tps != null) speed.noted = now;
            }
        } catch (IOException | AnswerStore.AnswerException ignored) {
            // gpu_link.py _note_speed keeps display metadata for the next attempt.
        }
    }

    private String ownedPane(String computer, String id) {
        for (String pane : LinkLanes.PANES) {
            if (Objects.equals(owners.get(new Key(computer, pane)), id) && id != null) return pane;
        }
        return null;
    }

    private static boolean samePost(Map<String, Object> a, Map<String, Object> b) {
        return Objects.equals(a.get("offset"), b.get("offset")) && Arrays.equals((byte[]) a.get("data"), (byte[]) b.get("data"))
                && Objects.equals(a.get("done"), b.get("done")) && Objects.equals(a.get("finish"), b.get("finish"));
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return out.toString();
    }

    private static Result ok(byte[] body) { return new Result(200, null, body); }
    private static Result answerError(AnswerStore.AnswerException invalid) {
        return "StateError".equals(invalid.kind) ? error(404, "lease") : error(400, "request");
    }
    private static Result error(int status, String code) { return new Result(status, code, LinkProto.error_reply(code)); }
}
