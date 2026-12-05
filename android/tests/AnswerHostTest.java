package os.opos.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The recovery step for the two start-up notices, and a failed open that is retried. */
final class AnswerHostTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("answer-host");
        try {
            openIsRetried(dir.resolve("open"));
            checkAgainClearsANotice(dir.resolve("check"));
            failedCheckKeepsTheNotice(dir.resolve("fail"));
            unreadableClearsWhenAccessReturns(dir.resolve("unreadable"));
        } finally {
            try (var walk = Files.walk(dir)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        System.out.println("AnswerHostTest: OK");
    }

    private static void openIsRetried(Path dir) throws Exception {
        List<Integer> opens = new ArrayList<>();
        AnswerHost host = new AnswerHost(() -> {
            opens.add(1);
            if (opens.size() == 1) throw new IOException("keystore busy");
            return files(dir).load(System::currentTimeMillis, () -> "0000000000a1");
        });
        try {
            host.store();
            throw new AssertionError("first open should fail");
        } catch (IOException expected) {
        }
        if (host.store() == null || opens.size() != 2) throw new AssertionError("open was not retried");
    }

    private static void checkAgainClearsANotice(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        AnswerFiles files = new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC);
        AnswerStore first = files.load(System::currentTimeMillis, () -> "0000000000b1");
        String id = first.ask("gpu", "One", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(id)), new byte[] {'X'});
        AnswerHost host = new AnswerHost(() ->
                new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                        .load(System::currentTimeMillis, () -> "0000000000b2"));
        if (host.store().startupNotice() != AnswerStore.Notice.DAMAGED) {
            throw new AssertionError("expected a damaged notice");
        }
        if (!host.checkAgain() || host.store().startupNotice() != AnswerStore.Notice.NONE) {
            throw new AssertionError("check again did not clear the notice");
        }
    }

    private static void failedCheckKeepsTheNotice(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        String id = new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                .load(System::currentTimeMillis, () -> "0000000000c1").ask("gpu", "One", "Model", null).id;
        Files.write(dir.resolve(AnswerFiles.fileName(id)), new byte[] {'X'});
        boolean[] fail = {false};
        AnswerHost host = new AnswerHost(() -> {
            if (fail[0]) throw new IOException("keystore busy");
            return new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                    .load(System::currentTimeMillis, () -> "0000000000c2");
        });
        AnswerStore blocked = host.store();
        if (blocked.startupNotice() != AnswerStore.Notice.DAMAGED) throw new AssertionError("expected a damaged notice");
        fail[0] = true;
        if (host.checkAgain() || host.store() != blocked) {
            throw new AssertionError("a failed check must keep the store and its notice");
        }
        fail[0] = false;
        if (!host.checkAgain() || host.store().startupNotice() != AnswerStore.Notice.NONE) {
            throw new AssertionError("a later check should clear the notice");
        }
    }

    /** A key fault keeps the files; once the key works again, Check again reads them back. */
    private static void unreadableClearsWhenAccessReturns(Path dir) throws Exception {
        javax.crypto.SecretKey key = aes();
        String id = new AnswerFiles(dir, new GcmAead(key), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC)
                .load(System::currentTimeMillis, () -> "0000000000d1").ask("gpu", "Kept", "Model", null).id;
        boolean[] broken = {true};
        GcmAead real = new GcmAead(key);
        AnswerFiles.Aead keystore = new AnswerFiles.Aead() {
            public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
                if (broken[0]) throw new IOException("keystore unavailable");
                return real.seal(aad, plaintext);
            }

            public byte[] open(byte[] aad, byte[] sealed) throws IOException {
                if (broken[0]) throw new IOException("keystore unavailable");
                return real.open(aad, sealed);
            }
        };
        AnswerHost host = new AnswerHost(() -> new AnswerFiles(dir, keystore, System::currentTimeMillis,
                AnswerFiles.CHANNEL_SYNC).load(System::currentTimeMillis, () -> "0000000000d2"));
        if (host.store().startupNotice() != AnswerStore.Notice.UNREADABLE) throw new AssertionError("expected unreadable");
        if (host.checkAgain()) throw new AssertionError("still unreadable while the key is down");
        broken[0] = false;
        if (!host.checkAgain() || host.store().get(id) == null) {
            throw new AssertionError("the kept answer should come back once the key works");
        }
    }

    private static AnswerFiles files(Path dir) throws IOException {
        return new AnswerFiles(dir, new GcmAead(aes()), System::currentTimeMillis, AnswerFiles.CHANNEL_SYNC);
    }

    private static javax.crypto.SecretKey aes() throws IOException {
        try {
            javax.crypto.KeyGenerator generator = javax.crypto.KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
    }
}
