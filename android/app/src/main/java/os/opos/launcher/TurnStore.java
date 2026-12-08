package os.opos.launcher;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.zip.CRC32;

/** One atomic file per turn. Open and use this store on a single background executor. */
final class TurnStore {
    static final int MAX_TURNS = 5_000;
    static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final int VERSION = 2;
    private static final String HISTORY_IMPORTED = "history-imported-v1";
    private static final String RECORD_SUFFIX = ".turn";
    private static final String TEMP_PREFIX = "turn-write-";

    static final class Lane {
        final String state, text, answerId;
        final boolean awaitingAnswer;

        Lane(String state, String text) {
            this(state, text, "", false);
        }

        Lane(String state, String text, String answerId, boolean awaitingAnswer) {
            this.state = Objects.requireNonNull(state);
            this.text = Objects.requireNonNull(text);
            this.answerId = answerId;
            this.awaitingAnswer = awaitingAnswer;
        }
    }

    static final class Turn {
        final String id, requestId, question, notebookId, parentId, wireQuestion;
        final long askedAtMs;
        final Map<String, Lane> lanes;

        Turn(String id, String requestId, long askedAtMs, String question,
             String notebookId, String parentId, Map<String, Lane> lanes) {
            this(id, requestId, askedAtMs, question, notebookId, parentId, lanes, "");
        }

        Turn(String id, String requestId, long askedAtMs, String question,
             String notebookId, String parentId, Map<String, Lane> lanes, String wireQuestion) {
            if (id.isEmpty()) throw new IllegalArgumentException("Empty turn ID");
            this.id = id;
            this.requestId = Objects.requireNonNull(requestId);
            this.askedAtMs = askedAtMs;
            this.question = Objects.requireNonNull(question);
            this.notebookId = Objects.requireNonNull(notebookId);
            this.parentId = Objects.requireNonNull(parentId);
            this.lanes = Collections.unmodifiableMap(new LinkedHashMap<>(lanes));
            this.wireQuestion = wireQuestion;
        }
    }

    private record AnswerKey(String pane, String id) {}

    private static final class Record {
        final Turn turn;
        final Path path;
        final int bytes;

        Record(Turn turn, Path path, int bytes) {
            this.turn = turn;
            this.path = path;
            this.bytes = bytes;
        }
    }

    private final Path directory;
    private final int maxTurns, maxBytes;
    private final Map<String, Record> records = new HashMap<>();
    private final Map<AnswerKey, String> awaitingAnswers = new HashMap<>();
    private final TreeSet<Record> byAge = new TreeSet<>(Comparator
            .comparingLong((Record record) -> record.turn.askedAtMs)
            .thenComparing(record -> record.turn.id));
    private long bytes;

    TurnStore(File directory) throws IOException {
        this(directory, MAX_TURNS, MAX_BYTES);
    }

    TurnStore(File directory, int maxTurns, int maxBytes) throws IOException {
        if (maxTurns < 1 || maxTurns > MAX_TURNS || maxBytes < 1 || maxBytes > MAX_BYTES) {
            throw new IllegalArgumentException("Invalid turn store limits");
        }
        this.directory = directory.toPath();
        this.maxTurns = maxTurns;
        this.maxBytes = maxBytes;
        Files.createDirectories(this.directory);
        for (Path path : managedFiles()) {
            if (!path.getFileName().toString().endsWith(RECORD_SUFFIX)) {
                Files.deleteIfExists(path);
                continue;
            }
            byte[] data = readRecord(path);
            Turn turn = data == null ? null : decode(data);
            if (turn == null || !path.equals(recordPath(turn.id))) {
                Files.deleteIfExists(path);
                continue;
            }
            remember(new Record(turn, path, data.length));
        }
        prune();
    }

    Turn get(String id) {
        Record record = records.get(id);
        return record == null ? null : record.turn;
    }

    Path directory() {
        return directory;
    }

    List<Turn> list() {
        List<Turn> turns = new ArrayList<>(records.size());
        for (Record record : byAge.descendingSet()) turns.add(record.turn);
        return turns;
    }

    void recordAccepted(Turn turn) throws IOException {
        if (!records.containsKey(turn.id)) write(turn);
        prune();
    }

