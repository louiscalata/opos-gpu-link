package os.opos.launcher;

/**
 * Keeps the page's visible content still while a lane card above the viewport grows
 * during streaming. Host-testable; no Android types.
 */
final class PageScrollAnchor {
    private PageScrollAnchor() {}

    /**
     * Index of the first card whose bottom is below the current scroll position
     * (the first card that still has pixels in or below the viewport top). If
     * every card sits above the viewport, the last card is used.
     */
    static int pickAnchorIndex(int scrollY, int[] bottoms) {
        if (bottoms == null || bottoms.length == 0) return 0;
        for (int i = 0; i < bottoms.length; i++) {
            if (bottoms[i] > scrollY) return i;
        }
        return bottoms.length - 1;
    }

    /**
     * New scrollY after the anchored card's top moves by {@code newTop - oldTop}.
     * A card growing below the anchor leaves the scroll position alone.
     */
    static int adjust(int oldScrollY, int oldAnchorTop, int newAnchorTop, int maxScroll) {
        int next = oldScrollY + (newAnchorTop - oldAnchorTop);
        if (next < 0) return 0;
        if (maxScroll < 0) maxScroll = 0;
        if (next > maxScroll) return maxScroll;
        return next;
    }

    /**
     * One snapshot's restore, run after the render and again after the cards grow. A new cover
     * headline is brought into view; otherwise a reader scrolled past the headline stays there.
     * The second run leaves the page alone if the reader scrolled after the first.
     */
    static final class Restore {
        private final int readerScrollY;
        private int restoredY = -1;

        Restore(int readerScrollY, boolean newHeadline) {
            this.readerScrollY = newHeadline ? 0 : readerScrollY;
        }

        /** The scroll position to apply, or -1 to leave the page where the reader put it. */
        int next(int scrollY, int anchoredY, int headlineTop, boolean cover, boolean headlineShown) {
            if (restoredY >= 0 && scrollY != restoredY) return -1;
            restoredY = CoverScreenPolicy.keepHeadlineVisible(anchoredY, readerScrollY,
                    headlineTop, cover, headlineShown);
            return restoredY;
        }
    }
}
