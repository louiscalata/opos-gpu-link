package os.opos.launcher;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class TurnStoreTest {
    public static void main(String[] args) throws IOException {
        Path root = Files.createTempDirectory("turn-store-test");
        try {
            restartAndRecover(root.resolve("recover"));
            bounds(root.resolve("bounds"));
            importAndClear(root.resolve("import"));
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void restartAndRecover(Path directory) throws IOException {
        TurnStore store = new TurnStore(directory.toFile());
        store.recordAccepted(turn("../one", 1, " typed question 🙂\n"));
        store.updateLane("../one", "first", new TurnStore.Lane("done", "answer 你好"));
        TurnStore.Turn updated = store.get("../one");
        store.updateLane("../one", "first", new TurnStore.Lane("done", "answer 你好"));
        check(updated == store.get("../one"), "identical update replaced the turn");
        store.recordAccepted(turn("../one", 3, "duplicate"));
        store.updateLane("../one", "second", new TurnStore.Lane("failed", ""));
        store.updateLane("missing", "first", new TurnStore.Lane("done", "ignored"));
        TurnStore reopened = new TurnStore(directory.toFile());
        TurnStore.Turn saved = reopened.get("../one");
        equal(" typed question 🙂\n", saved.question);
        equal("request-../one", saved.requestId);
        equal(1L, saved.askedAtMs);
        equal("notebook", saved.notebookId);
        equal("parent", saved.parentId);
        equal("done", saved.lanes.get("first").state);
        equal("answer 你好", saved.lanes.get("first").text);
        equal("failed", saved.lanes.get("second").state);

        Path firstRecord = records(directory)[0].toPath();
        reopened.recordAccepted(turn("keeper", 2, "good"));
        List<File> existing = Arrays.asList(records(directory));
        reopened.recordAccepted(turn("damaged", 3, "checksum"));
        Path damaged = Arrays.stream(records(directory))
                .filter(file -> !existing.contains(file))
                .map(File::toPath)
                .findFirst().orElseThrow();
        byte[] broken = Files.readAllBytes(damaged);
        broken[broken.length - 1] ^= 1;
        Files.write(damaged, broken);
        Files.write(firstRecord, new byte[]{0, 0, 0, 1, 0});
        Path temp = Files.write(directory.resolve("turn-write-interrupted.tmp"), new byte[]{0});
        reopened = new TurnStore(directory.toFile());
        equal(1, reopened.list().size());
        equal("keeper", reopened.list().get(0).id);
        check(!Files.exists(temp), "interrupted temp file survived recovery");
    }

    private static void bounds(Path directory) throws IOException {
        File countPath = directory.resolve("count").toFile();
        TurnStore count = new TurnStore(countPath, 2, TurnStore.MAX_BYTES);
        count.recordAccepted(turn("second", 2, "b"));
        count.recordAccepted(turn("first", 1, "a"));
        count.recordAccepted(turn("third", 3, "c"));
        equal(2, records(countPath.toPath()).length);
        equal(null, count.get("first"));
        equal(null, new TurnStore(countPath).get("first"));
        equal("third", count.list().get(0).id);

        File bytePath = directory.resolve("bytes").toFile();
        TurnStore bytes = new TurnStore(bytePath, TurnStore.MAX_TURNS, 512);
        bytes.recordAccepted(turn("first", 1, "a".repeat(150)));
        bytes.recordAccepted(turn("second", 2, "b".repeat(150)));
        equal(2, bytes.list().size());
        bytes.updateLane("second", "model", new TurnStore.Lane("done", "é".repeat(80)));
        equal(1, bytes.list().size());
        equal("second", bytes.list().get(0).id);
        check(records(bytePath.toPath())[0].length() <= 512, "byte limit exceeded");
        try {
            bytes.updateLane("second", "model", new TurnStore.Lane("done", "c".repeat(600)));
            throw new AssertionError("oversized record accepted");
        } catch (IOException expected) {
            equal("é".repeat(80), new TurnStore(bytePath).get("second").lanes.get("model").text);
        }
    }

    private static void importAndClear(Path directory) throws IOException {
        TurnStore store = new TurnStore(directory.toFile());
        HistoryStore.Issue issue = new HistoryStore.Issue("102", 2, "old typed question",
                "", "", List.of(new HistoryStore.Lane("phone", "", "", "", "done", "old answer", 0)),
                false, "", "42", "99");
        HistoryStore.Issue duplicate = new HistoryStore.Issue("101", 1, "archived copy",
                "", "", List.of());
        store.recordAccepted(turn("101", 1, "live typed question"));
        store.importHistory(List.of(issue, duplicate));
        store = new TurnStore(directory.toFile());
        TurnStore.Turn imported = store.get("102");
        equal("old typed question", imported.question);
        equal("", imported.requestId);
        equal("99", imported.parentId);
        equal("old answer", imported.lanes.get("phone").text);
        equal("live typed question", store.get("101").question);
        store.importHistory(List.of(new HistoryStore.Issue("103", 3, "excluded", "", "", List.of())));
        equal(2, store.list().size());
        store.detachNotebook("42");
        store = new TurnStore(directory.toFile());
        equal("", store.get("102").notebookId);
        equal("notebook", store.get("101").notebookId);
        store.clear();
        equal(0, records(directory).length);
        store = new TurnStore(directory.toFile());
        store.importHistory(List.of(issue));
        equal(0, store.list().size());
    }

    private static TurnStore.Turn turn(String id, long time, String question) {
        return new TurnStore.Turn(id, "request-" + id, time, question, "notebook", "parent", Map.of());
    }

    private static File[] records(Path directory) {
        return directory.toFile().listFiles((dir, name) -> name.endsWith(".turn"));
    }

    private static void equal(Object expected, Object actual) {
        check(java.util.Objects.equals(expected, actual), "Expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
