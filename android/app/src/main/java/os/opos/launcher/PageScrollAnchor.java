package os.opos.launcher;

import java.util.function.Function;

/** Preserves a card position across page updates and keeps the device band whole. */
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
     * A page position that would cut through the device band at the top of the page moves
     * to the nearer of the page top and the band's bottom, so the band is shown whole or not at all.
     * Halfway through the band goes to the bottom. A page too short to scroll the band away
     * stays where the reader left it, so its last lines remain reachable.
     */
    static int clearOfBand(int scrollY, int bandBottom, int maxScroll) {
        if (scrollY <= 0) return 0;
        if (scrollY >= bandBottom || bandBottom > maxScroll) return scrollY;
        return scrollY * 2 < bandBottom ? 0 : bandBottom;
    }

    static final class Position {
        private final String key;
        private final int scrollY;
        private final int top;
        private final int height;

        Position(String key, int scrollY, int top, int height) {
            this.key = key;
            this.scrollY = scrollY;
            this.top = top;
            this.height = height;
        }

        int scrollY() {
            return scrollY;
        }

        <T> T resolve(Function<String, T> findCard) {
            return key == null ? null : findCard.apply(key);
        }

        /** Restores the card offset, scaling it when a new layout changes the card height. */
        int target(int newTop, int newHeight, int max, boolean reflow) {
            if (scrollY <= 0) return 0;
            int offset = scrollY - top;
            if (reflow && height > 0 && offset > 0 && offset <= height) {
                offset = Math.round((float) offset / height * newHeight);
            }
            return Math.max(0, Math.min(max, newTop + offset));
        }
    }

    /** The reader's finger and the newest restore: no band snap under a finger, no stale restore. */
    static final class Reader {
        private boolean touching;
        private int restore;

        void touch(boolean down) {
            touching = down;
        }

        /** A scroll under a finger waits for the release before the band settles. */
        boolean settles() {
            return !touching;
        }

        /** Starts a restore, superseding every earlier one. */
        int nextRestore() {
            return ++restore;
        }

        boolean superseded(int started) {
            return started != restore;
        }

        /** Where a restore puts the page. Under a finger the band snap waits for the release. */
        int target(Position anchor, int newTop, int newHeight, int max, int bandBottom,
                   boolean reflow) {
            int next = anchor.target(newTop, newHeight, max, reflow);
            return touching ? next : clearOfBand(next, bandBottom, max);
        }
    }

    /** Skips a later restore pass if the scroll position has changed. */
    static final class Placement {
        private int placed = -1;

        boolean positionChanged(int scrollY) {
            return placed >= 0 && scrollY != placed;
        }

        void placed(int scrollY) {
            placed = scrollY;
        }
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
            this(capturedY, revealHeadline, capturedY);
        }

        Restore(int capturedY, boolean revealHeadline, int initialY) {
            this.capturedY = capturedY;
            this.revealHeadline = revealHeadline;
            expectedY = initialY;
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
