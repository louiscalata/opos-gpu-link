package os.opos.launcher;

import java.util.ArrayList;
import java.util.List;

public final class SpanStatsModelTest {
    public static void main(String[] args) {
        SpanStatsModel.Lane streaming = new SpanStatsModel.Lane("Phone", "Streaming…", 312);
        SpanStatsModel.Lane done = new SpanStatsModel.Lane("Computer", "Done", 7);
        List<SpanStatsModel.Lane> lanes = new ArrayList<>(List.of(streaming, done));
        SpanStatsModel model = new SpanStatsModel(2, DeviceLayoutPolicy.LinkState.CONNECTED, lanes);
        lanes.clear();
        check(model.lanes().size() == 2);
        check(model.lanes().get(0).words() == 312);
        check(model.lanes().get(1).words() == 7);
        check(!model.equals(new SpanStatsModel(2, model.linkState(), List.of(
                new SpanStatsModel.Lane("Phone", "Streaming…", 313), done))));
        check(model.equals(new SpanStatsModel(2, model.linkState(), List.of(streaming, done))));
        check(!model.equals(new SpanStatsModel(3, model.linkState(), model.lanes())));
        check(!model.equals(new SpanStatsModel(2, DeviceLayoutPolicy.LinkState.CABLE_OUT, model.lanes())));
        check(!model.equals(new SpanStatsModel(2, model.linkState(), List.of(done))));
        // The stats pane names a finished lane's status; its elapsed time stays on the answer card.
        check(SpanStatsModel.laneStatus("Done · 12.3 s").equals("Done"));
        check(SpanStatsModel.laneStatus("Done · 4.0 s (may include cable pause)").equals("Done"));
        check(SpanStatsModel.laneStatus(AnswerTimingPolicy.DONE_UNMEASURED).equals("Done"));
        check(SpanStatsModel.laneStatus("Done · saved time not available").equals("Done"));
        check(SpanStatsModel.laneStatus(AnswerTimingPolicy.doneLabel(8200L, 0, false, true)).equals("Done"));
        check(SpanStatsModel.laneStatus("Stopped · 3.1 s").equals("Stopped"));
        check(SpanStatsModel.laneStatus("  Done  ").equals("Done"));
        check(SpanStatsModel.laneStatus("Streaming…").equals("Streaming…"));
        check(SpanStatsModel.laneStatus("Paused — cable out").equals("Paused — cable out"));
        check(SpanStatsModel.laneStatus("Doneness check").equals("Doneness check"));
        check(SpanStatsModel.laneStatus(null).isEmpty());
        System.out.println("SpanStatsModelTest: OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
