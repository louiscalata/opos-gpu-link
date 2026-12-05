package os.opos.launcher;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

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

    static boolean showNotes(boolean tabsAttached, boolean editingNote, Tab selected) {
        return !tabsAttached || editingNote || selected == Tab.NOTES;
    }

    static <T> T readOrUnknown(Supplier<T> read) {
        try {
            return read.get();
        } catch (ClassCastException unreadable) {
            return null;
        }
    }

    static Map<String, HistoryStore.Issue> chatHistory(HistoryStore history) {
        if (history == null) return null;
        return readOrUnknown(() -> {
            List<HistoryStore.Issue> issues = history.measuredList();
            if (issues == null) return null;
            Map<String, HistoryStore.Issue> byId = new HashMap<>();
            for (HistoryStore.Issue issue : issues) byId.put(issue.id, issue);
            return byId;
        });
    }

    record MemoryDraft(String notebookId, String markdown) {
        static MemoryDraft restore(String notebookId, String markdown) {
            if (notebookId == null || !notebookId.matches("[0-9]{1,19}") || markdown == null) {
                return null;
            }
            return new MemoryDraft(notebookId, markdown);
        }

        boolean save(NotebookMemory memory) {
            if (readOrUnknown(() -> memory.read(notebookId)) == null) return false;
            memory.write(notebookId, markdown);
            return true;
        }
    }

    record ChatNoteFields(String model, String question, String answer, String timestamp) {}

    static ChatNoteFields chatNoteFields(HistoryStore.Issue issue) {
        if (issue == null) return new ChatNoteFields("", "", "", "");
        String model = "";
        String answer = "";
        if (issue.lanes != null) {
            for (Object entry : issue.lanes) {
                if (!(entry instanceof HistoryStore.Lane lane)) continue;
                String label = trimmed(lane.label);
                String name = label.isEmpty() ? trimmed(lane.maker) : label;
                if (model.isEmpty()) model = name;
                answer = trimmed(lane.text);
                if (!answer.isEmpty()) {
                    model = name;
                    break;
                }
            }
        }
        String timestamp = issue.askedAtMs <= 0 ? ""
                : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(new Date(issue.askedAtMs));
        return new ChatNoteFields(model, trimmed(issue.question), answer, timestamp);
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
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
        if (entries == null || issuesById == null) return Collections.emptyList();
        List<ChatRow> rows = new ArrayList<>();
        for (NotebookChats.Entry entry : entries) {
            HistoryStore.Issue issue = issuesById.get(entry.chatId);
            if (issue == null) continue;
            String question = issue.question == null ? "" : issue.question.trim();
            if (question.codePointCount(0, question.length()) > QUESTION_LIMIT) {
                question = question.substring(0, question.offsetByCodePoints(0, QUESTION_LIMIT)) + "…";
            }
            rows.add(new ChatRow(entry.chatId, question, entry.atMs));
        }
        return Collections.unmodifiableList(rows);
    }

    static int missingChats(List<NotebookChats.Entry> entries,
                            Map<String, HistoryStore.Issue> issuesById) {
        if (entries == null || issuesById == null) return 0;
        int missing = 0;
        for (NotebookChats.Entry entry : entries) {
            if (issuesById.get(entry.chatId) == null) missing++;
        }
        return missing;
    }
}