    Turn awaitingAnswer(String pane, String answerId) {
        return get(awaitingAnswers.get(new AnswerKey(pane, answerId)));
    }

    void bindAnswers(String id, String wireQuestion, Map<String, String> answerIds) throws IOException {
        Turn turn = get(id);
        if (turn == null) return;
        Map<String, Lane> lanes = new LinkedHashMap<>(turn.lanes);
        for (Map.Entry<String, String> entry : answerIds.entrySet()) {
            Lane lane = lanes.get(entry.getKey());
            String answerId = entry.getValue();
            if (lane == null || answerId.isEmpty() || answerId.equals(lane.answerId)) continue;
            lanes.put(entry.getKey(), new Lane(lane.state, lane.text, answerId, true));
        }
        if (!lanes.equals(turn.lanes)) {
            write(new Turn(id, turn.requestId, turn.askedAtMs, turn.question,
                    turn.notebookId, turn.parentId, lanes, turn.wireQuestion.isEmpty()
                            ? wireQuestion : turn.wireQuestion));
            prune();
        }
    }

    void updateLane(String id, String laneId, Lane lane) throws IOException {
        Turn turn = get(id);
        if (turn != null) {
            Lane previous = turn.lanes.get(laneId);
            if (previous == null || previous.awaitingAnswer
                    || !previous.state.equals(lane.state) || !previous.text.equals(lane.text)) {
                Map<String, Lane> lanes = new LinkedHashMap<>(turn.lanes);
                lanes.put(laneId, previous == null ? lane
                        : new Lane(lane.state, lane.text, previous.answerId, false));
                String wireQuestion = lanes.values().stream().anyMatch(value -> value.awaitingAnswer)
                        ? turn.wireQuestion : "";
                write(new Turn(id, turn.requestId, turn.askedAtMs, turn.question,
                        turn.notebookId, turn.parentId, lanes, wireQuestion));
            }
        }
        prune();
    }

    void importHistory(List<HistoryStore.Issue> issues) throws IOException {
        Path marker = directory.resolve(HISTORY_IMPORTED);
        if (Files.exists(marker)) return;
        for (HistoryStore.Issue issue : issues) {
            Map<String, Lane> lanes = new LinkedHashMap<>();
            for (HistoryStore.Lane lane : issue.lanes) {
                lanes.put(lane.pane, new Lane(lane.state, lane.text));
            }
            recordAccepted(new Turn(issue.id, "", issue.askedAtMs, issue.question,
                    issue.notebookId, issue.parentId, lanes));
        }
        atomicWrite(marker, new byte[0]);
    }

    void detachNotebook(String notebookId) throws IOException {
        for (Turn turn : list()) {
            if (turn.notebookId.equals(notebookId) && !notebookId.isEmpty()) {
                write(new Turn(turn.id, turn.requestId, turn.askedAtMs, turn.question,
                        "", turn.parentId, turn.lanes, turn.wireQuestion));
            }
        }
        prune();
    }

    void clear() throws IOException {
        // Keep the migration closed so a restart cannot restore cleared turns from History.
        atomicWrite(directory.resolve(HISTORY_IMPORTED), new byte[0]);
        while (!byAge.isEmpty()) removeOldest();
        for (Path path : managedFiles()) Files.deleteIfExists(path);
    }

    private void write(Turn turn) throws IOException {
        byte[] data = encode(turn);
        if (data.length > maxBytes) throw new IOException("Turn exceeds the store byte limit");
        Path path = recordPath(turn.id);
        atomicWrite(path, data);
        remember(new Record(turn, path, data.length));
    }

    private void remember(Record record) {
        Record previous = records.put(record.turn.id, record);
        if (previous != null) {
            byAge.remove(previous);
            bytes -= previous.bytes;
            removeAnswerBindings(previous.turn);
        }
        record.turn.lanes.forEach((pane, lane) -> {
            if (lane.awaitingAnswer) awaitingAnswers.put(new AnswerKey(pane, lane.answerId), record.turn.id);
        });
        byAge.add(record);
        bytes += record.bytes;
    }

