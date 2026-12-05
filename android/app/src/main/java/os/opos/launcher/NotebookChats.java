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

/**
 * Saved chats and their notebook membership. When a notebook is full, the incoming chat
 * always stays and the oldest other chat is dropped.
 *
 * <p>The three-argument {@code add} and one-argument {@code remove} use the reverse key
 * to find the old notebook. Every membership write keeps the list and reverse key in sync
 * in the same store update. Pass the source notebook to the overloads to repair a damaged store.
 */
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
        add(notebookId, chatId, atMs, notebookId);
    }

    /** Moves a chat whose source notebook is known even if its reverse key is damaged. */
    void add(String notebookId, String chatId, long atMs, String sourceNotebookId) {
        validateId(notebookId);
        validateId(chatId);
        validateId(sourceNotebookId);
        synchronized (store) {
            String previous = notebookOf(chatId);
            List<Entry> entries = read(notebookId);
            boolean alreadyPresent = entries.stream().anyMatch(entry -> entry.chatId.equals(chatId));
            Map<String, String> writes = new HashMap<>();
            List<String> removals = new ArrayList<>();
            if (!previous.isEmpty() && !previous.equals(notebookId)) {
                removeFromList(previous, chatId, writes, removals);
            }
            if (!sourceNotebookId.equals(notebookId) && !sourceNotebookId.equals(previous)) {
                removeFromList(sourceNotebookId, chatId, writes, removals);
            }
            if (!alreadyPresent) {
                entries.sort(NEWEST_FIRST);
                if (entries.size() == MAX_CHATS) {
                    Entry oldest = entries.remove(entries.size() - 1);
                    String owner = notebookOf(oldest.chatId);
                    if (owner.isEmpty() || owner.equals(notebookId)) {
                        removals.add(CHAT_NOTEBOOK_PREFIX + oldest.chatId);
                    }
                }
                entries.add(new Entry(chatId, atMs));
                entries.sort(NEWEST_FIRST);
                save(notebookId, entries, writes, removals);
            }
            if (!notebookId.equals(previous)) writes.put(CHAT_NOTEBOOK_PREFIX + chatId, notebookId);
            if (!writes.isEmpty() || !removals.isEmpty()) store.update(writes, removals);
        }
    }

    void remove(String chatId) {
        removeChat(chatId, "");
    }

    void remove(String notebookId, String chatId) {
        validateId(notebookId);
        removeChat(chatId, notebookId);
    }

    private void removeChat(String chatId, String notebookId) {
        validateId(chatId);
        synchronized (store) {
            String previous = notebookOf(chatId);
            Map<String, String> writes = new HashMap<>();
            List<String> removals = new ArrayList<>();
            removals.add(CHAT_NOTEBOOK_PREFIX + chatId);
            if (!previous.isEmpty()) removeFromList(previous, chatId, writes, removals);
            if (!notebookId.isEmpty() && !notebookId.equals(previous)) {
                removeFromList(notebookId, chatId, writes, removals);
            }
            store.update(writes, removals);
        }
    }

    void removeNotebook(String notebookId) {
        validateId(notebookId);
        synchronized (store) {
            List<String> removals = new ArrayList<>();
            removals.add(NOTEBOOK_CHATS_PREFIX + notebookId);
            String saved = store.get(NOTEBOOK_CHATS_PREFIX + notebookId);
            if (saved != null) {
                Set<String> ids = new HashSet<>();
                for (String line : saved.split("\n")) {
                    int colon = line.indexOf(':');
                    if (colon < 0) continue;
                    String chatId = line.substring(0, colon);
                    if (!isId(chatId) || !ids.add(chatId)) continue;
                    String owner = notebookOf(chatId);
                    if (owner.isEmpty() || notebookId.equals(owner)) {
                        removals.add(CHAT_NOTEBOOK_PREFIX + chatId);
                    }
                }
            }
            store.update(Collections.emptyMap(), removals);
        }
    }

    private void removeFromList(String notebookId, String chatId, Map<String, String> writes,
                                List<String> removals) {
        List<Entry> entries = read(notebookId);
        if (entries.removeIf(entry -> entry.chatId.equals(chatId))) {
            save(notebookId, entries, writes, removals);
        } else if (entries.isEmpty()) {
            removals.add(NOTEBOOK_CHATS_PREFIX + notebookId);
        }
    }

    String notebookOf(String chatId) {
        validateId(chatId);
        String notebookId = store.get(CHAT_NOTEBOOK_PREFIX + chatId);
        return isId(notebookId) ? notebookId : "";
    }

    List<Entry> chats(String notebookId) {
        List<Entry> entries = measuredChats(notebookId);
        return entries == null ? Collections.emptyList() : entries;
    }

    List<Entry> measuredChats(String notebookId) {
        validateId(notebookId);
        List<Entry> entries = readMeasured(notebookId);
        if (entries == null) return null;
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
        List<Entry> entries = readMeasured(notebookId);
        return entries == null ? new ArrayList<>() : entries;
    }

    private List<Entry> readMeasured(String notebookId) {
        String saved = store.get(NOTEBOOK_CHATS_PREFIX + notebookId);
        List<Entry> entries = new ArrayList<>();
        if (saved == null || saved.isEmpty()) return entries;
        Set<String> ids = new HashSet<>();
        try {
            for (String line : saved.split("\\n", MAX_CHATS + 1)) {
                int colon = line.indexOf(':');
                if (colon < 0 || entries.size() == MAX_CHATS) return null;
                String chatId = line.substring(0, colon);
                if (!isId(chatId) || !ids.add(chatId)) return null;
                long atMs = Long.parseLong(line.substring(colon + 1));
                entries.add(new Entry(chatId, atMs));
            }
        } catch (NumberFormatException invalid) {
            return null;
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
