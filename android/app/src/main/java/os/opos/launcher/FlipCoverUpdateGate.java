package os.opos.launcher;

/** Defers cover measurement until all parts of a snapshot have been applied. */
final class FlipCoverUpdateGate {
    private boolean applyingSnapshot;

    boolean allowsRefresh() { return !applyingSnapshot; }

    void applySnapshot(Runnable apply, Runnable updateControls, Runnable updateCover) {
        applyingSnapshot = true;
        try {
            apply.run();
        } finally {
            applyingSnapshot = false;
        }
        updateControls.run();
        updateCover.run();
    }
}
