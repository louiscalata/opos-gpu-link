package os.opos.launcher;

/** Tracks which responses can update the UI across USB changes and activity recreation. */
final class CableSnapshotState {
    private Boolean connected;
    private long generation;

    boolean observe(Boolean observed) {
        if (observed == null || observed.equals(connected)) return false;
        connected = observed;
        invalidate();
        return true;
    }

    void invalidate() { generation++; }

    long generation() { return generation; }

    boolean accepts(long captured) { return generation == captured; }
}
