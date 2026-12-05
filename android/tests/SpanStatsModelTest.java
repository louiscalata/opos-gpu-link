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
        System.out.println("SpanStatsModelTest: OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
