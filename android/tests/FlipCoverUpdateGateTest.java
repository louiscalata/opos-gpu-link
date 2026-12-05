package os.opos.launcher;

public final class FlipCoverUpdateGateTest {
    public static void main(String[] args) {
        FlipCoverUpdateGate gate = new FlipCoverUpdateGate();
        int[] budgets = {0};
        int[] steps = {0};
        Runnable refresh = () -> {
            if (gate.allowsRefresh()) budgets[0]++;
        };
        gate.applySnapshot(() -> {
            if (++steps[0] != 1) throw new AssertionError("Snapshot order changed");
            refresh.run();
            if (++steps[0] != 2) throw new AssertionError("Retry was not applied");
            refresh.run();
            if (++steps[0] != 3) throw new AssertionError("Status was not applied");
            refresh.run();
        }, () -> {
            if (++steps[0] != 4) throw new AssertionError("Controls updated before status");
        }, () -> {
            if (steps[0] != 4) throw new AssertionError("Cover updated before controls");
            refresh.run();
        });
        if (budgets[0] != 1) throw new AssertionError("Cover budgeted " + budgets[0] + " times");
        System.out.println("FlipCoverUpdateGateTest: OK");
    }
}
