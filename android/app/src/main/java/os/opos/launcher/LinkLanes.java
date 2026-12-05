// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The computer lanes that run answers: the lead lane {@code gpu} and the extra lanes {@code g1} to
 * {@code g3}, each with at most one lease, as phone-service {@code gpu_link.LinkService} keeps them.
 * Check again stops and resumes them. Nothing runs lane work yet: the work, text and status routes come
 * in later pieces, and every lane write they make must go through {@link #run} so {@link #stop} can wait
 * for it before the files are scanned. A lane that is still busy when the wait ends was never stopped:
 * it keeps its lease and its call, and {@link #resume} leaves it alone.
 */
final class LinkLanes implements AnswerHost.Lanes {
    static final List<String> PANES = Collections.unmodifiableList(Arrays.asList("gpu", "g1", "g2", "g3"));
    /** How long {@link #stop} waits for lane calls in flight; they are short local store writes. */
    static final long STOP_MILLIS = 2000;

    interface Call<T> {
        T run() throws IOException;
    }

    /** One answer handed to the computer on one lane. */
    static final class Lease {
        final String id;
        final String answerId;

        Lease(String id, String answerId) {
            this.id = id;
            this.answerId = answerId;
        }
    }

    /** A lane call or offer refused because the lane is stopped. */
    static final class Stopped extends IOException {
        Stopped(String pane) {
            super("lane stopped: " + pane);
        }
    }

    private static final class Lane {
        boolean stopped;
        int busy;
        final Map<String, Lease> leases = new LinkedHashMap<>();
    }

    private final Map<String, Lane> lanes = new LinkedHashMap<>();
    private final Supplier<String> leaseIds;
    private final long stopNanos;

    LinkLanes(Supplier<String> leaseIds) {
        this(leaseIds, STOP_MILLIS);
    }

    LinkLanes(Supplier<String> leaseIds, long stopMillis) {
        this.leaseIds = leaseIds;
        this.stopNanos = TimeUnit.MILLISECONDS.toNanos(stopMillis);
        for (String pane : PANES) lanes.put(pane, new Lane());
    }

    /**
     * Run one lane call. A stopped lane refuses it; {@link #stop} waits for calls already running. Calls must
     * not nest: a call that runs another lane call is refused partway through while a stop waits.
     */
    <T> T run(String pane, Call<T> call) throws IOException {
        Lane lane = lane(pane);
        synchronized (this) {
            if (lane.stopped) throw new Stopped(pane);
            lane.busy++;
        }
        try {
            return call.run();
        } finally {
            synchronized (this) {
                lane.busy--;
                notifyAll();
            }
        }
    }

    /**
     * The lane's one lease, made for {@code answerId} if the lane has none. The id source must be
     * thread-safe: it is asked on every offer, outside the lock, even when no lease is made.
     */
    Lease offer(String pane, String answerId) throws Stopped {
        return offer("", pane, answerId);
    }

    Lease offer(String computerId, String pane, String answerId) throws Stopped {
        Lane lane = lane(pane);
        // The id is made outside the lock, so a slow id source cannot hold up stop.
        String id = leaseIds.get();
        synchronized (this) {
            if (lane.stopped) throw new Stopped(pane);
            if (!lane.leases.containsKey(computerId)) lane.leases.put(computerId, new Lease(id, answerId));
            return lane.leases.get(computerId);
        }
    }

    synchronized Lease lease(String pane) {
        return lease("", pane);
    }

    synchronized Lease lease(String computerId, String pane) {
        return lane(pane).leases.get(computerId);
    }

    /** End the lease if it is still the lane's; returns whether it was. */
    synchronized boolean drop(String pane, String leaseId) {
        return drop("", pane, leaseId);
    }

    synchronized boolean drop(String computerId, String pane, String leaseId) {
        Lane lane = lane(pane);
        Lease lease = lane.leases.get(computerId);
        if (lease == null || !lease.id.equals(leaseId)) return false;
        lane.leases.remove(computerId);
        return true;
    }

    /**
     * Refuse new calls and offers on every lane and wait, up to {@link #STOP_MILLIS}, for calls in flight.
     * Stop does not end leases (a computer may still end its own with {@link #drop}); {@link #resume} ends
     * them only if the store was replaced. Lanes still busy at the deadline go back to running, and stop
     * fails, so Check again does not scan. An interrupted stop fails the same way.
     */
    @Override
    public void stop() throws IOException {
        long deadline = System.nanoTime() + stopNanos;
        synchronized (this) {
            for (Lane lane : lanes.values()) lane.stopped = true;
            try {
                while (busy()) {
                    long left = deadline - System.nanoTime();
                    if (left <= 0) break;
                    TimeUnit.NANOSECONDS.timedWait(this, left);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                keepBusyLanesRunning();
                throw new IOException("interrupted while stopping lanes", interrupted);
            }
            List<String> running = keepBusyLanesRunning();
            if (!running.isEmpty()) throw new IOException("lanes still busy: " + running);
        }
    }

    /**
     * Start stopped lanes again; lanes that never stopped are left as they are. A replaced store means
     * the scan has recovered every answer, so the old leases end, as they do when the phone service
     * restarts. Calling it again changes nothing.
     */
    @Override
    public synchronized void resume(boolean replaced) {
        for (Lane lane : lanes.values()) {
            if (!lane.stopped) continue;
            lane.stopped = false;
            if (replaced) lane.leases.clear();
        }
    }

    private boolean busy() {
        for (Lane lane : lanes.values()) {
            if (lane.busy > 0) return true;
        }
        return false;
    }

    private List<String> keepBusyLanesRunning() {
        List<String> running = new ArrayList<>();
        for (Map.Entry<String, Lane> entry : lanes.entrySet()) {
            if (entry.getValue().busy > 0) {
                entry.getValue().stopped = false;
                running.add(entry.getKey());
            }
        }
        return running;
    }

    private Lane lane(String pane) {
        Lane lane = lanes.get(pane);
        if (lane == null) throw new IllegalArgumentException("pane " + pane);
        return lane;
    }
}
