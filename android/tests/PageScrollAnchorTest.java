package os.opos.launcher;

public final class PageScrollAnchorTest {
    public static void main(String[] args) {
        int[] bottoms = {200, 500, 900};
        equal(0, PageScrollAnchor.pickAnchorIndex(0, bottoms));
        equal(0, PageScrollAnchor.pickAnchorIndex(199, bottoms));
        equal(1, PageScrollAnchor.pickAnchorIndex(200, bottoms));
        equal(2, PageScrollAnchor.pickAnchorIndex(500, bottoms));
        equal(2, PageScrollAnchor.pickAnchorIndex(800, bottoms));
        equal(2, PageScrollAnchor.pickAnchorIndex(2000, bottoms));
        equal(0, PageScrollAnchor.pickAnchorIndex(0, new int[0]));

        // Growing a card below the viewport top does not move the page.
        equal(100, PageScrollAnchor.adjust(100, 400, 400, 800));
        // A card above the anchor growing by 80 px keeps the same line in view.
        equal(180, PageScrollAnchor.adjust(100, 400, 480, 800));
        // Shrinking a card above pulls the page up, but not past the top.
        equal(0, PageScrollAnchor.adjust(20, 400, 300, 800));
        // Never past the end.
        equal(500, PageScrollAnchor.adjust(400, 100, 300, 500));
        equal(0, PageScrollAnchor.adjust(0, 0, 0, 0));

        // Snapshot at 0: the first restore puts the page at 0. The reader then scrolls to 120,
        // and the delayed restore leaves them there.
        PageScrollAnchor.Restore moved = new PageScrollAnchor.Restore(0, false);
        equal(0, moved.next(0, 0, 32, true, true));
        equal(-1, moved.next(120, 0, 32, true, true));

        // Nobody scrolls between the two restores: both apply the anchored position.
        PageScrollAnchor.Restore still = new PageScrollAnchor.Restore(300, false);
        equal(340, still.next(300, 340, 32, true, true));
        equal(360, still.next(340, 360, 32, true, true));

        // A reader at 300 past an unchanged headline at 32 keeps their place on the cover.
        equal(300, new PageScrollAnchor.Restore(300, false).next(32, 300, 32, true, true));

        // A new headline was scrolled into view (32) before the restore: the restore keeps it
        // there instead of returning to the old position 300.
        PageScrollAnchor.Restore asked = new PageScrollAnchor.Restore(300, true);
        equal(32, asked.next(32, 300, 32, true, true));
        equal(32, asked.next(32, 300, 32, true, true));
        // Off the cover, nothing is pinned to the headline.
        equal(300, new PageScrollAnchor.Restore(300, true).next(32, 300, 32, false, true));
        System.out.println("PageScrollAnchorTest: OK");
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
