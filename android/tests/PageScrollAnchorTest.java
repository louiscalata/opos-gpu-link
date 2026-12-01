package os.opos.launcher;

import java.util.Map;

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
        PageScrollAnchor.Reader reader = new PageScrollAnchor.Reader();
        PageScrollAnchor.Position streaming = new PageScrollAnchor.Position("gpu", 100, 400, 300);
        equal(100, reader.target(streaming, 400, 300, 800, 0, false));
        equal(180, reader.target(streaming, 480, 300, 800, 0, false));
        equal(0, reader.target(streaming, 250, 300, 800, 0, false));

        PageScrollAnchor.Position top = new PageScrollAnchor.Position("gpu", 0, 400, 300);
        equal(0, reader.target(top, 480, 300, 800, 240, false));

        PageScrollAnchor.Position folded = new PageScrollAnchor.Position("gpu", 550, 400, 300);
        PageScrollAnchor.Restore rebuilt = new PageScrollAnchor.Restore(folded.scrollY(), false, 0);
        equal(800, rebuilt.next(0, 800, 0, false, true));
        equal(PageScrollAnchor.Restore.SKIP, rebuilt.next(820, 801, 0, false, true));
        Map<String, Integer> coverTops = Map.of("phone", 270, "gpu", 500);
        equal(500, folded.resolve(coverTops::get).intValue());
        equal(true, folded.resolve(Map.of("phone", 270)::get) == null);
        equal(800, reader.target(folded, folded.resolve(coverTops::get), 600, 1200, 240, true));
        equal(500, reader.target(folded, 500, 600, 500, 240, true));
        equal(650, reader.target(folded, 500, 600, 1200, 240, false));

        // The device band ends at 240 px: a restore never leaves the page part way through it.
        PageScrollAnchor.Position inBand = new PageScrollAnchor.Position("gpu", 200, 310, 200);
        equal(240, reader.target(inBand, 310, 200, 800, 240, false));
        equal(240, reader.target(inBand, 320, 200, 800, 240, false));

        equal(0, PageScrollAnchor.clearOfBand(0, 240, 800));
        equal(0, PageScrollAnchor.clearOfBand(-10, 240, 800));
        equal(0, PageScrollAnchor.clearOfBand(100, 240, 800));
        equal(240, PageScrollAnchor.clearOfBand(120, 240, 800));
        equal(240, PageScrollAnchor.clearOfBand(220, 240, 800));
        equal(240, PageScrollAnchor.clearOfBand(240, 240, 800));
        equal(500, PageScrollAnchor.clearOfBand(500, 240, 800));
        // A page that scrolls exactly to the band's bottom can hide it.
        equal(240, PageScrollAnchor.clearOfBand(120, 240, 240));
        // A band bottom of 0 moves nothing.
        equal(30, PageScrollAnchor.clearOfBand(30, 0, 800));

        // A page that scrolls 200 px cannot hide a 240 px band: every position the reader
        // reaches stays put, at a settle and at a restore, so the last lines remain in view.
        for (int scrollY : new int[]{1, 100, 199, 200}) {
            equal(scrollY, PageScrollAnchor.clearOfBand(scrollY, 240, 200));
        }
        equal(200, reader.target(inBand, 320, 200, 200, 240, false));
        equal(200, reader.target(inBand, 320, 200, 200, 240, true));

        // A snapshot that lands while the reader drags through the band keeps the card under
        // the finger and leaves the band alone; the settle after release moves to the nearer edge.
        PageScrollAnchor.Reader dragging = new PageScrollAnchor.Reader();
        equal(true, dragging.settles());
        dragging.touch(true);
        equal(false, dragging.settles());
        equal(200, dragging.target(inBand, 310, 200, 800, 240, false));
        equal(210, dragging.target(inBand, 320, 200, 800, 240, false));
        equal(100, dragging.target(streaming, 400, 300, 800, 240, false));
        dragging.touch(false);
        equal(true, dragging.settles());
        equal(240, PageScrollAnchor.clearOfBand(200, 240, 800));
        equal(240, dragging.target(inBand, 310, 200, 800, 240, false));

        // A newer render or a stop supersedes a restore that has not run yet.
        int first = reader.nextRestore();
        equal(false, reader.superseded(first));
        int second = reader.nextRestore();
        equal(true, reader.superseded(first));
        equal(false, reader.superseded(second));

        // A restore's later pass stands aside once the reader has moved the page from where it left it.
        PageScrollAnchor.Placement placement = new PageScrollAnchor.Placement();
        equal(false, placement.positionChanged(0));
        equal(false, placement.positionChanged(400));
        placement.placed(0);
        equal(false, placement.positionChanged(0));
        equal(true, placement.positionChanged(150));
        placement.placed(240);
        equal(false, placement.positionChanged(240));
        equal(true, placement.positionChanged(0));

        System.out.println("PageScrollAnchorTest: OK");
    }

    private static void equal(boolean expected, boolean actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
