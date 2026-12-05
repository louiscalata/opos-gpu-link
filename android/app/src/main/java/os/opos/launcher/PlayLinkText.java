// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/** Text and status posts for leases owned by an authenticated computer. */
final class PlayLinkText {
    record Result(int status, String error, byte[] body) {}

    private record Key(String computer, String pane) {}
    private record Finished(String computer, Map<String, Object> post, long acked, boolean cancelled) {}
    private final AnswerHost host;
    private final LinkLanes lanes;
    private final DoubleSupplier clock;
    private final Map<Key, String> owners = new HashMap<>();
    private final Map<String, String> laneOwners = new HashMap<>();
    private final Map<String, Finished> history = new HashMap<>();
    private final Map<Key, Double> lastStatus = new HashMap<>();
    private final Map<Key, String> labels = new HashMap<>();
    private final Map<Key, String> modelLabels = new HashMap<>();

    PlayLinkText(AnswerHost host, LinkLanes lanes, DoubleSupplier clock) {
        this.host = host;
        this.lanes = lanes;
        this.clock = clock;
    }

    synchronized void bind(String computer, String pane, String modelLabel) {
        if (!LinkLanes.PANES.contains(pane)) throw new IllegalArgumentException("pane");
        owners.put(new Key(computer, pane), lanes.lease(pane) == null ? null : lanes.lease(pane).id);
        laneOwners.put(pane, computer);
        modelLabels.put(new Key(computer, pane), modelLabel);
    }

    synchronized void cancelled(String computer, String pane, String leaseId) {
        Key key = new Key(computer, pane);
        if (computer.equals(laneOwners.get(pane)) && Objects.equals(owners.get(key), leaseId) && lanes.drop(pane, leaseId)) {
            owners.remove(key);
            history.put(leaseId, new Finished(computer, null, 0, true));
        }
    }

    synchronized Result text(String computer, String leaseId, byte[] body) {
        Map<String, Object> post;
        try { post = LinkProto.parse_text(body); }
        catch (LinkProto.ProtoError invalid) { return error(invalid.code.equals("too_long") ? 413 : 400, invalid.code); }
        String pane = ownedPane(computer, leaseId);
        if (pane == null) {
            Finished old = history.get(leaseId);
            if (old != null && !old.cancelled && old.computer.equals(computer) && samePost(old.post, post))
                return ok(LinkProto.text_reply(old.acked));
            return error(404, "lease");
        }
        try {
            return lanes.run(pane, () -> {
                host.beginUse();
                try {
                    LinkLanes.Lease lease = lanes.lease(pane);
                    if (lease == null || !lease.id.equals(leaseId)) return error(404, "lease");
                    AnswerStore store = host.store();
                    boolean done = (Boolean) post.get("done");
                    try {
                        AnswerStore.Answer answer = store.append(lease.answerId, ((Number) post.get("offset")).longValue(),
                                (byte[]) post.get("data"), done, (String) post.get("finish"));
                        if (done) {
                            lanes.drop(pane, leaseId);
                            owners.remove(new Key(computer, pane));
                            history.put(leaseId, new Finished(computer, post, answer.bytes, false));
                        }
                        return ok(LinkProto.text_reply(answer.bytes));
                    } catch (IOException | AnswerStore.AnswerException failure) {
                        if (failure instanceof AnswerStore.AnswerException invalid) {
                            return switch (invalid.kind) {
                                case "OffsetError" -> new Result(409, null, LinkProto.stored_reply(Long.parseLong(invalid.detail)));
                                case "TooLongError" -> new Result(413, null, LinkProto.stored_reply(Long.parseLong(invalid.detail)));
                                case "TextError" -> error(400, "text");
                                default -> error(400, "request");
                            };
                        }
                        return error(500, "state");
                    }
                } finally { host.endUse(); }
            });
        } catch (IOException stopped) { return error(500, "state"); }
    }

    synchronized Result status(String computer, String pane, byte[] body, int version) {
        if (!LinkLanes.PANES.contains(pane) || version != 1 && version != 2) return error(400, "request");
        Map<String, Object> status;
        try { status = LinkProto.parse_status(body); }
        catch (LinkProto.ProtoError invalid) { return error(invalid.code.equals("too_long") ? 413 : 400, invalid.code); }
        Key key = new Key(computer, pane);
        String leaseId = status.get("lease") == null ? null : hex((byte[]) status.get("lease"));
        String current = computer.equals(laneOwners.get(pane)) ? owners.get(key) : null;
        Finished old = history.get(leaseId);
        if (leaseId != null && !leaseId.equals(current)
                && (old == null || !old.computer.equals(computer))) return error(404, "lease");
        if (leaseId != null && leaseId.equals(current) && "error".equals(status.get("state"))) {
            LinkLanes.Lease lease = lanes.lease(pane);
            if (lease == null || !lease.id.equals(leaseId)) return error(404, "lease");
            try {
                lanes.run(pane, () -> {
                    host.beginUse();
                    try { host.store().fail(lease.answerId, (String) status.get("error")); }
                    finally { host.endUse(); }
                    return null;
                });
                lanes.drop(pane, leaseId);
                owners.remove(key);
            } catch (IOException | AnswerStore.AnswerException failure) { return error(500, "state"); }
        }
        if (leaseId != null && leaseId.equals(current) && (status.get("tokens") != null || status.get("tps") != null)) {
            LinkLanes.Lease lease = lanes.lease(pane);
            if (lease != null && lease.id.equals(leaseId)) {
                try {
                    String label = pane.equals("gpu") ? (String) (status.containsKey("lead_label") ? status.get("lead_label") : version == 1 ? null : labels.get(key)) : modelLabels.get(key);
                    String model = label == null ? modelLabels.get(key) : label;
                    host.beginUse();
                    try { host.store().note(lease.answerId, model, computer,
                            status.get("tokens") == null ? null : ((Number) status.get("tokens")).longValue(),
                            (Number) status.get("tps")); }
                    finally { host.endUse(); }
                } catch (IOException | AnswerStore.AnswerException ignored) { /* Display notes are best effort in gpu_link.py. */ }
            }
        }
        if (pane.equals("gpu") && (status.containsKey("lead_label") || version == 1))
            labels.put(key, (String) status.get("lead_label"));
        lastStatus.put(key, clock.getAsDouble());
        byte[] cancel = old != null && old.cancelled && old.computer.equals(computer) ? (byte[]) status.get("lease") : null;
        return ok(LinkProto.status_reply(cancel, version));
    }

    synchronized Double lastStatus(String computer, String pane) { return lastStatus.get(new Key(computer, pane)); }
    synchronized String leadLabel(String computer) { return labels.get(new Key(computer, "gpu")); }

    private String ownedPane(String computer, String id) {
        for (String pane : LinkLanes.PANES) {
            if (computer.equals(laneOwners.get(pane)) && Objects.equals(owners.get(new Key(computer, pane)), id) && id != null) return pane;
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
    private static Result error(int status, String code) { return new Result(status, code, LinkProto.error_reply(code)); }
}