    private void prune() throws IOException {
        while (records.size() > maxTurns || bytes > maxBytes) removeOldest();
    }

    private void removeOldest() throws IOException {
        Record oldest = byAge.first();
        Files.deleteIfExists(oldest.path);
        byAge.pollFirst();
        records.remove(oldest.turn.id);
        removeAnswerBindings(oldest.turn);
        bytes -= oldest.bytes;
    }

    private void removeAnswerBindings(Turn turn) {
        turn.lanes.forEach((pane, lane) -> {
            if (lane.awaitingAnswer) awaitingAnswers.remove(new AnswerKey(pane, lane.answerId), turn.id);
        });
    }

    private byte[] readRecord(Path path) throws IOException {
        long size = Files.size(path);
        if (size > maxBytes) return null;
        byte[] data = new byte[(int) size];
        try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
            in.readFully(data);
            return in.read() == -1 ? data : null;
        } catch (EOFException e) {
            return null;
        }
    }

    private List<Path> managedFiles() throws IOException {
        List<Path> paths = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            for (Path path : entries) {
                String name = path.getFileName().toString();
                if (Files.isRegularFile(path)
                        && (name.endsWith(RECORD_SUFFIX) || name.startsWith(TEMP_PREFIX))) {
                    paths.add(path);
                }
            }
        }
        return paths;
    }

    private Path recordPath(String id) {
        return directory.resolve(recordName(id) + RECORD_SUFFIX);
    }

    static String recordName(String id) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(id.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte value : hash) {
                name.append(Character.forDigit((value & 0xff) >>> 4, 16));
                name.append(Character.forDigit(value & 0xf, 16));
            }
            return name.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private void atomicWrite(Path path, byte[] data) throws IOException {
        Path temp = Files.createTempFile(directory, TEMP_PREFIX, ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                out.write(data);
                out.getFD().sync();
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] encode(Turn turn) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buffer);
        out.writeInt(VERSION);
        out.writeLong(turn.askedAtMs);
        writeString(out, turn.id);
        writeString(out, turn.requestId);
        writeString(out, turn.question);
        writeString(out, turn.notebookId);
        writeString(out, turn.parentId);
        writeString(out, turn.wireQuestion);
        out.writeInt(turn.lanes.size());
        for (Map.Entry<String, Lane> entry : turn.lanes.entrySet()) {
            writeString(out, entry.getKey());
            writeString(out, entry.getValue().state);
            writeString(out, entry.getValue().text);
            writeString(out, entry.getValue().answerId);
            out.writeBoolean(entry.getValue().awaitingAnswer);
        }
        CRC32 checksum = new CRC32();
        checksum.update(buffer.toByteArray());
        out.writeInt((int) checksum.getValue());
        return buffer.toByteArray();
    }

    private static Turn decode(byte[] data) {
        if (data.length < Integer.BYTES) return null;
        int payloadSize = data.length - Integer.BYTES;
        CRC32 checksum = new CRC32();
        checksum.update(data, 0, payloadSize);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readInt();
            if (version != 1 && version != VERSION) return null;
            long askedAtMs = in.readLong();
            String id = readString(in);
            String requestId = readString(in);
            String question = readString(in);
            String notebookId = readString(in);
            String parentId = readString(in);
            String wireQuestion = version == 1 ? "" : readString(in);
            int count = in.readInt();
            if (count < 0 || count > in.available() / (3 * Integer.BYTES)) return null;
            Map<String, Lane> lanes = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                String pane = readString(in);
                String state = readString(in);
                String text = readString(in);
                Lane lane = version == 1 ? new Lane(state, text)
                        : new Lane(state, text, readString(in), in.readBoolean());
                if (lanes.put(pane, lane) != null) return null;
            }
            if (in.available() != Integer.BYTES || in.readInt() != (int) checksum.getValue()) return null;
            return new Turn(id, requestId, askedAtMs, question, notebookId, parentId, lanes, wireQuestion);
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(utf8.length);
        out.write(utf8);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > in.available()) throw new IOException("Invalid turn field length");
        byte[] utf8 = new byte[length];
        in.readFully(utf8);
        return new String(utf8, StandardCharsets.UTF_8);
    }
}
