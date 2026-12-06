// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;

/** The signed core's work route, before reply signing. */
final class PlayLinkWork {
    interface PollWait {
        void await(Object monitor, long nanos) throws InterruptedException;
    }

    interface Source {
        boolean known(String computerId);
        /** Return a model only when this computer may use this lane. */
        String model(String computerId, String pane);
        default Model offerModel(String computerId, String pane) {
            String id = model(computerId, pane);
            return new Model(id, id);
        }
        /** Return only an answer owned by this authenticated computer. */
        AnswerStore.Answer current(String computerId, String pane, AnswerStore store);
    }

    record Model(String id, String label) {}

    static final class Result {
        final int status;
        final String error;
        final byte[] body;
        final Runnable sent;
        final Runnable failed;
        final LinkLanes.Lease lease;
        final String model;

        Result(int status, String error, byte[] body, Runnable sent, Runnable failed) {
            this(status, error, body, sent, failed, null, null);
        }

        Result(int status, String error, byte[] body, Runnable sent, Runnable failed,
               LinkLanes.Lease lease, String model) {
            this.status = status;
            this.error = error;
            this.body = body;
            this.sent = sent;
            this.failed = failed;
            this.lease = lease;
            this.model = model;
        }
    }

    private final AnswerHost host;
    private final Source source;
    private final LinkLanes lanes;
    private final DoubleSupplier clock;
    private final PollWait pollWait;
    private final Map<String, Long> polls = new HashMap<>();
    private final Map<String, Delivery> deliveries = new HashMap<>();

    private static final class Delivery {
        final LinkLanes.Lease lease;
        final String model;
        final double offered;
        boolean completed;
        Double sent;
        boolean failed;

        Delivery(LinkLanes.Lease lease, String model, double offered) {
            this.lease = lease;
            this.model = model;
            this.offered = offered;
        }
    }

    PlayLinkWork(AnswerHost host, Source source, LinkLanes lanes, DoubleSupplier clock) {
        this(host, source, lanes, clock, TimeUnit.NANOSECONDS::timedWait);
    }

    PlayLinkWork(AnswerHost host, Source source, LinkLanes lanes, DoubleSupplier clock, PollWait pollWait) {
        this.host = host;
        this.source = source;
        this.lanes = lanes;
        this.clock = clock;
        this.pollWait = pollWait;
    }

    synchronized void changed() { notifyAll(); }

    LinkLanes.Lease lease(String computerId, String pane) { return lanes.lease(computerId, pane); }

    synchronized boolean bind(PlayLinkText text, String computerId, String pane, Result result, String label) {
        Delivery current = deliveries.get(computerId + ":" + pane);
        return current != null && current.lease == result.lease && lease(computerId, pane) == result.lease
                && Objects.equals(current.model, source.model(computerId, pane))
                && text.bind(computerId, pane, result.lease.id, result.model, label);
    }

    synchronized boolean canDeliver(String computerId, String pane, LinkLanes.Lease offered) {
        Double activity = leaseActivity(computerId, pane);
        return activity != null && lease(computerId, pane) == offered
                && clock.getAsDouble() - activity < PlayLinkTick.LINK_SECONDS;
    }

    synchronized Double leaseActivity(String computerId, String pane) {
        Delivery delivery = deliveries.get(computerId + ":" + pane);
        if (delivery == null || delivery.failed || lease(computerId, pane) != delivery.lease) return null;
        return delivery.sent == null ? delivery.offered : delivery.sent;
    }

    synchronized PlayLinkTick.Lease delivery(String computerId, String pane) {
        Delivery delivery = deliveries.get(computerId + ":" + pane);
        if (delivery == null || lease(computerId, pane) != delivery.lease) return null;
        return new PlayLinkTick.Lease(delivery.lease.answerId, delivery.model,
                delivery.sent, delivery.failed, delivery.lease);
    }

