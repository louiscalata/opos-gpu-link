// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Encrypted answer files for {@link AnswerStore}: one file per answer, {@code ai-answer-<id>.bin}, holding
 * {@code GLA1}, then the AEAD output (IV, ciphertext, tag) of one {@link AnswerRecordCodec} record. The
 * magic and the file name are the associated data, so a file copied under another answer's name fails.
 *
 * <p>Like the Python Store, a write goes to a temporary file in the same directory, is synced, replaces the
 * answer's file atomically, and then syncs the directory; any failure throws, so the store keeps its memory
 * unchanged. A scan first deletes leftover temporary files. A file that cannot be read stays where it is and
 * counts as unreadable. A file that reads but fails the magic, the tag, the size limit, or the codec is moved
 * aside to {@code <name>.bad-<millis>} and counts as damaged, as are saves the store's scan refuses. One
 * process owns the directory, so there are no lock files.
 */
final class AnswerFiles implements AnswerStore.Sink {
    static final byte[] MAGIC = "GLA1".getBytes(StandardCharsets.US_ASCII);
    static final int MAX_FILE_BYTES = MAGIC.length + GcmAead.IV_BYTES + AnswerRecordCodec.MAX_BYTES + 16;
    private static final Pattern NAME = Pattern.compile("ai-answer-([0-9a-f]{12})\\.bin");
    private static final Pattern TEMP = Pattern.compile("\\.ai-answer-[0-9a-f]{12}\\.bin\\.[0-9a-f]{16}\\.tmp");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Authenticated encryption under a key the app never sees outside its keystore. */
    interface Aead {
        byte[] seal(byte[] aad, byte[] plaintext) throws IOException;

        /** Throws {@link AuthException} when the bytes are not this key's output for this data. */
        byte[] open(byte[] aad, byte[] sealed) throws IOException;
    }

    /** Sealed bytes that fail authentication: damage, not a read fault. */
    static final class AuthException extends IOException {
        AuthException(String message) {
            super(message);
        }
    }

    /** Make a directory's entries durable. */
    interface DirSync {
        void sync(Path dir) throws IOException;
    }

    /** The JVM's way to sync a directory on Linux; Android passes an {@code Os.fsync} one. */
    static final DirSync CHANNEL_SYNC = dir -> {
        try (FileChannel channel = FileChannel.open(dir, StandardOpenOption.READ)) {
            channel.force(true);
        }
    };

    private final Path dir;
    private final Aead aead;
    private final LongSupplier clockMillis;
    private final DirSync dirSync;

    AnswerFiles(Path dir, Aead aead, LongSupplier clockMillis, DirSync dirSync) {
        this.dir = dir;
        this.aead = aead;
        this.clockMillis = clockMillis;
        this.dirSync = dirSync;
    }

    static String fileName(String answerId) {
        return "ai-answer-" + answerId + ".bin";
    }

    /** Scan, build the store, then move aside the saves its scan refused. */
    AnswerStore load(LongSupplier storeClockMillis, Supplier<String> ids) throws IOException {
        AnswerStore store = AnswerStore.load(this, storeClockMillis, ids, scan());
        for (String id : store.refused()) moveAside(dir.resolve(fileName(id)));
        return store;
    }

    @Override
    public void write(AnswerStore.Record record) throws IOException {
        String name = fileName(record.answer.id);
        if (!NAME.matcher(name).matches()) throw new IOException("answer id");
        byte[] sealed = aead.seal(aad(name), AnswerRecordCodec.encode(record));
        byte[] body = Arrays.copyOf(MAGIC, MAGIC.length + sealed.length);
        System.arraycopy(sealed, 0, body, MAGIC.length, sealed.length);
        Files.createDirectories(dir);
        byte[] suffix = new byte[8];
        RANDOM.nextBytes(suffix);
        Path temp = dir.resolve("." + name + "." + hex(suffix) + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                out.write(body);
                out.getFD().sync();
            }
            try {
                Files.move(temp, dir.resolve(name), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                throw new IOException("atomic replace unsupported", e);
            }
            dirSync.sync(dir);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public void remove(String answerId) throws IOException {
        Files.deleteIfExists(dir.resolve(fileName(answerId)));
    }

    /** Every answer file, in name order, as the store's scan takes it. */
    List<AnswerStore.Saved> scan() throws IOException {
        Files.createDirectories(dir);
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(dir)) {
            for (Path entry : entries) names.add(entry.getFileName().toString());
        }
        Collections.sort(names);
        List<AnswerStore.Saved> saved = new ArrayList<>();
        for (String name : names) {
            if (TEMP.matcher(name).matches()) {
                try {
                    Files.deleteIfExists(dir.resolve(name));
                } catch (IOException later) {
                    // Retried at the next scan; a leftover temporary file is never read as an answer.
                }
                continue;
            }
            Matcher match = NAME.matcher(name);
            if (!match.matches()) continue;
            AnswerStore.Saved item = read(match.group(1), dir.resolve(name));
            if (item != null) saved.add(item);
        }
        return saved;
    }

    private AnswerStore.Saved read(String id, Path path) {
        byte[] body;
        try {
            body = readAtMost(path, MAX_FILE_BYTES + 1);
        } catch (NoSuchFileException gone) {
            return null;
        } catch (IOException fault) {
            return AnswerStore.Saved.unreadable(id);
        }
        if (body.length > MAX_FILE_BYTES || body.length < MAGIC.length
                || !Arrays.equals(Arrays.copyOf(body, MAGIC.length), MAGIC)) {
            return damaged(id, path);
        }
        byte[] plain;
        try {
            plain = aead.open(aad(path.getFileName().toString()), Arrays.copyOfRange(body, MAGIC.length, body.length));
        } catch (AuthException forged) {
            return damaged(id, path);
        } catch (IOException keyFault) {
            return AnswerStore.Saved.unreadable(id);
        }
        AnswerStore.Record record = AnswerRecordCodec.decode(plain);
        return record == null ? damaged(id, path) : AnswerStore.Saved.record(id, record);
    }

    /** Up to {@code limit} bytes, so an oversized file is never read whole. */
    private static byte[] readAtMost(Path path, int limit) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[limit];
            int length = 0;
            while (length < limit) {
                int count = in.read(buffer, length, limit - length);
                if (count < 0) break;
                length += count;
            }
            return Arrays.copyOf(buffer, length);
        }
    }

    /** Move a damaged file aside; if that fails, keep it in place as unreadable. */
    private AnswerStore.Saved damaged(String id, Path path) {
        return moveAside(path) ? AnswerStore.Saved.damaged(id) : AnswerStore.Saved.unreadable(id);
    }

    private boolean moveAside(Path path) {
        try {
            Path aside = path.resolveSibling(path.getFileName() + ".bad-" + Math.max(0, clockMillis.getAsLong()));
            Files.move(path, aside, StandardCopyOption.ATOMIC_MOVE);
            dirSync.sync(dir);
            return true;
        } catch (NoSuchFileException gone) {
            return true;
        } catch (IOException fault) {
            return false;
        }
    }

    private static byte[] aad(String name) {
        byte[] raw = name.getBytes(StandardCharsets.US_ASCII);
        byte[] out = Arrays.copyOf(MAGIC, MAGIC.length + raw.length);
        System.arraycopy(raw, 0, out, MAGIC.length, raw.length);
        return out;
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format("%02x", b & 0xff));
        return out.toString();
    }
}
