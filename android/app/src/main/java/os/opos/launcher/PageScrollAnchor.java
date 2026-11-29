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

    /** Holds the scroll target across one snapshot's immediate and delayed callbacks. */
    static final class Restore {
        /** Leave the page where the reader moved it. */
        static final int SKIP = -1;

        private final int capturedY;
        private final boolean revealHeadline;
        private boolean first = true;
        private int expectedY;

        Restore(int capturedY, boolean revealHeadline) {
            this.capturedY = capturedY;
            this.revealHeadline = revealHeadline;
            expectedY = capturedY;
        }

        /** A layout pass, not the reader, moved the page from {@code oldY} to {@code y}. */
        void layoutScrolled(int oldY, int y) {
            if (oldY == expectedY) expectedY = y;
        }

        int next(int scrollY, int anchoredY, int headlineTop,
                 boolean cover, boolean headlineShown) {
            boolean reveal = revealHeadline && cover && headlineShown;
            boolean revealNow = first && reveal;
            boolean moved = scrollY != expectedY;
            first = false;
            if (moved && !revealNow) {
                expectedY = SKIP;
                return SKIP;
            }
            expectedY = CoverScreenPolicy.keepHeadlineVisible(anchoredY, reveal ? 0 : capturedY,
                    headlineTop, cover, headlineShown);
            return expectedY;
        }
    }
}
