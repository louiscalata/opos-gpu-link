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
        // A reader at the top keeps the device band in view when the cards move down.
        equal(0, PageScrollAnchor.adjust(0, 400, 480, 800));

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
        // With the band outside the page (landscape top row) nothing moves.
        equal(30, PageScrollAnchor.clearOfBand(30, 0, 800));
        System.out.println("PageScrollAnchorTest: OK");
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
