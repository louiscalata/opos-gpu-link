// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.function.IntFunction;

/** In-process Play link state shared by the UI and the signed routes. */
final class PlayLinkRuntime implements PlayLinkWork.Source, PlayLinkTick.Source {
    final PairingState pairing;
    final PlayLinkServiceCore core;
    private final AnswerHost host;
    private final PlayLinkText text;
    private final PlayLinkWork work;
    private final DoubleSupplier clock;
    private volatile Runnable leaseChanged = () -> { };

    PlayLinkRuntime(PairingFiles files, AnswerHost host, LinkLanes lanes, DoubleSupplier clock,
                    IntFunction<byte[]> random, String phoneLabel) throws IOException {
        this(PairingState.savedOnly(files.load().computers, files), host, lanes, clock, random, phoneLabel);
    }

    PlayLinkRuntime(PairingState pairing, AnswerHost host, LinkLanes lanes, DoubleSupplier clock,
                    IntFunction<byte[]> random, String phoneLabel) {
        this.host = host;
        this.clock = clock;
        this.pairing = pairing;
        text = new PlayLinkText(host, lanes, clock, true);
        work = new PlayLinkWork(host, this, lanes, clock);
        core = new PlayLinkServiceCore(new PlayLinkServiceCore.Keys() {
            public byte[] find(String id) {
                PairingState.Computer computer = pairing.computer(id);
                return computer == null ? null : computer.key();
            }

            public String label(String id) {
                PairingState.Computer computer = pairing.computer(id);
                return computer == null ? null : computer.label;
            }
        }, clock, random, phoneLabel, work, text, new PlayLinkTick(clock, this));
    }

    @Override public boolean known(String id) { return pairing.computer(id) != null; }

    @Override public String model(String id, String pane) {
        // The main work reply requires the model SHA-256. Status supplies a label only.
        return (String) text.model(id, pane).get("id");
    }

    @Override public PlayLinkWork.Model offerModel(String id, String pane) {
        Map<?, ?> model = text.model(id, pane);
        return new PlayLinkWork.Model((String) model.get("id"), (String) model.get("label"));
    }

    @Override public AnswerStore.Answer current(String id, String pane, AnswerStore store) {
        AnswerStore.Answer answer = store.current(pane);
        if (answer == null) return null;
        if (answer.computerId == null) return answer.text.isEmpty() ? answer : null;
        return id.equals(answer.computerId) ? answer : null;
    }

    boolean ready(String pane) {
        for (PairingState.View.SavedComputer computer : pairing.view().computers) {
            if (core.live(computer.id) && model(computer.id, pane) != null) return true;
        }
        return false;
    }

    void changed() { work.changed(); }

    void onLeaseChanged(Runnable action) { leaseChanged = action; }

    void leaseChanged() { leaseChanged.run(); }

    void cancelled(AnswerStore.Answer answer) {
        text.cancelled(answer);
        work.changed();
        leaseChanged();
    }

    boolean forget(String id) throws IOException {
        if (!pairing.forget(id)) return false;
        core.forget(id);
        leaseChanged();
        return true;
    }

    void tick() throws IOException {
        // A process can stop after removing a pairing but before clearing its unfinished answer.
        host.beginUse();
        try {
            AnswerStore store = host.store();
            for (AnswerStore.Answer answer : store.snapshot().answers) {
                if (answer.computerId != null && !"interrupted".equals(answer.error)
                        && !AnswerStore.FINAL.contains(answer.state)
                        && !known(answer.computerId)) core.forget(answer.computerId);
            }
        } finally { host.endUse(); }
        core.tick();
    }

    boolean hasQueuedOrLeasedTurn() throws IOException {
        var computers = pairing.savedIds();
        if (computers.isEmpty()) return false;
        for (String id : computers) {
            for (String pane : LinkLanes.PANES) {
                if (work.lease(id, pane) != null) return true;
            }
        }
        host.beginUse();
        try {
            for (AnswerStore.Answer answer : host.store().snapshot().answers) {
                if (AnswerStore.PC_PANES.contains(answer.pane)
                        && ("queued".equals(answer.state) || "waiting".equals(answer.state))
                        && (answer.computerId == null && answer.text.isEmpty()
                            || computers.contains(answer.computerId))) return true;
            }
            return false;
        } finally { host.endUse(); }
    }

