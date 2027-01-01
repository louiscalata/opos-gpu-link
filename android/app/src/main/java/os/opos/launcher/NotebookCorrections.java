package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** A bounded log of corrections that can be applied to notebook memory. */
final class NotebookCorrections {
    static final int MAX_TEXT_BYTES = 256;
    static final int MAX_ENTRIES = 64;
    static final int PROMOTE_AT = 2;
    static final int UNREADABLE = -1;
    private static final int MAX_REPLACEMENT_CANDIDATES = MAX_ENTRIES * 4;
    private static final String PREFIX = "notebook_corrections_v1_";
    private static final String LINE_BOUNDARY = "(?<=\n)|(?<=\r)(?!\n)";
    private static final Comparator<Entry> OLDEST_FIRST = Comparator.comparingLong(e -> e.lastAtMs);

    static final class Entry {
        final String wrong, right;
        final int count;
        final long lastAtMs;

        Entry(String wrong, String right, int count, long lastAtMs) {
            this.wrong = wrong;
            this.right = right;
            this.count = count;
            this.lastAtMs = lastAtMs;
        }
    }

    private final HistoryStore.Store store;

    NotebookCorrections(HistoryStore.Store store) { this.store = store; }

    /** Returns the saved pair count, zero for ignored wording, or UNREADABLE for corrupt data. */
    int record(String notebookId, String wrong, String right, long atMs) {
        String key = key(notebookId);
        wrong = wrong == null ? "" : wrong.trim();
        right = right == null ? "" : right.trim();
        if (right.isEmpty() || wrong.equalsIgnoreCase(right)) return 0;
        wrong = cut(wrong);
        right = cut(right);
        if (right.isEmpty() || wrong.equalsIgnoreCase(right)) return 0;

        synchronized (store) {
            List<Entry> entries = decode(store.get(key));
            if (entries == null) return UNREADABLE;
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                if (entry.wrong.equalsIgnoreCase(wrong) && entry.right.equalsIgnoreCase(right)) {
                    int count = entry.count == Integer.MAX_VALUE ? entry.count : entry.count + 1;
                    entries.set(i, new Entry(entry.wrong, entry.right, count, atMs));
                    save(key, entries);
                    return count;
                }
            }
            entries.add(new Entry(wrong, right, 1, atMs));
            if (entries.size() > MAX_ENTRIES) entries.remove(Collections.min(entries, OLDEST_FIRST));
            save(key, entries);
            return 1;
        }
    }

    List<Entry> list(String notebookId) {
        List<Entry> entries = measuredList(notebookId);
        return entries == null ? Collections.emptyList() : entries;
    }

    List<Entry> measuredList(String notebookId) {
        List<Entry> entries = decode(store.get(key(notebookId)));
        if (entries == null) return null;
        entries.sort(OLDEST_FIRST.reversed());
        return Collections.unmodifiableList(entries);
    }

    static String rules(List<Entry> entries, int maxBytes) {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(OLDEST_FIRST.reversed());
        StringBuilder rules = new StringBuilder();
        int used = 0;
        for (Entry entry : sorted) {
            if (entry.count < PROMOTE_AT) continue;
            String line = "- Say \"" + entry.right + "\""
                    + (entry.wrong.isEmpty() ? ".\n" : ", not \"" + entry.wrong + "\".\n");
            int size = NotebookMemory.bytes(line);
            if (size > maxBytes - used) break;
            rules.append(line);
            used += size;
        }
        return rules.toString();
    }

    static String improve(String memory, List<Entry> entries) {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.removeIf(entry -> entry.count < PROMOTE_AT);
        sorted.sort(OLDEST_FIRST);
        Map<String, Entry> newestBySource = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, List<String>> supersededBySource = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Entry entry : sorted) {
            if (entry.wrong.isEmpty()) continue;
            Entry previous = newestBySource.put(entry.wrong, entry);
            if (previous != null) {
                supersededBySource.computeIfAbsent(entry.wrong, source -> new ArrayList<>())
                        .add(previous.right);
            }
        }
        sorted.removeIf(entry -> !entry.wrong.isEmpty() && newestBySource.get(entry.wrong) != entry);
        Set<String> activeReplacements = new HashSet<>();
        for (Entry entry : sorted) activeReplacements.add(entry.right);
        for (Entry entry : sorted) {
            List<String> superseded = supersededBySource.get(entry.wrong);
            if (memory != null && superseded != null) {
                List<String> replaceable = new ArrayList<>(superseded);
                replaceable.removeAll(activeReplacements);
                memory = replaceWholeMemoryOrLines(memory, replaceable, entry.right);

                // Saved lines have no record of which correction produced them.
                List<String> ambiguous = new ArrayList<>();
                for (String old : superseded) {
                    if ((activeReplacements.contains(old) || old.contains(entry.wrong))
                            && memory.contains(old)) ambiguous.add(old);
                }
                if (!ambiguous.isEmpty()) {
                    if (entry.right.contains(entry.wrong)) ambiguous.add(entry.right);
                    memory = replaceOutsideAmbiguousWording(memory, entry, ambiguous);
                    continue;
                }
            }
            if (memory == null || !memory.contains(entry.right)) {
                if (memory != null && (entry.wrong.isEmpty() || !memory.contains(entry.wrong))
                        && hasReplacementInMemory(memory, entry, sorted)) continue;
                memory = NoteActions.correct(memory, entry.wrong, entry.right);
            } else if (!entry.wrong.isEmpty()) {
                memory = replaceWording(memory, entry);
            }
        }
        return NotebookMemory.fit(memory, NotebookMemory.MAX_BYTES);
    }

    private static String replaceWholeMemoryOrLines(String memory, List<String> superseded, String right) {
        if (superseded.isEmpty()) return memory;
        if (superseded.contains(memory.trim())) return right;
        // Split after each line ending so the original separators and padding are retained.
        String[] lines = memory.split(LINE_BOUNDARY);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (superseded.contains(line)) lines[i] = lines[i].replace(line, right);
        }
        return String.join("", lines);
    }

    private static String replaceOutsideAmbiguousWording(String memory, Entry entry, List<String> ambiguous) {
        if (hasLineBreak(entry.wrong) || hasLineBreak(entry.right)
                || ambiguous.stream().anyMatch(NotebookCorrections::hasLineBreak)) {
            return memory;
        }
        BitSet protectedText = new BitSet(memory.length());
        for (String wording : ambiguous) {
            for (int i = memory.indexOf(wording); i >= 0; i = memory.indexOf(wording, i + 1)) {
                protectedText.set(i, i + wording.length());
            }
        }
        StringBuilder result = new StringBuilder();
        int start = 0;
        for (int i = protectedText.nextSetBit(0); i >= 0; i = protectedText.nextSetBit(start)) {
            result.append(memory.substring(start, i).replace(entry.wrong, entry.right));
            start = protectedText.nextClearBit(i);
            result.append(memory, i, start);
        }
        return result.append(memory.substring(start).replace(entry.wrong, entry.right)).toString();
    }

    private static boolean hasLineBreak(String wording) {
        return wording.indexOf('\n') >= 0 || wording.indexOf('\r') >= 0;
    }

    private static String replaceWording(String text, Entry entry) {
        if (!entry.right.contains(entry.wrong) || !text.contains(entry.right)) {
            return text.replace(entry.wrong, entry.right);
        }
        // Leave already corrected occurrences alone when the right wording includes the wrong wording.
        String[] parts = text.split(java.util.regex.Pattern.quote(entry.right), -1);
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].replace(entry.wrong, entry.right);
        }
        return String.join(entry.right, parts);
    }

    private static boolean hasReplacementInMemory(String memory, Entry original,
                                                  List<Entry> entries) {
        List<String> pending = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        pending.add(original.right);
        seen.add(original.right);
        for (int i = 0; i < pending.size(); i++) {
            String current = pending.get(i);
            for (Entry entry : entries) {
                if (entry == original || entry.count < PROMOTE_AT || entry.wrong.isEmpty()
                        || !current.contains(entry.wrong)) continue;
                String replacement = replaceWording(current, entry);
                if (memory.contains(replacement)) return true;
                // Substring rules can grow wording indefinitely. Bound the search on the UI thread.
                if (replacement.length() <= NotebookMemory.MAX_BYTES
                        && pending.size() < MAX_REPLACEMENT_CANDIDATES && seen.add(replacement)) {
                    pending.add(replacement);
                }
            }
        }
        return false;
    }

    void clear(String notebookId) {
        synchronized (store) {
            store.update(Collections.emptyMap(), Collections.singletonList(key(notebookId)));
        }
    }

    private static String key(String notebookId) {
        if (notebookId == null || !notebookId.matches("[0-9]{1,19}")) {
            throw new IllegalArgumentException("Invalid notebook ID");
        }
        return PREFIX + notebookId;
    }

    private static String cut(String text) {
        int end = 0;
        int used = 0;
        while (end < text.length()) {
            int next = text.offsetByCodePoints(end, 1);
            used += NotebookMemory.bytes(text.substring(end, next));
            if (used > MAX_TEXT_BYTES) break;
            end = next;
        }
        return text.substring(0, end).trim();
    }

    private static List<Entry> decode(String stored) {
        List<Entry> entries = new ArrayList<>();
        if (stored == null) return entries;
        try {
            DataInputStream input = new DataInputStream(
                    new ByteArrayInputStream(Base64.getDecoder().decode(stored)));
            int size = input.readInt();
            if (size < 0 || size > MAX_ENTRIES) throw new IOException("Invalid correction list size");
            for (int i = 0; i < size; i++) {
                String wrong = input.readUTF();
                String right = input.readUTF();
                int count = input.readInt();
                long lastAtMs = input.readLong();
                if (count < 1 || right.isEmpty() || wrong.equalsIgnoreCase(right)
                        || !wrong.equals(wrong.trim()) || !right.equals(right.trim())
                        || NotebookMemory.bytes(wrong) > MAX_TEXT_BYTES
                        || NotebookMemory.bytes(right) > MAX_TEXT_BYTES) {
                    throw new IOException("Invalid correction");
                }
                entries.add(new Entry(wrong, right, count, lastAtMs));
            }
            if (input.available() != 0) throw new IOException("Unexpected correction data");
        } catch (IllegalArgumentException | IOException ignored) {
            return null;
        }
        return entries;
    }

    private void save(String key, List<Entry> entries) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(entries.size());
            for (Entry entry : entries) {
                output.writeUTF(entry.wrong);
                output.writeUTF(entry.right);
                output.writeInt(entry.count);
                output.writeLong(entry.lastAtMs);
            }
            String encoded = Base64.getEncoder().encodeToString(bytes.toByteArray());
            store.update(Collections.singletonMap(key, encoded), Collections.emptyList());
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