    synchronized void pause(String computerId, String pane, String answerId, PlayLinkTick.Lease expected)
            throws IOException {
        PlayLinkTick.Lease current = delivery(computerId, pane);
        if (current == null ? expected != null : expected == null || current.identity != expected.identity
                || !Objects.equals(current.sent, expected.sent) || current.failed != expected.failed) return;
        lanes.run(pane, () -> {
            host.beginUse();
            try {
                AnswerStore store = host.store();
                synchronized (store) {
                    AnswerStore.Answer answer = store.get(answerId);
                    if (answer != null && computerId.equals(answer.computerId)
                            && ("loading".equals(answer.state) || "answering".equals(answer.state)))
                        store.pause(answerId);
                    LinkLanes.Lease lease = lease(computerId, pane);
                    if (lease != null && lease.answerId.equals(answerId)) lanes.drop(computerId, pane, lease.id);
                }
            } finally { host.endUse(); }
            return null;
        });
        deliveries.remove(computerId + ":" + pane);
    }

    synchronized void invalidate() {
        for (String key : polls.keySet()) polls.put(key, polls.get(key) + 1);
        notifyAll();
    }

    synchronized void invalidate(String computerId) {
        for (String key : polls.keySet()) {
            if (key.substring(0, key.lastIndexOf(':')).equals(computerId)) polls.put(key, polls.get(key) + 1);
        }
        notifyAll();
    }

    synchronized void clear(String computerId) {
        for (String pane : LinkLanes.PANES) deliveries.remove(computerId + ":" + pane);
    }

    Result work(String computerId, String pane, int wait) {
        return work(computerId, pane, wait, () -> true);
    }

    Result work(String computerId, String pane, int wait, BooleanSupplier active) {
        if (computerId == null || computerId.isEmpty() || !LinkLanes.PANES.contains(pane)
                || wait < 0 || wait > 20) return error(400, "request"); // gpu_link_proto.py _WORK, _LANE_WORK
        if (!active.getAsBoolean() || !source.known(computerId)) return new Result(401, null, new byte[0], null, null);
        String key = computerId + ":" + pane;
        long generation;
        synchronized (this) {
            generation = polls.getOrDefault(key, 0L) + 1;
            polls.put(key, generation);
            notifyAll();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(wait);
        double logicalDeadline = clock.getAsDouble() + wait;
        boolean waited = false;
        while (true) {
            synchronized (this) {
                if (polls.get(key) != generation) return empty();
            }
            Result result;
            try {
                result = lanes.run(pane, () -> offer(computerId, pane, key, generation, active));
            } catch (LinkLanes.Stopped stopped) {
                return waited ? empty() : error(400, "state");
            } catch (IOException failure) {
                return error(500, "state");
            } catch (AnswerStore.AnswerException failure) {
                return error("StateError".equals(failure.kind) ? 404 : 400,
                        "StateError".equals(failure.kind) ? "lease" : "request");
            } catch (LinkProto.ProtoError invalid) {
                return error(invalid.code.equals("too_long") ? 413 : 400, invalid.code);
            } catch (RuntimeException failure) {
                return error(400, "request");
            }
            if (result != null) return result;
            long remaining = Math.min(deadline - System.nanoTime(),
                    (long) ((logicalDeadline - clock.getAsDouble()) * 1_000_000_000));
            if (remaining <= 0) return empty();
            synchronized (this) {
                if (polls.get(key) != generation) return empty();
                waited = true;
                try {
                    // gpu_link.py _work checks every 0.1 seconds as well as on notification.
                    pollWait.await(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(100)));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return empty();
                }
            }
        }
    }

