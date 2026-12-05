package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PlayLinkTickTest {
    private static final class Fake implements PlayLinkTick.Source {
        final List<PlayLinkTick.Computer> computers = new ArrayList<>();
        final List<String> paused = new ArrayList<>();
        final List<String> skipped = new ArrayList<>();
        final Map<String, PlayLinkTick.Lane> observed = new LinkedHashMap<>();
        final Map<String, PlayLinkTick.Lane> current = new LinkedHashMap<>();
        String fail;
        String stateFail;
        String renew;

        @Override public List<PlayLinkTick.Computer> computers() {
            current.clear();
            for (PlayLinkTick.Computer computer : computers)
                for (PlayLinkTick.Lane lane : computer.lanes.values())
                    current.put(computer.id + ":" + lane.pane, lane);
            observed.clear();
            observed.putAll(current);
            if (renew != null) {
                PlayLinkTick.Lane old = current.get(renew);
                current.put(renew, lane(old.pane, old.modelId, old.state, 10.0,
                        new PlayLinkTick.Lease(old.lease.answerId, old.lease.modelId, 10.0, false),
                        old.currentAnswerId, old.currentState));
            }
            return computers;
        }
        @Override public void pause(String id, String pane, String answer, PlayLinkTick.Lane expected) throws IOException {
            String call = id + ":" + pane + ":" + answer;
            if (expected != observed.get(id + ":" + pane))
                throw new AssertionError("wrong expected lane: " + call);
            if (expected != current.get(id + ":" + pane)) {
                skipped.add(call);
                return;
            }
            paused.add(call);
            if (call.equals(fail)) throw new IOException("write");
            if (call.equals(stateFail)) throw new AnswerStore.AnswerException("StateError", "pause");
        }
    }

    private static PlayLinkTick.Lane lane(String pane, String model, String state, Double status,
            PlayLinkTick.Lease lease, String current, String currentState) {
        return new PlayLinkTick.Lane(pane, model, model, state, status, 12.0, lease, current, currentState);
    }

    private static PlayLinkTick.Computer computer(String id, PlayLinkTick.Lane... lanes) {
        return new PlayLinkTick.Computer(id, id + " label", List.of(lanes),
                Map.of("state", "ready", "gpu", "GPU", "copied", 1, "total", 2));
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " got " + actual);
    }

    public static void main(String[] args) {
        Fake fake = new Fake();
        double[] now = {10};
        PlayLinkTick tick = new PlayLinkTick(() -> now[0], fake);
        fake.computers.add(computer("a",
                lane("gpu", "new", "ready", 9.0, new PlayLinkTick.Lease("a1", "old", 9.0, false), null, null),
                lane("g1", "extra", "ready", 9.0, new PlayLinkTick.Lease("a2", "extra", 6.0, false), null, null),
                lane("g2", "extra", "ready", null, new PlayLinkTick.Lease("a3", "extra", null, true), null, null),
                lane("g3", "extra", "loading", null, null, "a4", "loading")));
        fake.computers.add(computer("b", lane("gpu", "same", "ready", 9.0,
                new PlayLinkTick.Lease("b1", "same", 7.5, false), null, null)));
        fake.fail = "a:gpu:a1";
        tick.tick();
        equal(List.of("a:gpu:a1", "a:g2:a3", "a:g3:a4"), fake.paused);
        now[0] = 11.5;
        tick.tick();
        if (!fake.paused.contains("a:g1:a2") || !fake.paused.contains("b:gpu:b1"))
            throw new AssertionError("status expiry pauses each computer independently");
        List<PlayLinkTick.Row> rows = tick.snapshot();
        equal(List.of("a", "b"), rows.stream().map(row -> row.id).toList());
        equal("a label", rows.get(0).label);
        equal(List.of("g1", "g2", "g3"), rows.get(0).models.stream().map(model -> model.pane).toList());
        if (rows.get(0).mainLive || rows.get(1).live || rows.get(0).models.get(2).live)
            throw new AssertionError("expired or loading status is not live");
        now[0] = 10;
        rows = tick.snapshot();
        if (!rows.get(0).mainLive || !rows.get(0).live || !rows.get(0).models.get(0).live)
            throw new AssertionError("fresh status is live");
        if (rows.get(0).status.containsKey("key") || rows.get(0).status.containsKey("lease"))
            throw new AssertionError("snapshot exposes private state");
        Fake rules = new Fake();
        PlayLinkTick ruleTick = new PlayLinkTick(() -> 10, rules);
        rules.computers.add(computer("a", lane("g1", null, "ready", 9.0, null, "skip", "answering"),
                lane("g2", "m", "ready", 9.0, null, "pause", "answering")));
        rules.computers.add(computer("b", lane("gpu", "m", "ready", 9.0,
                new PlayLinkTick.Lease("renewed", "old", 9.0, false), null, null),
                lane("g1", "m", "ready", 9.0, null, "after", "loading")));
        rules.renew = "b:gpu";
        rules.stateFail = "a:g2:pause";
        ruleTick.tick();
        equal(List.of("a:g2:pause", "b:g1:after"), rules.paused);
        equal(List.of("b:gpu:renewed"), rules.skipped);
        Map<String, Object> gpu = new LinkedHashMap<>();
        List<Object> devices = new ArrayList<>(List.of("GPU"));
        gpu.put("devices", devices);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("gpu", gpu);
        status.put("key", "secret");
        status.put("lease", "secret");
        Fake display = new Fake();
        display.computers.add(new PlayLinkTick.Computer("c", "computer", List.of(), status));
        display.computers.add(computer("d", lane("g1", "m", "loading", 9.0, null, null, null),
                lane("g2", "m", "error", 9.0, null, null, null),
                lane("g3", null, "ready", 9.0, null, "active", "answering")));
        List<PlayLinkTick.Row> displayRows = new PlayLinkTick(() -> 10, display).snapshot();
        equal("computer", displayRows.get(0).label);
        equal(gpu, displayRows.get(0).status.get("gpu"));
        if (displayRows.get(0).mainLive || displayRows.get(0).status.containsKey("key")
                || displayRows.get(0).status.containsKey("lease")) throw new AssertionError("display fields");
        devices.add("changed");
        equal(List.of("GPU"), ((Map<?, ?>) displayRows.get(0).status.get("gpu")).get("devices"));
        try {
            ((List<?>) ((Map<?, ?>) displayRows.get(0).status.get("gpu")).get("devices")).clear();
            throw new AssertionError("mutable snapshot");
        } catch (UnsupportedOperationException expected) { }
        for (PlayLinkTick.Model model : displayRows.get(1).models)
            if (model.live) throw new AssertionError("loading, error or unadvertised model is live");
        equal("", displayRows.get(1).models.get(2).id);
        System.out.println("PlayLinkTickTest: OK");
    }
}
