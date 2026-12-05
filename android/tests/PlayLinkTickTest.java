package os.opos.launcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class PlayLinkTickTest {
    private static final class Fake implements PlayLinkTick.Source {
        final List<PlayLinkTick.Computer> computers = new ArrayList<>();
        final List<String> paused = new ArrayList<>();
        final List<String> checked = new ArrayList<>();
        String fail;

        @Override public List<PlayLinkTick.Computer> computers() { return computers; }
        @Override public void pause(String id, String pane, String answer) throws IOException {
            String call = id + ":" + pane + ":" + answer;
            paused.add(call);
            if (call.equals(fail)) throw new IOException("write");
        }
        @Override public void checkModel(String id) { checked.add(id); }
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
        equal(List.of("a", "b"), fake.checked);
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
        System.out.println("PlayLinkTickTest: OK");
    }
}
