package os.opos.launcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Saved chats and their notebook membership. */
final class NotebookChats {
    static final int MAX_CHATS = 200;
    private static final String NOTEBOOK_CHATS_PREFIX = "notebook_chats_v1_";
    private static final String CHAT_NOTEBOOK_PREFIX = "chat_notebook_v1_";
    private static final Pattern ID = Pattern.compile("[0-9]{1,19}");
    private static final Comparator<Entry> NEWEST_FIRST =
            Comparator.comparingLong((Entry entry) -> entry.atMs).reversed();

    static final class Entry {
        final String chatId;
        final long atMs;

        Entry(String chatId, long atMs) {
            this.chatId = chatId;
            this.atMs = atMs;
        }
    }

    private final HistoryStore.Store store;

    NotebookChats(HistoryStore.Store store) { this.store = store; }

    void add(String notebookId, String chatId, long atMs) {
        validateId(notebookId);
        validateId(chatId);
        synchronized (store) {
            String previous = notebookOf(chatId);
            List<Entry> entries = read(notebookId);
            for (Entry entry : entries) {
                if (entry.chatId.equals(chatId) && previous.equals(notebookId)) return;
            }
            entries.removeIf(entry -> entry.chatId.equals(chatId));
            entries.add(new Entry(chatId, atMs));
            entries.sort(NEWEST_FIRST);

            Map<String, String> writes = new HashMap<>();
            List<String> removals = new ArrayList<>();
            if (!previous.isEmpty() && !previous.equals(notebookId)) {
                List<Entry> oldEntries = read(previous);
                oldEntries.removeIf(entry -> entry.chatId.equals(chatId));
                save(previous, oldEntries, writes, removals);
            }
            if (entries.size() > MAX_CHATS) {
                Entry oldest = entries.remove(entries.size() - 1);
                removals.add(CHAT_NOTEBOOK_PREFIX + oldest.chatId);
            }
            String chatKey = CHAT_NOTEBOOK_PREFIX + chatId;
            if (!removals.contains(chatKey)) writes.put(chatKey, notebookId);
            save(notebookId, entries, writes, removals);
            store.update(writes, removals);
        }
    }

    void remove(String chatId) {
        validateId(chatId);
        synchronized (store) {
            String notebookId = notebookOf(chatId);
            Map<String, String> writes = new HashMap<>();
            List<String> removals = new ArrayList<>();
            removals.add(CHAT_NOTEBOOK_PREFIX + chatId);
            if (!notebookId.isEmpty()) {
                List<Entry> entries = read(notebookId);
                entries.removeIf(entry -> entry.chatId.equals(chatId));
                save(notebookId, entries, writes, removals);
            }
            store.update(writes, removals);
        }
    }

    void removeNotebook(String notebookId) {
        validateId(notebookId);
        synchronized (store) {
            List<String> removals = new ArrayList<>();
            removals.add(NOTEBOOK_CHATS_PREFIX + notebookId);
            for (Entry entry : read(notebookId)) {
                if (notebookId.equals(notebookOf(entry.chatId))) {
                    removals.add(CHAT_NOTEBOOK_PREFIX + entry.chatId);
                }
            }
            store.update(Collections.emptyMap(), removals);
        }
    }

    String notebookOf(String chatId) {
        validateId(chatId);
        String notebookId = store.get(CHAT_NOTEBOOK_PREFIX + chatId);
        return isId(notebookId) ? notebookId : "";
    }

    List<Entry> chats(String notebookId) {
        validateId(notebookId);
        List<Entry> entries = read(notebookId);
        entries.sort(NEWEST_FIRST);
        return Collections.unmodifiableList(entries);
    }

    static List<NotebookTimeline.Item> timeline(List<NotebookStore.Note> notes, List<Entry> chats) {
        List<NotebookTimeline.Item> noteItems = new ArrayList<>();
        for (NotebookStore.Note note : notes) {
            noteItems.add(new NotebookTimeline.Item(NotebookTimeline.Kind.NOTE, note.id, note.createdAtMs));
        }
        List<NotebookTimeline.Item> chatItems = new ArrayList<>();
        for (Entry chat : chats) {
            chatItems.add(new NotebookTimeline.Item(NotebookTimeline.Kind.CHAT, chat.chatId, chat.atMs));
        }
        return NotebookTimeline.merge(noteItems, chatItems);
    }

    private List<Entry> read(String notebookId) {
        String saved = store.get(NOTEBOOK_CHATS_PREFIX + notebookId);
        List<Entry> entries = new ArrayList<>();
        if (saved == null || saved.isEmpty()) return entries;
        Set<String> ids = new HashSet<>();
        try {
            for (String line : saved.split("\\n", -1)) {
                int colon = line.indexOf(':');
                if (colon < 0 || entries.size() == MAX_CHATS) return new ArrayList<>();
                String chatId = line.substring(0, colon);
                if (!isId(chatId) || !ids.add(chatId)) return new ArrayList<>();
                long atMs = Long.parseLong(line.substring(colon + 1));
                entries.add(new Entry(chatId, atMs));
            }
        } catch (NumberFormatException invalid) {
            return new ArrayList<>();
        }
        return entries;
    }

    private static void save(String notebookId, List<Entry> entries, Map<String, String> writes,
                             List<String> removals) {
        String key = NOTEBOOK_CHATS_PREFIX + notebookId;
        if (entries.isEmpty()) {
            removals.add(key);
        } else {
            List<String> lines = new ArrayList<>();
            for (Entry entry : entries) lines.add(entry.chatId + ":" + entry.atMs);
            writes.put(key, String.join("\n", lines));
        }
    }

    private static boolean isId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    private static void validateId(String id) {
        if (!isId(id)) throw new IllegalArgumentException("Invalid ID");
    }
}
