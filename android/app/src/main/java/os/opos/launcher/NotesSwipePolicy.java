package os.opos.launcher;

/** Horizontal swipe threshold for deleting a note row. */
final class NotesSwipePolicy {
    static final int THRESHOLD_DP = 80;

    private NotesSwipePolicy() {}

    static boolean shouldDelete(float startX, float endX, float deltaY, float thresholdPx) {
        return startX >= 0f && startX - endX > Math.max(thresholdPx, Math.abs(deltaY));
    }
}
