package os.opos.launcher;

final class SendState {
    enum Decision { ADMITTED, ALREADY_UNRESOLVED, SAVE_FAILED }

    static final class MarkerOwner {
        private long version;

        long admitted() { return ++version; }

        void reset() { version++; }

        boolean owns(long attempt) { return attempt == version; }
    }

    interface Marker {
        boolean unresolved();
        boolean commitUnresolved();
        void restore(boolean previous);
    }

    private boolean notSent;

    Decision admit(Marker marker) {
        boolean previous = marker.unresolved();
        if (previous) {
            notSent = false;
            return Decision.ALREADY_UNRESOLVED;
        }
        if (marker.commitUnresolved()) {
            notSent = false;
            return Decision.ADMITTED;
        }
        marker.restore(previous);
        notSent = true;
        return Decision.SAVE_FAILED;
    }

    boolean notSent() { return notSent; }

    void restore(boolean saved) { notSent = saved; }
}
