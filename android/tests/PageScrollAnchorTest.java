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

        PageScrollAnchor.Restore movedBeforeFirst = new PageScrollAnchor.Restore(300, false);
        equal(PageScrollAnchor.Restore.SKIP,
                movedBeforeFirst.next(340, 300, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                movedBeforeFirst.next(300, 300, 32, true, true));

        PageScrollAnchor.Restore layoutClamped = new PageScrollAnchor.Restore(300, false);
        layoutClamped.layoutScrolled(300, 240);
        equal(220, layoutClamped.next(240, 220, 32, true, true));
        layoutClamped.layoutScrolled(220, 200);
        equal(180, layoutClamped.next(200, 180, 32, true, true));
        // The reader reaching the new end of a shorter page is not a layout clamp.
        equal(PageScrollAnchor.Restore.SKIP,
                new PageScrollAnchor.Restore(300, false)
                        .next(240, 220, 32, true, true));
        PageScrollAnchor.Restore movedBeforeClamp = new PageScrollAnchor.Restore(300, false);
        movedBeforeClamp.layoutScrolled(280, 240);
        equal(PageScrollAnchor.Restore.SKIP,
                movedBeforeClamp.next(240, 220, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                new PageScrollAnchor.Restore(300, false)
                        .next(239, 220, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                new PageScrollAnchor.Restore(200, false)
                        .next(240, 220, 32, true, true));

        PageScrollAnchor.Restore movedAfterFirst = new PageScrollAnchor.Restore(0, false);
        equal(0, movedAfterFirst.next(0, 0, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                movedAfterFirst.next(120, 0, 32, true, true));

        PageScrollAnchor.Restore still = new PageScrollAnchor.Restore(300, false);
        equal(340, still.next(300, 340, 32, true, true));
        equal(360, still.next(340, 360, 32, true, true));

        PageScrollAnchor.Restore clamped = new PageScrollAnchor.Restore(300, false);
        equal(340, clamped.next(300, 340, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                clamped.next(280, 340, 32, true, true));

        PageScrollAnchor.Restore jumpedToTop = new PageScrollAnchor.Restore(300, false);
        equal(300, jumpedToTop.next(300, 300, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                jumpedToTop.next(0, 300, 32, true, true));

        equal(300, new PageScrollAnchor.Restore(300, false)
                .next(300, 300, 32, true, true));
        PageScrollAnchor.Restore repeatSubmission = new PageScrollAnchor.Restore(300, true);
        equal(32, repeatSubmission.next(340, 300, 32, true, true));
        equal(32, repeatSubmission.next(32, 300, 32, true, true));
        equal(PageScrollAnchor.Restore.SKIP,
                repeatSubmission.next(120, 300, 32, true, true));
        equal(300, new PageScrollAnchor.Restore(300, true)
                .next(300, 300, 32, false, true));
        System.out.println("PageScrollAnchorTest: OK");
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
