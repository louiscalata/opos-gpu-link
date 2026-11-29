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
     * A card growing below the anchor leaves the scroll position alone, and a reader
     * at the top stays at the top.
     */
    static int adjust(int oldScrollY, int oldAnchorTop, int newAnchorTop, int maxScroll) {
        if (oldScrollY <= 0) return 0;
        int next = oldScrollY + (newAnchorTop - oldAnchorTop);
        if (next < 0) return 0;
        if (maxScroll < 0) maxScroll = 0;
        if (next > maxScroll) return maxScroll;
        return next;
    }

    /**
     * A page position that would cut through the device band at the top of the page moves
     * to the nearer of the page top and the band's bottom, so the band is shown whole or not at all.
     * Halfway through the band goes to the bottom. The bottom is used only when the page
     * can scroll that far.
     */
    static int clearOfBand(int scrollY, int bandBottom, int maxScroll) {
        if (scrollY <= 0) return 0;
        if (scrollY >= bandBottom) return scrollY;
        return scrollY * 2 < bandBottom || bandBottom > maxScroll ? 0 : bandBottom;
    }

    /** The page position a restore left, so its later passes stand aside once the reader moves the page. */
    static final class Placement {
        private int placed = -1;

        boolean readerMoved(int scrollY) {
            return placed >= 0 && scrollY != placed;
        }

        void placed(int scrollY) {
            placed = scrollY;
        }
    }
}
