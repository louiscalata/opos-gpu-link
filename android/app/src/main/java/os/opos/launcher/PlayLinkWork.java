// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;

/** The signed core's work route, before reply signing. */
final class PlayLinkWork {
    interface Source {
        boolean known(String computerId);
        /** Return a model only when this computer may use this lane. */
        String model(String computerId, String pane);
        /** Return only an answer owned by this authenticated computer. */
        AnswerStore.Answer current(String computerId, String pane, AnswerStore store);
    }

    static final class Result {
        final int status;
        final String error;
        final byte[] body;
        final Runnable sent;
        final Runnable failed;

        Result(int status, String error, byte[] body, Runnable sent, Runnable failed) {
            this.status = status;
            this.error = error;
            this.body = body;
            this.sent = sent;
            this.failed = failed;
        }
    }

    private final AnswerHost host;
    private final Source source;
    private final LinkLanes lanes;
    private final DoubleSupplier clock;
    private final Map<String, Long> polls = new HashMap<>();
    private final Map<String, Delivery> deliveries = new HashMap<>();
    private final Map<String, String> owners = new HashMap<>();

    private static final class Delivery {
        final LinkLanes.Lease lease;
        final String model;
        boolean completed;
        double sentAt;

        Delivery(LinkLanes.Lease lease, String model) {
            this.lease = lease;
            this.model = model;
        }
    }

    PlayLinkWork(AnswerHost host, Source source, LinkLanes lanes, DoubleSupplier clock) {
        this.host = host;
        this.source = source;
        this.lanes = lanes;
        this.clock = clock;
    }

    synchronized void changed() { notifyAll(); }

    synchronized void invalidate() {
        for (String key : polls.keySet()) polls.put(key, polls.get(key) + 1);
        notifyAll();
    }

    Result work(String computerId, String pane, int wait) {
        if (computerId == null || computerId.isEmpty() || !LinkLanes.PANES.contains(pane)
                || wait < 0 || wait > 20) return error(400, "request"); // gpu_link_proto.py _WORK, _LANE_WORK
        if (!source.known(computerId)) return error(401, "request");
        String key = computerId + ":" + pane;
        long generation;
        synchronized (this) {
            generation = polls.getOrDefault(key, 0L) + 1;
            polls.put(key, generation);
            notifyAll();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(wait);
        double logicalDeadline = clock.getAsDouble() + wait;
        while (true) {
            synchronized (this) {
                if (polls.get(key) != generation) return empty();
            }
            Result result;
            try {
                result = lanes.run(pane, () -> offer(computerId, pane, key));
            } catch (LinkLanes.Stopped stopped) {
                return error(400, "request");
            } catch (IOException | AnswerStore.AnswerException failure) {
                return error(500, "state");
            } catch (LinkProto.ProtoError invalid) {
                return error(invalid.code.equals("too_long") ? 413 : 400, invalid.code);
            }
            if (result != null) return result;
            long remaining = Math.min(deadline - System.nanoTime(),
                    (long) ((logicalDeadline - clock.getAsDouble()) * 1_000_000_000));
            if (remaining <= 0) return empty();
            synchronized (this) {
                if (polls.get(key) != generation) return empty();
                try {
                    // gpu_link.py _work checks every 0.1 seconds as well as on notification.
                    TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(100)));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return empty();
                }
            }
        }
    }

    private synchronized Result offer(String computerId, String pane, String key) throws IOException {
        host.beginUse();
        try {
            String model = source.model(computerId, pane);
            if (model == null) return null;
            AnswerStore store = host.store();
            LinkLanes.Lease old = lanes.lease(pane);
            if (old != null && !key.equals(owners.get(pane))) return null;
            AnswerStore.Answer answer = old == null ? null : store.get(old.answerId);
            if (old != null && (answer == null || !Objects.equals(answer.pane, pane)
                    || !answer.state.equals("loading") && !answer.state.equals("answering")
                    || !Objects.equals(deliveries.get(key) == null ? null : deliveries.get(key).model, model))) {
                lanes.drop(pane, old.id);
                deliveries.remove(key);
                owners.remove(pane);
                old = null;
            }
            if (old == null) {
                answer = source.current(computerId, pane, store);
                if (answer == null) return null;
                if (answer.state.equals("loading") || answer.state.equals("answering")) {
                    answer = store.pause(answer.id);
                }
                if (!answer.state.equals("waiting") && !answer.state.equals("paused")) return error(400, "request");
            }
            LinkLanes.Lease lease = old == null ? lanes.offer(pane, answer.id) : old;
            byte[] body;
            try {
                byte[] leaseBytes = LinkProto.unhex(lease.id, LinkProto.LEASE_BYTES);
                body = pane.equals("gpu")
                        ? LinkProto.work_reply(leaseBytes, model, answer.question, answer.text)
                        : LinkProto.extra_work_reply(leaseBytes, model, answer.question, answer.text);
                if (old == null) {
                    AnswerStore.Answer started = store.begin(answer.id, pane.equals("gpu") ? null : model);
                    if (started.state.equals("failed")) {
                        lanes.drop(pane, lease.id);
                        changed();
                        return null;
                    }
                }
            } catch (IOException | RuntimeException failure) {
                if (old == null) lanes.drop(pane, lease.id);
                throw failure;
            }
            Delivery delivery = new Delivery(lease, model);
            deliveries.put(key, delivery);
            owners.put(pane, key);
            return new Result(200, null, body, () -> delivered(key, pane, delivery, true),
                    () -> delivered(key, pane, delivery, false));
        } finally {
            host.endUse();
        }
    }

    private synchronized void delivered(String key, String pane, Delivery delivery, boolean success) {
        if (delivery.completed || deliveries.get(key) != delivery || lanes.lease(pane) != delivery.lease) return;
        delivery.completed = true;
        if (!success) {
            try {
                host.beginUse();
                try { host.store().pause(delivery.lease.answerId); }
                finally { host.endUse(); }
                lanes.drop(pane, delivery.lease.id);
            } catch (IOException | AnswerStore.AnswerException ignored) {
                // gpu_link.py _work_reply leaves failed durable pauses for later reconciliation.
            }
            deliveries.remove(key);
            owners.remove(pane);
            notifyAll();
        } else {
            delivery.sentAt = clock.getAsDouble();
        }
    }

    private static Result empty() { return new Result(204, null, new byte[0], null, null); }
    private static Result error(int status, String code) {
        return new Result(status, code, LinkProto.error_reply(code), null, null);
    }
}
