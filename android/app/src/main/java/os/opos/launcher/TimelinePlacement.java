package os.opos.launcher;

import java.util.List;

final class TimelinePlacement {
    private TimelinePlacement() {}

    static NotebookTabs.Tab targetTab(NotebookTimeline.Item item) {
        return item.kind == NotebookTimeline.Kind.CHAT ? NotebookTabs.Tab.CHATS : NotebookTabs.Tab.NOTES;
    }

    static int rowIndex(NotebookTimeline.Item item, NotebookTabs.Tab tab, List<String> rowIds) {
        return targetTab(item) == tab ? rowIds.indexOf(item.id) : -1;
    }

    static int firstVisibleIndex(int scrollY, int[] rowTops) {
        if (rowTops.length == 0) return -1;
        int index = 0;
        while (index + 1 < rowTops.length && rowTops[index + 1] <= scrollY) index++;
        return index;
    }

    static int timelineIndex(List<NotebookTimeline.Item> items, NotebookTabs.Tab tab, String rowId) {
        for (int i = 0; i < items.size(); i++) {
            NotebookTimeline.Item item = items.get(i);
            if (targetTab(item) == tab && item.id.equals(rowId)) return i;
        }
        return -1;
    }
}
