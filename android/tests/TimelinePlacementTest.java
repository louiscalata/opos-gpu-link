package os.opos.launcher;

import java.util.Arrays;
import java.util.List;

public final class TimelinePlacementTest {
    public static void main(String[] args) {
        NotebookTimeline.Item newerChat = item(NotebookTimeline.Kind.CHAT, "2", 40);
        NotebookTimeline.Item note = item(NotebookTimeline.Kind.NOTE, "2", 30);
        NotebookTimeline.Item missingChat = item(NotebookTimeline.Kind.CHAT, "3", 20);
        NotebookTimeline.Item olderChat = item(NotebookTimeline.Kind.CHAT, "4", 10);
        List<NotebookTimeline.Item> items = List.of(newerChat, note, missingChat, olderChat);
        List<String> chatRows = List.of("2", "4");
        List<String> noteRows = List.of("2");

        equal(NotebookTabs.Tab.NOTES, TimelinePlacement.targetTab(note));
        equal(NotebookTabs.Tab.CHATS, TimelinePlacement.targetTab(olderChat));
        equal(0, TimelinePlacement.rowIndex(note, NotebookTabs.Tab.NOTES, noteRows));
        equal(1, TimelinePlacement.rowIndex(olderChat, NotebookTabs.Tab.CHATS, chatRows));
        equal(-1, TimelinePlacement.rowIndex(missingChat, NotebookTabs.Tab.CHATS, chatRows));
        equal(-1, TimelinePlacement.rowIndex(note, NotebookTabs.Tab.CHATS, chatRows));
        equal(-1, TimelinePlacement.rowIndex(note, NotebookTabs.Tab.MEMORY, noteRows));
        equal(0, TimelinePlacement.timelineIndex(items, NotebookTabs.Tab.CHATS, "2"));
        equal(1, TimelinePlacement.timelineIndex(items, NotebookTabs.Tab.NOTES, "2"));
        equal(3, TimelinePlacement.timelineIndex(items, NotebookTabs.Tab.CHATS, "4"));
        equal(-1, TimelinePlacement.timelineIndex(items, NotebookTabs.Tab.NOTES, "4"));

        NotebookTimeline.Item nullChat = item(NotebookTimeline.Kind.CHAT, null, 50);
        NotebookTimeline.Item duplicateChat = item(NotebookTimeline.Kind.CHAT, "2", 5);
        List<NotebookTimeline.Item> duplicateItems =
                List.of(nullChat, note, newerChat, duplicateChat, nullChat);
        List<String> duplicateRows = Arrays.asList(null, "2", "2", null);
        equal(0, TimelinePlacement.rowIndex(nullChat, NotebookTabs.Tab.CHATS, duplicateRows));
        equal(-1, TimelinePlacement.rowIndex(nullChat, NotebookTabs.Tab.CHATS, chatRows));
        equal(1, TimelinePlacement.rowIndex(duplicateChat, NotebookTabs.Tab.CHATS, duplicateRows));
        equal(0, TimelinePlacement.timelineIndex(duplicateItems, NotebookTabs.Tab.CHATS, null));
        equal(-1, TimelinePlacement.timelineIndex(duplicateItems, NotebookTabs.Tab.NOTES, null));
        equal(2, TimelinePlacement.timelineIndex(duplicateItems, NotebookTabs.Tab.CHATS, "2"));

        int[] rowTops = {48, 120, 220};
        equal(-1, TimelinePlacement.firstVisibleIndex(0, null));
        equal(-1, TimelinePlacement.firstVisibleIndex(0, new int[0]));
        equal(0, TimelinePlacement.firstVisibleIndex(-24, rowTops));
        equal(-1, TimelinePlacement.firstVisibleIndex(0, new int[] {48, 220, 120}));
        equal(0, TimelinePlacement.firstVisibleIndex(300, new int[] {48}));
        equal(1, TimelinePlacement.firstVisibleIndex(48, new int[] {48, 48, 120}));
        equal(0, TimelinePlacement.firstVisibleIndex(0, rowTops));
        equal(0, TimelinePlacement.firstVisibleIndex(119, rowTops));
        equal(1, TimelinePlacement.firstVisibleIndex(120, rowTops));
        equal(1, TimelinePlacement.firstVisibleIndex(219, rowTops));
        equal(2, TimelinePlacement.firstVisibleIndex(220, rowTops));
        equal(2, TimelinePlacement.firstVisibleIndex(300, rowTops));
        equal(120, TimelineRail.scrollTo(rowTops,
                TimelinePlacement.rowIndex(olderChat, NotebookTabs.Tab.CHATS, chatRows)));
        System.out.println("TimelinePlacementTest: OK");
    }

    private static NotebookTimeline.Item item(NotebookTimeline.Kind kind, String id, long time) {
        return new NotebookTimeline.Item(kind, id, time);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
