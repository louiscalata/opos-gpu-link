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

        PageScrollAnchor.Position streaming = new PageScrollAnchor.Position("gpu", 100, 400, 300);
        equal(100, streaming.target(400, 300, 800, 0, false));
        equal(180, streaming.target(480, 300, 800, 0, false));
        equal(0, streaming.target(250, 300, 800, 0, false));

        PageScrollAnchor.Position top = new PageScrollAnchor.Position("gpu", 0, 400, 300);
        equal(0, top.target(480, 300, 800, 240, false));

        PageScrollAnchor.Position folded = new PageScrollAnchor.Position("gpu", 550, 400, 300);
        Map<String, Integer> coverTops = Map.of("phone", 270, "gpu", 500);
        equal(500, folded.resolve(coverTops::get).intValue());
        equal(true, folded.resolve(Map.of("phone", 270)::get) == null);
        equal(800, folded.target(folded.resolve(coverTops::get), 600, 1200, 240, true));
        equal(500, folded.target(500, 600, 500, 240, true));
        equal(650, folded.target(500, 600, 1200, 240, false));

        PageScrollAnchor.Position inBand = new PageScrollAnchor.Position("gpu", 200, 310, 200);
        equal(240, inBand.target(310, 200, 800, 240, false));
        equal(240, inBand.target(320, 200, 800, 240, false));
        equal(0, inBand.target(320, 200, 200, 240, false));
        equal(0, inBand.target(320, 200, 200, 240, true));

        // The device band ends at 240 px: the page never stops part way through it.
        equal(0, PageScrollAnchor.clearOfBand(0, 240, 800));
        equal(0, PageScrollAnchor.clearOfBand(-10, 240, 800));
        equal(0, PageScrollAnchor.clearOfBand(100, 240, 800));
        equal(240, PageScrollAnchor.clearOfBand(120, 240, 800));
        equal(240, PageScrollAnchor.clearOfBand(220, 240, 800));
        equal(240, PageScrollAnchor.clearOfBand(240, 240, 800));
        equal(500, PageScrollAnchor.clearOfBand(500, 240, 800));
        // A page too short to scroll the band away shows it whole.
        equal(0, PageScrollAnchor.clearOfBand(200, 240, 200));
        // A page that scrolls exactly to the band's bottom can hide it.
        equal(240, PageScrollAnchor.clearOfBand(120, 240, 240));
        // A band bottom of 0 moves nothing.
        equal(30, PageScrollAnchor.clearOfBand(30, 0, 800));

        equal(200, PageScrollAnchor.settledTarget(200, 240, 800, true));
        equal(240, PageScrollAnchor.settledTarget(200, 240, 800, false));
        equal(0, PageScrollAnchor.settledTarget(200, 240, 200, false));
        equal(240, PageScrollAnchor.settledTarget(120, 240, 240, false));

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
