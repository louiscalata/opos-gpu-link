package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

final class NotebookTabs {
    private static final int QUESTION_LIMIT = 120;

    enum Tab { NOTES, CHATS, MEMORY }

    static Tab restore(String saved) {
        if (saved == null || saved.isEmpty()) return Tab.NOTES;
        try {
            return Tab.valueOf(saved);
        } catch (IllegalArgumentException invalid) {
            return Tab.NOTES;
        }
    }

    static String countText(int count, boolean known) {
        return known && count >= 0 ? String.valueOf(count) : "Not measured";
    }

    static final class ChatRow {
        final String chatId, question;
        final long atMs;

        ChatRow(String chatId, String question, long atMs) {
            this.chatId = chatId;
            this.question = question;
            this.atMs = atMs;
        }
    }

    static List<ChatRow> chatRows(List<NotebookChats.Entry> entries,
                                 Map<String, HistoryStore.Issue> issuesById) {
        List<ChatRow> rows = new ArrayList<>();
        for (NotebookChats.Entry entry : entries) {
            HistoryStore.Issue issue = issuesById.get(entry.chatId);
            if (issue == null) continue;
            String question = issue.question.trim();
            if (question.codePointCount(0, question.length()) > QUESTION_LIMIT) {
                question = question.substring(0, question.offsetByCodePoints(0, QUESTION_LIMIT)) + "…";
            }
            rows.add(new ChatRow(entry.chatId, question, entry.atMs));
        }
        return Collections.unmodifiableList(rows);
    }

    static int missingChats(List<NotebookChats.Entry> entries,
                            Map<String, HistoryStore.Issue> issuesById) {
        int missing = 0;
        for (NotebookChats.Entry entry : entries) {
            if (issuesById.get(entry.chatId) == null) missing++;
        }
        return missing;
    }
}
