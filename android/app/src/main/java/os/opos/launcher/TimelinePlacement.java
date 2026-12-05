package os.opos.launcher;

import java.util.List;
import java.util.Objects;

final class TimelinePlacement {
    private TimelinePlacement() {}

    static NotebookTabs.Tab targetTab(NotebookTimeline.Item item) {
        return item.kind == NotebookTimeline.Kind.CHAT ? NotebookTabs.Tab.CHATS : NotebookTabs.Tab.NOTES;
    }

    static int rowIndex(NotebookTimeline.Item item, NotebookTabs.Tab tab, List<String> rowIds) {
        if (targetTab(item) != tab) return -1;
        for (int i = 0; i < rowIds.size(); i++) {
            if (Objects.equals(item.id, rowIds.get(i))) return i;
        }
        return -1;
    }

    static int firstVisibleIndex(int scrollY, int[] rowTops) {
        if (rowTops == null || rowTops.length == 0) return -1;
        int index = 0;
        for (int i = 1; i < rowTops.length; i++) {
            if (rowTops[i] < rowTops[i - 1]) return -1;
            if (rowTops[i] <= scrollY) index = i;
        }
        return index;
    }

    static int timelineIndex(List<NotebookTimeline.Item> items, NotebookTabs.Tab tab, String rowId) {
        for (int i = 0; i < items.size(); i++) {
            NotebookTimeline.Item item = items.get(i);
            if (targetTab(item) == tab && Objects.equals(item.id, rowId)) return i;
        }
        return -1;
    }
}
