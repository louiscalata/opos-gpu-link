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
    interface PollWait {
        void await(Object monitor, long nanos) throws InterruptedException;
    }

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
        boolean completed;
        volatile boolean failed;

        Delivery(LinkLanes.Lease lease, String model) {
            this.lease = lease;
            this.model = model;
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

    String model(String computerId, String pane) { return source.model(computerId, pane); }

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

    Result work(String computerId, String pane, int wait) {
        if (computerId == null || computerId.isEmpty() || !LinkLanes.PANES.contains(pane)
                || wait < 0 || wait > 20) return error(400, "request"); // gpu_link_proto.py _WORK, _LANE_WORK
        if (!source.known(computerId)) return new Result(401, null, new byte[0], null, null);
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
                result = lanes.run(pane, () -> offer(computerId, pane, key, generation));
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

    private synchronized Result offer(String computerId, String pane, String key, long generation) throws IOException {
        if (polls.get(key) != generation || !source.known(computerId)) return null;
        host.beginUse();
        try {
            if (polls.get(key) != generation || !source.known(computerId)) return null;
            String model = source.model(computerId, pane);
            AnswerStore store = host.store();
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
                    AnswerStore.Answer started = store.begin(answer.id, pane.equals("gpu") ? null : model);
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
            Delivery delivery = new Delivery(lease, model);
            deliveries.put(key, delivery);
            return new Result(200, null, body, () -> delivered(computerId, key, pane, delivery, true),
                    () -> delivered(computerId, key, pane, delivery, false), lease, model);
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
                        if (!success) {
                            try {
                                host.store().pause(delivery.lease.answerId);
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
