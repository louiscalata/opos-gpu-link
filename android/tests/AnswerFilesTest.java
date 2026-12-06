package os.opos.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Encrypted answer files: codec, AEAD binding, atomic writes, scan faults, and removals. */
final class AnswerFilesTest {
    private static long clock = 1_800_000_000_000L;
    private static int ids;

    public static void main(String[] args) throws Exception {
        int records = codecRoundTrip();
        codecRefusals();
        Path root = Files.createTempDirectory("answer-files-test");
        try {
            SecretKey key = aesKey();
            storeRoundTrip(root.resolve("round"), key);
            damageIsMovedAside(root.resolve("damage"), key);
            readFaultsAreKept(root.resolve("faults"), key);
            failedWritesLeaveMemory(root.resolve("writes"), key);
            refusedRecordsAreMovedAside(root.resolve("refused"), key);
            removalsAreRetried(root.resolve("removals"), key);
            failedWritesKeepThePreviousFile(root.resolve("previous"), key);
            uncheckedKeystoreFaults(root.resolve("unchecked"), key);
            movedAsideDespiteDirSyncFailure(root.resolve("asidesync"), key);
            uncheckedRecoveryFaultKeepsTheSave(root.resolve("recovery"), key);
            if (posixDenies(root.resolve("probe"))) {
                stuckQuarantineHoldsTheId(root.resolve("stuck"), key);
                sweepIsRetriedAfterWrites(root.resolve("sweep"), key);
                temporaryFileFailureKeepsThePreviousFile(root.resolve("readonly"), key);
            } else {
                System.out.println("AnswerFilesTest: permissions are not enforced here; directory fault checks skipped");
            }
            quarantinesNeverReplaceEachOther(root.resolve("repeat"), key);
        } finally {
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    p.toFile().setReadable(true);
                    Files.deleteIfExists(p);
                }
            }
        }
        System.out.println("AnswerFilesTest OK (" + records + " vector records)");
    }

    /** Every record the Python store wrote in the vectors survives encode and decode exactly. */
    private static int codecRoundTrip() throws IOException {
        int count = 0;
        for (String line : Files.readAllLines(Path.of("tests/fixtures/answer-store-vectors.tsv"))) {
            if (line.startsWith("#") || line.startsWith("scenario")) continue;
            String[] f = line.split("\t", -1);
            String writes = f[f.length - 1];
            if (writes.isEmpty()) continue;
            for (String one : writes.split("\\|")) {
                AnswerStore.Record record = AnswerStoreTest.parseRecord(one);
                AnswerStore.Record back = AnswerRecordCodec.decode(AnswerRecordCodec.encode(record));
                if (back == null || !back.equals(record)
                        || (record.answer.tps != null && back.answer.tps.getClass() != record.answer.tps.getClass())) {
                    throw new AssertionError("codec round trip: " + one);
                }
                count++;
            }
        }
        if (count < 100) throw new AssertionError("too few vector records: " + count);
        return count;
    }

    private static void codecRefusals() throws IOException {
        AnswerStore.Record record = sample("000000000001");
        record.answer.tps = 2.5;
        record.extraModelId = "model-a";
        byte[] good = AnswerRecordCodec.encode(record);
        for (int n = 0; n < good.length; n++) {
            if (AnswerRecordCodec.decode(java.util.Arrays.copyOf(good, n)) != null) {
                throw new AssertionError("truncated record decoded at " + n);
            }
        }
        byte[] longer = java.util.Arrays.copyOf(good, good.length + 1);
        refuse(longer, "trailing byte");
        byte[] version = good.clone();
        version[0] = 2;
        refuse(version, "version 2");
        byte[] flag = good.clone();
        flag[9] = 2; // the final-offset flag after version and seq
        refuse(flag, "flag 2");
        AnswerStore.Record badText = sample("000000000002");
        badText.answer.text = "ok";
        byte[] raw = AnswerRecordCodec.encode(badText);
        int at = indexOf(raw, "ok".getBytes(StandardCharsets.UTF_8));
        raw[at] = (byte) 0xff;
        refuse(raw, "bad UTF-8");
        AnswerStore.Record lone = sample("000000000003");
        lone.extraModelId = "\ud800";
        try {
            AnswerRecordCodec.encode(lone);
            throw new AssertionError("lone surrogate encoded");
        } catch (IOException expected) {
            // Refused before any write.
        }
    }

    private static void storeRoundTrip(Path dir, SecretKey key) throws IOException {
        AnswerFiles files = files(dir, key);
        AnswerStore store = files.load(() -> clock, AnswerFilesTest::nextId);
        AnswerStore.Answer a = store.ask("gpu", "How do GPUs work?", "Model", null);
        store.begin(a.id, "model-a");
        store.append(a.id, 0, "Many cores.".getBytes(StandardCharsets.UTF_8), false, null);
        store.note(a.id, null, "Studio", 4L, 12.5);
        AnswerStore.Answer b = store.ask("m1", "Phone lane", "Lane", null);
        AnswerStore again = files(dir, key).load(() -> clock, AnswerFilesTest::nextId);
        // Restart recovery: the answering computer answer pauses, the queued lane answer fails.
        AnswerStore.Answer resumed = again.get(a.id);
        if (!resumed.state.equals("paused") || !resumed.text.equals("Many cores.") || !(resumed.tps instanceof Double)
                || !again.get(b.id).state.equals("failed") || again.startupNotice() != AnswerStore.Notice.NONE) {
            throw new AssertionError("files did not round trip: " + resumed.state);
        }
        for (String name : names(dir)) {
            if (name.endsWith(".tmp")) throw new AssertionError("temporary file left: " + name);
        }
    }

    private static void damageIsMovedAside(Path dir, SecretKey key) throws IOException {
        AnswerFiles files = files(dir, key);
        AnswerStore store = files.load(() -> clock, AnswerFilesTest::nextId);
        String one = store.ask("gpu", "One", "Model", null).id;
        String two = store.ask("g1", "Two", "Model", null).id;
        String three = store.ask("g2", "Three", "Model", null).id;
        String four = store.ask("g3", "Four", "Model", null).id;
        String five = store.ask("phone", "Five", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(five)), new byte[AnswerFiles.MAX_FILE_BYTES + 1]); // oversized
        Path p1 = dir.resolve(AnswerFiles.fileName(one));
        byte[] body = Files.readAllBytes(p1);
        body[body.length - 1] ^= 1;
        Files.write(p1, body); // tampered tag
        Files.copy(dir.resolve(AnswerFiles.fileName(three)), dir.resolve(AnswerFiles.fileName(two)),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING); // another answer's file under this name
        byte[] magic = Files.readAllBytes(dir.resolve(AnswerFiles.fileName(three)));
        magic[0] = 'X';
        Files.write(dir.resolve(AnswerFiles.fileName(three)), magic);
        Files.write(dir.resolve("." + AnswerFiles.fileName(four) + ".0123456789abcdef.tmp"), new byte[] {1});
        AnswerStore loaded = files(dir, key).load(() -> clock, AnswerFilesTest::nextId);
        if (loaded.startupNotice() != AnswerStore.Notice.DAMAGED || loaded.get(one) != null || loaded.get(two) != null
                || loaded.get(three) != null || loaded.get(five) != null || loaded.get(four) == null) {
            throw new AssertionError("damaged files were not refused");
        }
        List<String> names = names(dir);
        for (String id : new String[] {one, two, three, five}) {
            if (names.contains(AnswerFiles.fileName(id))) throw new AssertionError("damaged file kept: " + id);
            boolean aside = false;
            for (String name : names) aside |= name.startsWith(AnswerFiles.fileName(id) + ".bad-");
            if (!aside) throw new AssertionError("damaged file not moved aside: " + id);
        }
        for (String name : names) if (name.endsWith(".tmp")) throw new AssertionError("temp not swept: " + name);
        AnswerStore clean = files(dir, key).load(() -> clock, AnswerFilesTest::nextId);
        if (clean.startupNotice() != AnswerStore.Notice.NONE) throw new AssertionError("rescan not clean");
        // A different key makes every file fail its tag, so they are moved aside, never trusted.
        AnswerStore otherKey = files(dir, aesKey()).load(() -> clock, AnswerFilesTest::nextId);
        if (otherKey.startupNotice() != AnswerStore.Notice.DAMAGED || otherKey.get(four) != null) {
            throw new AssertionError("a file sealed under another key was accepted");
        }
    }

    private static void readFaultsAreKept(Path dir, SecretKey key) throws IOException {
        AnswerFiles files = files(dir, key);
        AnswerStore store = files.load(() -> clock, AnswerFilesTest::nextId);
        String one = store.ask("gpu", "One", "Model", null).id;
        String two = store.ask("phone", "Two", "Model", null).id;
        // A keystore that cannot open anything is a read fault: every file stays.
        AnswerFiles.Aead broken = new AnswerFiles.Aead() {
            public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
                throw new IOException("keystore unavailable");
            }

            public byte[] open(byte[] aad, byte[] sealed) throws IOException {
                throw new IOException("keystore unavailable");
            }
        };
        AnswerStore blocked = new AnswerFiles(dir, broken, () -> clock, AnswerFiles.CHANNEL_SYNC)
                .load(() -> clock, AnswerFilesTest::nextId);
        if (blocked.startupNotice() != AnswerStore.Notice.UNREADABLE || !names(dir).contains(AnswerFiles.fileName(one))
                || !names(dir).contains(AnswerFiles.fileName(two))) {
            throw new AssertionError("a key fault moved files aside");
        }
        try {
            blocked.ask("g1", "New", "Model", null);
            throw new AssertionError("computer question allowed under a notice");
        } catch (AnswerStore.NoticeException expected) {
            // Blocked until a clean scan.
        }
        Path p1 = dir.resolve(AnswerFiles.fileName(one));
        Files.setPosixFilePermissions(p1, PosixFilePermissions.fromString("---------"));
        if (!Files.isReadable(p1)) {
            AnswerStore unreadable = files(dir, key).load(() -> clock, AnswerFilesTest::nextId);
            if (unreadable.startupNotice() != AnswerStore.Notice.UNREADABLE || !Files.exists(p1)
                    || unreadable.get(two) == null) {
                throw new AssertionError("an unreadable file was not kept");
            }
        } else {
            System.out.println("AnswerFilesTest: running with read access to every file; unreadable check skipped");
        }
        Files.setPosixFilePermissions(p1, PosixFilePermissions.fromString("rw-------"));
    }

    private static void failedWritesLeaveMemory(Path dir, SecretKey key) throws IOException {
        boolean[] failSync = {false};
        AnswerFiles files = new AnswerFiles(dir, new GcmAead(key), () -> clock, d -> {
            if (failSync[0]) throw new IOException("directory sync failed");
            AnswerFiles.CHANNEL_SYNC.sync(d);
        });
        AnswerStore store = files.load(() -> clock, AnswerFilesTest::nextId);
        String id = store.ask("gpu", "One", "Model", null).id;
        long rev = store.rev();
        failSync[0] = true;
        try {
            store.begin(id, null);
            throw new AssertionError("directory sync failure did not propagate");
        } catch (IOException expected) {
            // Memory is unchanged even though the replacement may be visible, as in Python.
        }
        if (store.rev() != rev || !store.get(id).state.equals("waiting")) throw new AssertionError("memory changed");
        failSync[0] = false;
        AnswerStore.Record lone = sample(nextId());
        lone.answer.requestId = "\udc00";
        try {
            files.write(lone);
            throw new AssertionError("unencodable record written");
        } catch (IOException expected) {
            // Nothing written.
        }
        for (String name : names(dir)) if (name.endsWith(".tmp")) throw new AssertionError("temp left: " + name);
    }

    private static void refusedRecordsAreMovedAside(Path dir, SecretKey key) throws IOException {
        AnswerFiles files = files(dir, key);
        AnswerStore.Record bad = sample(nextId());
        bad.answer.bytes = 99; // decodes, but the store's scan refuses it
        files.write(bad);
        AnswerStore loaded = files(dir, key).load(() -> clock, AnswerFilesTest::nextId);
        if (loaded.startupNotice() != AnswerStore.Notice.DAMAGED || names(dir).contains(AnswerFiles.fileName(bad.answer.id))) {
            throw new AssertionError("refused record not moved aside");
        }
        if (files(dir, key).load(() -> clock, AnswerFilesTest::nextId).startupNotice() != AnswerStore.Notice.NONE) {
            throw new AssertionError("rescan after a refused record not clean");
        }
    }

    private static void removalsAreRetried(Path dir, SecretKey key) throws IOException {
        AnswerFiles files = files(dir, key);
        int[] failures = {1};
        AnswerStore.Sink flaky = new AnswerStore.Sink() {
            public void write(AnswerStore.Record record) throws IOException {
                files.write(record);
            }

            public void remove(String answerId) throws IOException {
                if (failures[0]-- > 0) throw new IOException("busy");
                files.remove(answerId);
            }
        };
        AnswerStore store = AnswerStore.load(flaky, () -> clock, AnswerFilesTest::nextId, files.scan());
        String first = store.ask("gpu", "Question 0", "Model", null).id;
        store.cancel(first);
        for (int n = 1; n < AnswerStore.MAX_ANSWERS; n++) store.ask("gpu", "Question " + n, "Model", null);
        String second = store.ask("g1", "Over the limit", "Model", null).id;
        if (store.get(first) != null || !Files.exists(dir.resolve(AnswerFiles.fileName(first)))) {
            throw new AssertionError("first removal should have failed and kept the file");
        }
        store.cancel(second);
        store.ask("phone", "Retries the removal", "Model", null);
        if (Files.exists(dir.resolve(AnswerFiles.fileName(first)))) throw new AssertionError("removal not retried");
    }

    /** Whether a read-only directory refuses new files here (not as root). */
    private static boolean posixDenies(Path dir) throws IOException {
        Files.createDirectories(dir);
        readOnly(dir, true);
        try {
            Files.createFile(dir.resolve("x"));
            return false;
        } catch (IOException denied) {
            return true;
        } finally {
            readOnly(dir, false);
        }
    }

    private static void readOnly(Path dir, boolean on) throws IOException {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString(on ? "r-x------" : "rwx------"));
    }

    private static void stuckQuarantineHoldsTheId(Path dir, SecretKey key) throws IOException {
        AnswerStore.Record bad = sample("0000000000b1");
        bad.answer.bytes = 99;
        files(dir, key).write(bad);
        byte[] before = Files.readAllBytes(dir.resolve(AnswerFiles.fileName(bad.answer.id)));
        readOnly(dir, true);
        AnswerStore store;
        try {
            String[] offered = {"0000000000b1", "0000000000b2"};
            int[] next = {0};
            store = files(dir, key).load(() -> clock, () -> offered[Math.min(next[0]++, 1)]);
        } finally {
            readOnly(dir, false);
        }
        if (store.startupNotice() != AnswerStore.Notice.UNREADABLE) throw new AssertionError("stuck move not a read fault");
        String id = store.ask("phone", "Phone question", "Model", null).id;
        if (id.equals(bad.answer.id)
                || !java.util.Arrays.equals(before, Files.readAllBytes(dir.resolve(AnswerFiles.fileName(bad.answer.id))))) {
            throw new AssertionError("a kept refused file was reused or overwritten");
        }
    }

    private static void sweepIsRetriedAfterWrites(Path dir, SecretKey key) throws IOException {
        AnswerFiles files = files(dir, key);
        AnswerStore store = files.load(() -> clock, AnswerFilesTest::nextId);
        String id = store.ask("phone", "One", "Model", null).id;
        Path temp = dir.resolve("." + AnswerFiles.fileName(id) + ".00112233445566ff.tmp");
        Files.write(temp, new byte[] {1});
        readOnly(dir, true);
        AnswerFiles again = files(dir, key);
        try {
            again.scan();
        } finally {
            readOnly(dir, false);
        }
        if (!Files.exists(temp)) throw new AssertionError("sweep should have failed");
        AnswerStore.Record record = sample(nextId());
        again.write(record);
        if (Files.exists(temp)) throw new AssertionError("pending sweep not retried after a write");
    }

    private static void failedWritesKeepThePreviousFile(Path dir, SecretKey key) throws IOException {
        boolean[] failSeal = {false};
        GcmAead real = new GcmAead(key);
        AnswerFiles.Aead flaky = new AnswerFiles.Aead() {
            public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
                if (failSeal[0]) throw new IOException("keystore busy");
                return real.seal(aad, plaintext);
            }

            public byte[] open(byte[] aad, byte[] sealed) throws IOException {
                return real.open(aad, sealed);
            }
        };
        AnswerFiles files = new AnswerFiles(dir, flaky, () -> clock, AnswerFiles.CHANNEL_SYNC);
        AnswerStore store = files.load(() -> clock, AnswerFilesTest::nextId);
        String id = store.ask("gpu", "One", "Model", null).id;
        Path file = dir.resolve(AnswerFiles.fileName(id));
        byte[] before = Files.readAllBytes(file);
        failSeal[0] = true;
        expectUnchanged(store, id, file, before, dir, "seal failure");
        failSeal[0] = false;
        for (String step : new String[] {"write", "sync", "rename"}) {
            files.faults = at -> {
                if (at.equals(step)) throw new IOException(step + " failed");
            };
            expectUnchanged(store, id, file, before, dir, step + " failure");
        }
        // A failed new answer whose temp cannot be deleted: it never enters
        // history, and the next successful write in this instance cleans up.
        files.faults = at -> {
            if (at.equals("rename") || at.equals("cleanup")) throw new IOException(at + " failed");
        };
        long rev = store.rev();
        int count = store.snapshot().answers.size();
        try {
            store.ask("gpu", "Two", "Model", null);
            throw new AssertionError("failed new answer did not propagate");
        } catch (IOException expected) {
            // Nothing is added.
        }
        if (store.rev() != rev || store.snapshot().answers.size() != count) {
            throw new AssertionError("failed new answer entered history");
        }
        int temps = 0;
        for (String name : names(dir)) if (name.endsWith(".tmp")) temps++;
        if (temps != 1) throw new AssertionError("expected one leftover temp, found " + temps);
        files.faults = at -> { };
        store.begin(id, null);
        for (String name : names(dir)) if (name.endsWith(".tmp")) throw new AssertionError("cleanup not retried: " + name);
    }

    private static void temporaryFileFailureKeepsThePreviousFile(Path dir, SecretKey key) throws IOException {
        AnswerStore store = files(dir, key).load(() -> clock, AnswerFilesTest::nextId);
        String id = store.ask("gpu", "One", "Model", null).id;
        Path file = dir.resolve(AnswerFiles.fileName(id));
        byte[] before = Files.readAllBytes(file);
        readOnly(dir, true);
        try {
            expectUnchanged(store, id, file, before, dir, "temporary file failure");
        } finally {
            readOnly(dir, false);
        }
    }

    /** Keystore can fail with an unchecked ProviderException; it must act like any other key fault. */
    private static void uncheckedKeystoreFaults(Path dir, SecretKey key) throws IOException {
        boolean[] fail = {false};
        GcmAead real = new GcmAead(key);
        AnswerFiles.Aead provider = new AnswerFiles.Aead() {
            public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
                if (fail[0]) throw new java.security.ProviderException("keystore service unreachable");
                return real.seal(aad, plaintext);
            }

            public byte[] open(byte[] aad, byte[] sealed) throws IOException {
                if (fail[0]) throw new java.security.ProviderException("keystore service unreachable");
                return real.open(aad, sealed);
            }
        };
        AnswerStore store = new AnswerFiles(dir, provider, () -> clock, AnswerFiles.CHANNEL_SYNC)
                .load(() -> clock, AnswerFilesTest::nextId);
        String id = store.ask("gpu", "One", "Model", null).id;
        Path file = dir.resolve(AnswerFiles.fileName(id));
        byte[] before = Files.readAllBytes(file);
        fail[0] = true;
        expectUnchanged(store, id, file, before, dir, "unchecked seal failure");
        AnswerStore blocked = new AnswerFiles(dir, provider, () -> clock, AnswerFiles.CHANNEL_SYNC)
                .load(() -> clock, AnswerFilesTest::nextId);
        if (blocked.startupNotice() != AnswerStore.Notice.UNREADABLE || !Files.exists(file)) {
            throw new AssertionError("an unchecked key fault did not keep the file as unreadable");
        }
    }

    /** A damaged file that was moved aside is damaged, even if the directory sync then fails. */
    private static void movedAsideDespiteDirSyncFailure(Path dir, SecretKey key) throws IOException {
        Files.createDirectories(dir);
        String name = AnswerFiles.fileName("0000000000d1");
        Files.write(dir.resolve(name), new byte[] {'X'});
        AnswerStore store = new AnswerFiles(dir, new GcmAead(key), () -> clock, d -> {
            throw new IOException("directory sync failed");
        }).load(() -> clock, AnswerFilesTest::nextId);
        if (store.startupNotice() != AnswerStore.Notice.DAMAGED || Files.exists(dir.resolve(name))) {
            throw new AssertionError("a moved-aside file was not reported as damaged: " + store.startupNotice());
        }
    }

    /** A recovery write that hits an unchecked Keystore fault never fails the later save it rides on. */
    private static void uncheckedRecoveryFaultKeepsTheSave(Path dir, SecretKey key) throws IOException {
        String pending = files(dir, key).load(() -> clock, AnswerFilesTest::nextId)
                .ask("phone", "Interrupted", "Model", null).id;
        String target = AnswerFiles.fileName(pending);
        boolean[] fail = {true};
        GcmAead real = new GcmAead(key);
        AnswerFiles.Aead provider = new AnswerFiles.Aead() {
            public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
                if (fail[0] && new String(aad, java.nio.charset.StandardCharsets.ISO_8859_1).endsWith(target)) {
                    throw new java.security.ProviderException("keystore service unreachable");
                }
                return real.seal(aad, plaintext);
            }

            public byte[] open(byte[] aad, byte[] sealed) throws IOException {
                return real.open(aad, sealed);
            }
        };
        AnswerStore store = new AnswerFiles(dir, provider, () -> clock, AnswerFiles.CHANNEL_SYNC)
                .load(() -> clock, AnswerFilesTest::nextId);
        if (!store.pendingRecoveries().contains(pending)) {
            throw new AssertionError("the interrupted answer has no pending recovery");
        }
        long rev = store.rev();
        String saved = store.ask("gpu", "Later", "Model", null).id;
        if (store.rev() <= rev || store.get(saved) == null || !store.pendingRecoveries().contains(pending)) {
            throw new AssertionError("a failed recovery write changed the outcome of the save");
        }
        fail[0] = false;
        store.ask("phone", "Next", "Model", null);
        if (!store.pendingRecoveries().isEmpty()) throw new AssertionError("recovery not retried on the next save");
    }

    private static void expectUnchanged(AnswerStore store, String id, Path file, byte[] before, Path dir, String what)
            throws IOException {
        long rev = store.rev();
        try {
            store.begin(id, null);
            throw new AssertionError(what + " did not propagate");
        } catch (IOException expected) {
            // The store and the file stay as they were.
        }
        if (store.rev() != rev || !store.get(id).state.equals("waiting")
                || !java.util.Arrays.equals(before, Files.readAllBytes(file))) {
            throw new AssertionError(what + " changed memory or the previous file");
        }
        for (String name : names(dir)) if (name.endsWith(".tmp")) throw new AssertionError("temp left: " + name);
    }

    private static void quarantinesNeverReplaceEachOther(Path dir, SecretKey key) throws IOException {
        Files.createDirectories(dir);
        String name = AnswerFiles.fileName("0000000000c1");
        for (int round = 0; round < 3; round++) {
            Files.write(dir.resolve(name), new byte[] {'X', (byte) round});
            files(dir, key).scan(); // the same fixed clock every time
        }
        int aside = 0;
        for (String entry : names(dir)) if (entry.startsWith(name + ".bad-")) aside++;
        if (aside != 3) throw new AssertionError("quarantined copies were replaced: " + aside);
    }

    private static AnswerFiles files(Path dir, SecretKey key) {
        return new AnswerFiles(dir, new GcmAead(key), () -> clock, AnswerFiles.CHANNEL_SYNC);
    }

    private static SecretKey aesKey() throws IOException {
        try {
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static String nextId() {
        return String.format("%012x", ++ids);
    }

    private static AnswerStore.Record sample(String id) {
        AnswerStore.Answer a = new AnswerStore.Answer();
        a.id = id;
        a.pane = "gpu";
        a.question = "Saved question";
        a.state = "queued";
        a.model = "Model";
        a.asked = 1_700_000_000L;
        a.rev = 1;
        AnswerStore.Record r = new AnswerStore.Record();
        r.answer = a;
        r.seq = 1;
        return r;
    }

    private static void refuse(byte[] data, String what) {
        if (AnswerRecordCodec.decode(data) != null) throw new AssertionError("decoded " + what);
    }

    private static int indexOf(byte[] data, byte[] part) {
        outer:
        for (int i = 0; i + part.length <= data.length; i++) {
            for (int j = 0; j < part.length; j++) if (data[i + j] != part[j]) continue outer;
            return i;
        }
        throw new AssertionError("not found");
    }

    private static List<String> names(Path dir) throws IOException {
        List<String> out = new ArrayList<>();
        try (Stream<Path> list = Files.list(dir)) {
            list.forEach(p -> out.add(p.getFileName().toString()));
        }
        return out;
    }
}
