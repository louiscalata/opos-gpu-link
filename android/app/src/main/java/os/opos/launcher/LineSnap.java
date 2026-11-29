package os.opos.launcher;

/** Snaps a scroll position to the top of a whole answer line. */
final class LineSnap {
    private LineSnap() {}

    static int snapTop(int scrollY, int[] lineTops) {
        if (lineTops == null || lineTops.length == 0 || scrollY <= 0) return 0;
        int low = 0;
        int high = lineTops.length - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (lineTops[mid] <= scrollY) low = mid + 1;
            else high = mid - 1;
        }
        return Math.max(0, lineTops[Math.max(0, high)]);
    }
}
