// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;

/** Display and maintenance state for paired computer lanes; Source returns PairingState save order. */
final class PlayLinkTick {
    // gpu_link.py LINK_SECONDS (line 173), tick (line 989), snapshot (line 1029).
    static final double LINK_SECONDS = 2.5;

    interface Source {
        List<Computer> computers();
        // Atomically compare lane identity with expected before pausing; replacement after
        // lease.sent, lastStatus, or answerId changes must survive.
        void pause(String computerId, String pane, String answerId, Lane expected) throws IOException;
    }

    static final class Lease {
        final LinkLanes.Lease identity;
        final String answerId;
        final String modelId;
        final Double sent;
        final boolean failed;

        Lease(String answerId, String modelId, Double sent, boolean failed) {
            this(answerId, modelId, sent, failed, null);
        }

        Lease(String answerId, String modelId, Double sent, boolean failed, LinkLanes.Lease identity) {
            this.identity = identity;
            this.answerId = answerId;
            this.modelId = modelId;
            this.sent = sent;
            this.failed = failed;
        }
    }

    static final class Lane {
        final String pane;
        final String modelId;
        final String modelLabel;
        final String state;
        final Double lastStatus;
        final Double liveSpeed;
        final Lease lease;
        final String currentAnswerId;
        final String currentState;

        Lane(String pane, String modelId, String modelLabel, String state, Double lastStatus,
             Double liveSpeed, Lease lease, String currentAnswerId, String currentState) {
            if (!LinkLanes.PANES.contains(pane)) throw new IllegalArgumentException("pane");
            this.pane = pane;
            this.modelId = modelId;
            this.modelLabel = modelLabel;
            this.state = state;
            this.lastStatus = lastStatus;
            this.liveSpeed = liveSpeed;
            this.lease = lease;
            this.currentAnswerId = currentAnswerId;
            this.currentState = currentState;
        }
    }

    static final class Computer {
        final String id;
        final String label;
        final Map<String, Lane> lanes;
        final Map<String, Object> status;

        Computer(String id, String label, List<Lane> lanes, Map<String, Object> status) {
            if (id == null || id.isEmpty() || label == null || label.isEmpty())
                throw new IllegalArgumentException("computer identity");
            this.id = id;
            this.label = label;
            Map<String, Lane> copy = new LinkedHashMap<>();
            for (Lane lane : lanes) {
                if (copy.put(lane.pane, lane) != null) throw new IllegalArgumentException("duplicate pane");
            }
            this.lanes = Collections.unmodifiableMap(copy);
            this.status = copyMap(status);
        }
    }

    static final class Row {
        final String id;
        final String label;
        final Map<String, Object> status;
        final boolean mainLive;
        final boolean live;
        final List<Model> models;

        Row(String id, String label, Map<String, Object> status, boolean mainLive,
            boolean live, List<Model> models) {
            this.id = id;
            this.label = label;
            this.status = copyMap(status);
            this.mainLive = mainLive;
            this.live = live;
            this.models = Collections.unmodifiableList(new ArrayList<>(models));
        }
    }

    static final class Model {
        final String pane;
        final String id;
        final String label;
        final boolean live;
        final Double liveSpeed;

        Model(String pane, String id, String label, boolean live, Double liveSpeed) {
            this.pane = pane;
            this.id = id;
            this.label = label;
            this.live = live;
            this.liveSpeed = liveSpeed;
        }
    }

    private final DoubleSupplier clock;
    private final Source source;

    /** clock supplies monotonic seconds, such as elapsedRealtime() / 1000.0. */
    PlayLinkTick(DoubleSupplier clock, Source source) {
        this.clock = clock;
        this.source = source;
    }

    void tick() {
        double now = clock.getAsDouble();
        for (Computer computer : source.computers()) {
            for (String pane : LinkLanes.PANES) {
                Lane lane = computer.lanes.get(pane);
                if (lane == null) continue;
                if (!pane.equals("gpu") && lane.modelId == null && lane.lease == null) continue;
                Lease lease = lane.lease;
                if (lease != null) {
                    Double last = lease.sent;
                    if (last != null && lane.lastStatus != null) last = Math.max(last, lane.lastStatus);
                    boolean stale = !pane.equals("gpu") && lane.modelId == null
                            || lane.modelId != null && !lane.modelId.equals(lease.modelId);
                    if (lease.failed || stale || last != null && now - last >= LINK_SECONDS) {
                        pause(computer.id, pane, lease.answerId, lane);
                    }
                } else if (lane.currentAnswerId != null
                        && ("loading".equals(lane.currentState) || "answering".equals(lane.currentState))) {
                    pause(computer.id, pane, lane.currentAnswerId, lane);
                }
            }
        }
    }

    private void pause(String id, String pane, String answerId, Lane expected) {
        try {
            source.pause(id, pane, answerId, expected);
        } catch (IOException ignored) {
            // gpu_link.py tick retains failed work and continues with other lanes.
        } catch (AnswerStore.AnswerException error) {
            if (!"StateError".equals(error.kind)) throw error;
        }
    }

    List<Row> snapshot() {
        double now = clock.getAsDouble();
        List<Row> rows = new ArrayList<>();
        for (Computer computer : source.computers()) {
            Lane main = computer.lanes.get("gpu");
            boolean mainLive = main != null && recent(now, main.lastStatus);
            boolean live = mainLive;
            List<Model> models = new ArrayList<>();
            for (String pane : LinkLanes.PANES) {
                if (pane.equals("gpu")) continue;
                Lane lane = computer.lanes.get(pane);
                if (lane == null) continue;
                if (recent(now, lane.lastStatus)) live = true;
                if (lane.modelId == null && lane.currentAnswerId == null) continue;
                models.add(new Model(pane, lane.modelId == null ? "" : lane.modelId,
                        lane.modelLabel, lane.modelId != null && recent(now, lane.lastStatus)
                                && !"error".equals(lane.state) && !"loading".equals(lane.state),
                        lane.liveSpeed));
            }
            Map<String, Object> status = new LinkedHashMap<>();
            for (String key : Arrays.asList("state", "gpu", "copied", "total", "error")) {
                status.put(key, computer.status.get(key));
            }
            rows.add(new Row(computer.id, computer.label, status, mainLive, live, models));
        }
        return Collections.unmodifiableList(rows);
    }

    private static boolean recent(double now, Double when) {
        return when != null && now - when < LINK_SECONDS;
    }

    private static Map<String, Object> copyMap(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet())
            result.put(entry.getKey(), copyValue(entry.getValue()));
        return Collections.unmodifiableMap(result);
    }

    // Source status values must be maps, lists, or immutable values.
    private static Object copyValue(Object value) {
        if (value instanceof Map<?, ?>) {
            Map<Object, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
                result.put(entry.getKey(), copyValue(entry.getValue()));
            return Collections.unmodifiableMap(result);
        }
        if (value instanceof List<?>) {
            List<Object> result = new ArrayList<>();
            for (Object item : (List<?>) value) result.add(copyValue(item));
            return Collections.unmodifiableList(result);
        }
        return value;
    }
}
