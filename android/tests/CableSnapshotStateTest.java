package os.opos.launcher;

public final class CableSnapshotStateTest {
    public static void main(String[] args) {
        CableSnapshotState cable = new CableSnapshotState();
        cable.observe(true);
        long action = cable.generation();
        if (cable.observe(true) || !cable.accepts(action)) throw new AssertionError();
        cable.observe(false);
        cable.observe(true);
        if (cable.accepts(action)) throw new AssertionError("Pre-replug action snapshot accepted");
        long poll = cable.generation();
        if (!cable.accepts(poll)) throw new AssertionError("Fresh poll rejected");
        cable.invalidate();
        if (cable.accepts(poll)) throw new AssertionError("Stopped activity's snapshot accepted");
        System.out.println("CableSnapshotStateTest: OK");
    }
}
