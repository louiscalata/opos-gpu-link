package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class PageScrollAnchorTest {
    public static void main(String[] args) throws Exception {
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
        // A page that scrolls exactly to the band's bottom can hide it.
        equal(240, PageScrollAnchor.clearOfBand(120, 240, 240));
        // A band bottom of 0 moves nothing.
        equal(30, PageScrollAnchor.clearOfBand(30, 0, 800));

        // A restore's later pass stands aside once the reader has moved the page from where it left it.
        PageScrollAnchor.Placement placement = new PageScrollAnchor.Placement();
        equal(false, placement.readerMoved(0));
        equal(false, placement.readerMoved(400));
        placement.placed(0);
        equal(false, placement.readerMoved(0));
        equal(true, placement.readerMoved(150));
        placement.placed(240);
        equal(false, placement.readerMoved(240));
        equal(true, placement.readerMoved(0));

        // A rebuilt page returns to the reader's card by its name, not its place in the old layout.
        String activity = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java"));
        require(activity, "state.putString(\"page_card\", pageCardKey(page.card));");
        require(activity, "View card = pageCard(state.getString(\"page_card\"));");
        require(activity, "if (anchor.card.getParent() == null");
        reject(activity, "anchor.index");
        require(activity, "if (next != resultsScroll.getScrollY() && deviceBand != null");
        require(activity, "next = PageScrollAnchor.clearOfBand(next,");
        require(activity, "|| placement.readerMoved(resultsScroll.getScrollY())) return;");
        require(activity, "placement.placed(resultsScroll.getScrollY());");
        // Notes and Summary sit in the dock outside the page scroll, so they are never the page's anchor.
        reject(activity, "cards.add(notesCard)");
        reject(activity, "cards.add(summaryCard)");
        System.out.println("PageScrollAnchorTest: OK");
    }

    private static void require(String source, String needle) {
        if (!source.contains(needle)) throw new AssertionError("Missing: " + needle);
    }

    private static void reject(String source, String needle) {
        if (source.contains(needle)) throw new AssertionError("Unexpected: " + needle);
    }

    private static void equal(boolean expected, boolean actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }

    private static void equal(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