    private synchronized Result offer(String computerId, String pane, String key, long generation,
                                      BooleanSupplier active) throws IOException {
        if (polls.get(key) != generation || !active.getAsBoolean() || !source.known(computerId)) return null;
        host.beginUse();
        try {
            if (polls.get(key) != generation || !active.getAsBoolean() || !source.known(computerId)) return null;
            Model offered = source.offerModel(computerId, pane);
            String model = offered.id;
            if (!active.getAsBoolean() || !source.known(computerId)) return null;
            AnswerStore store = host.store();
            synchronized (store) {
                LinkLanes.Lease old = lanes.lease(computerId, pane);
                AnswerStore.Answer answer = old == null ? null : store.get(old.answerId);
                if (old != null && (answer == null || !Objects.equals(answer.pane, pane)
                        || !answer.state.equals("loading") && !answer.state.equals("answering")
                        || model == null || !Objects.equals(deliveries.get(key) == null ? null : deliveries.get(key).model, model)
                        || deliveries.get(key) == null || deliveries.get(key).failed)) {
                    if (answer != null) {
                        try { store.pause(old.answerId); }
                        catch (AnswerStore.AnswerException failure) {
                            if (!"StateError".equals(failure.kind)) throw failure;
                        }
                    }
                    lanes.drop(computerId, pane, old.id);
                    deliveries.remove(key);
                    old = null;
                }
                if (model == null) return null;
                if (old == null) {
                    answer = source.current(computerId, pane, store);
                    if (answer == null) return null;
                    if (answer.state.equals("loading") || answer.state.equals("answering")) {
                        answer = store.pause(answer.id);
                    }
                    if (answer.state.equals("queued")) return null;
                    if (!answer.state.equals("waiting") && !answer.state.equals("paused")) return error(400, "request");
                }
                if (old != null) lanes.drop(computerId, pane, old.id);
                LinkLanes.Lease lease = lanes.offer(computerId, pane, answer.id);
                byte[] body;
                try {
                    byte[] leaseBytes = LinkProto.unhex(lease.id, LinkProto.LEASE_BYTES);
                    body = pane.equals("gpu")
                            ? LinkProto.work_reply(leaseBytes, model, answer.question, answer.text)
                            : LinkProto.extra_work_reply(leaseBytes, model, answer.question, answer.text);
                    if (old == null) {
                        AnswerStore.Answer started = store.begin(answer.id, pane.equals("gpu") ? null : model, computerId);
                        if (started.state.equals("failed")) {
                            lanes.drop(computerId, pane, lease.id);
                            changed();
                            return null;
                        }
                    }
                } catch (IOException | RuntimeException failure) {
                    lanes.drop(computerId, pane, lease.id);
                    throw failure;
                }
                Delivery delivery = new Delivery(lease, model, clock.getAsDouble());
                deliveries.put(key, delivery);
                return new Result(200, null, body, () -> delivered(computerId, key, pane, delivery, true),
                        () -> delivered(computerId, key, pane, delivery, false), lease, offered.label);
            }
        } finally {
            host.endUse();
        }
    }

    private void delivered(String computerId, String key, String pane, Delivery delivery, boolean success) {
        try {
            lanes.run(pane, () -> {
                synchronized (PlayLinkWork.this) {
                    host.beginUse();
                    try {
                        if (delivery.completed || deliveries.get(key) != delivery
                                || lanes.lease(computerId, pane) != delivery.lease) return null;
                        delivery.completed = true;
                        if (success) delivery.sent = clock.getAsDouble();
                        else {
                            try {
                                AnswerStore store = host.store();
                                synchronized (store) {
                                    AnswerStore.Answer answer = store.get(delivery.lease.answerId);
                                    if (answer != null && computerId.equals(answer.computerId))
                                        store.pause(delivery.lease.answerId);
                                }
                            } catch (AnswerStore.AnswerException failure) {
                                if (!"StateError".equals(failure.kind)) throw failure;
                            } catch (IOException failure) {
                                delivery.failed = true;
                                return null;
                            }
                            lanes.drop(computerId, pane, delivery.lease.id);
                            deliveries.remove(key);
                            notifyAll();
                        }
                    } finally { host.endUse(); }
                }
                return null;
            });
        } catch (LinkLanes.Stopped stopped) {
            synchronized (this) {
                if (!success && !delivery.completed && deliveries.get(key) == delivery
                        && lanes.lease(computerId, pane) == delivery.lease) delivery.failed = true;
            }
        } catch (IOException | AnswerStore.AnswerException ignored) {
            // gpu_link.py _work_reply keeps failed pauses for the next offer.
        }
    }

    private static Result empty() { return new Result(204, null, new byte[0], null, null); }
    private static Result error(int status, String code) {
        return new Result(status, code, LinkProto.error_reply(code), null, null);
    }
}
