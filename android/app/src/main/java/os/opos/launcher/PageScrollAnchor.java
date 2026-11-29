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
     * Halfway through the band goes to the bottom. The bottom is used only when the page
     * can scroll that far.
     */
    static int clearOfBand(int scrollY, int bandBottom, int maxScroll) {
        if (scrollY <= 0) return 0;
        if (scrollY >= bandBottom) return scrollY;
        return scrollY * 2 < bandBottom || bandBottom > maxScroll ? 0 : bandBottom;
    }

    static int settledTarget(int scrollY, int bandBottom, int maxScroll, boolean touching) {
        return touching ? scrollY : clearOfBand(scrollY, bandBottom, maxScroll);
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

        <T> T resolve(Function<String, T> findCard) {
            return key == null ? null : findCard.apply(key);
        }

        /** Restores the card offset, scaling it when a new layout changes the card height. */
        int target(int newTop, int newHeight, int max, int bandBottom, boolean reflow) {
            if (scrollY <= 0) return 0;
            int offset = scrollY - top;
            if (reflow && height > 0 && offset > 0 && offset <= height) {
                offset = Math.round((float) offset / height * newHeight);
            }
            int next = Math.max(0, Math.min(max, newTop + offset));
            return clearOfBand(next, bandBottom, max);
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
}