    long leaseRemainingMillis() {
        double latest = Double.NEGATIVE_INFINITY;
        synchronized (text) {
            for (String id : pairing.savedIds()) {
                for (String pane : LinkLanes.PANES) {
                    Double activity = work.leaseActivity(id, pane);
                    if (activity == null) continue;
                    Double status = text.lastStatus(id, pane);
                    latest = Math.max(latest, status == null ? activity : Math.max(activity, status));
                }
            }
        }
        return Math.max(0, (long) ((latest + PlayLinkTick.LINK_SECONDS - clock.getAsDouble()) * 1000));
    }

    void listenerStopped() throws IOException {
        synchronized (text) { core.resetSessions(); }
        work.invalidate();
        IOException failure = null;
        for (PairingState.View.SavedComputer computer : pairing.view().computers) {
            for (String pane : LinkLanes.PANES) {
                LinkLanes.Lease lease = work.lease(computer.id, pane);
                if (lease == null) continue;
                try { work.pause(computer.id, pane, lease.answerId, work.delivery(computer.id, pane)); }
                catch (IOException error) {
                    if (failure == null) failure = error;
                    else failure.addSuppressed(error);
                }
            }
        }
        if (failure != null) throw failure;
    }

    @Override public List<PlayLinkTick.Computer> computers() {
        List<PlayLinkTick.Computer> result = new ArrayList<>();
        for (PairingState.View.SavedComputer computer : pairing.view().computers) {
            synchronized (text) {
                List<PlayLinkTick.Lane> lanes = new ArrayList<>();
                for (String pane : LinkLanes.PANES) lanes.add(lane(computer.id, pane));
                result.add(new PlayLinkTick.Computer(computer.id, computer.label, lanes,
                        text.displayStatus(computer.id, "gpu")));
            }
        }
        return result;
    }

    private PlayLinkTick.Lane lane(String id, String pane) {
        String model = model(id, pane);
        Map<String, Object> status = text.displayStatus(id, pane);
        Number speed = (Number) status.get("tps");
        AnswerStore.Answer answer = null;
        try {
            AnswerStore.Answer current = host.store().current(pane);
            if (current != null && id.equals(current.computerId)) answer = current;
        } catch (IOException unreadable) {
            // Display and maintenance have no answer data if the store cannot be opened.
        }
        return new PlayLinkTick.Lane(pane, model, "gpu".equals(pane) ? text.leadLabel(id) : offerModel(id, pane).label(),
                (String) status.get("state"), text.lastStatus(id, pane), speed == null ? null : speed.doubleValue(),
                work.delivery(id, pane), answer == null ? null : answer.id, answer == null ? null : answer.state);
    }

    @Override public void pause(String id, String pane, String answerId, PlayLinkTick.Lane expected)
            throws IOException {
        synchronized (text) {
            if (!Objects.equals(expected.lastStatus, text.lastStatus(id, pane))
                    || !Objects.equals(expected.modelId, model(id, pane))) return;
            work.pause(id, pane, answerId, expected.lease);
        }
        leaseChanged();
    }

    Map<String, Object> snapshot() {
        List<Map<String, Object>> computers = new ArrayList<>();
        for (PlayLinkTick.Row row : core.snapshot()) {
            Map<String, Object> view = new LinkedHashMap<>(row.status);
            view.put("id", row.id);
            view.put("label", row.label);
            view.put("live", core.live(row.id));
            view.put("main_live", row.mainLive);
            view.put("lead_label", text.leadLabel(row.id));
            computers.add(view);
        }
        PairingState.View view = pairing.view();
        if (computers.isEmpty() && !view.windowOpen && view.closed == PairingState.Closed.NEVER_OPENED)
            return null;
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("computers", computers);
        link.put("enrol", view.windowOpen ? "open"
                : view.closed == PairingState.Closed.EXPIRED ? "closed" : "idle");
        if (view.code != null && view.slot == PairingState.Slot.SHOWING_CODE) {
            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("code", view.code);
            prompt.put("label", view.reportedLabel);
            prompt.put("request_id", LinkProto.hex(view.requestId()));
            prompt.put("seconds", Math.max(0, (long) Math.ceil(pairing.windowDeadline() / 1000.0
                    - clock.getAsDouble())));
            link.put("pending", prompt);
        }
        // The existing single-row panel can display a computer unambiguously only when there is one.
        link.put("pc", computers.size() == 1 ? computers.get(0) : null);
        return link;
    }

    PlayLinkTick.Model displayModel(String pane) {
        for (PlayLinkTick.Row row : core.snapshot()) {
            for (PlayLinkTick.Model model : row.models) {
                if (model.pane.equals(pane) && !model.id.isEmpty() && core.live(row.id)) return model;
            }
        }
        return null;
    }
}
