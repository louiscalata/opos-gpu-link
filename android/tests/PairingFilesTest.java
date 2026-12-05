// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

public final class PairingFilesTest {
    private static final class Fake implements AnswerFiles.Aead {
        byte key = 7;
        public byte[] seal(byte[] aad, byte[] plain) throws IOException {
            byte[] out = Arrays.copyOf(plain, plain.length + 32);
            byte[] tag = tag(aad, plain);
            System.arraycopy(tag, 0, out, plain.length, tag.length);
            return out;
        }
        public byte[] open(byte[] aad, byte[] sealed) throws IOException {
            if (sealed.length < 32) throw new AnswerFiles.AuthException("short");
            byte[] plain = Arrays.copyOf(sealed, sealed.length - 32);
            if (!MessageDigest.isEqual(tag(aad, plain), Arrays.copyOfRange(sealed, plain.length, sealed.length)))
                throw new AnswerFiles.AuthException("tag");
            return plain;
        }
        private byte[] tag(byte[] aad, byte[] plain) throws IOException {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                digest.update(key);
                digest.update(aad);
                digest.update(plain);
                return digest.digest();
            } catch (java.security.GeneralSecurityException e) { throw new IOException(e); }
        }
    }
    private static PairingState.Computer computer(int n) {
        byte[] key = new byte[32];
        key[0] = (byte) n;
        return new PairingState.Computer("Computer " + n, key);
    }
    private static void check(boolean ok, String name) { if (!ok) throw new AssertionError(name); }
    private static void damaged(PairingFiles files) throws IOException {
        PairingFiles.Result result = files.load();
        check(result.status == PairingFiles.Status.DAMAGED && result.computers.isEmpty(), "damaged");
    }
    private static byte[] plain(int version, int count, int labelLength, int keyLength, boolean trailing)
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(version);
        out.writeInt(count);
        if (count == 1) {
            out.writeShort(labelLength);
            for (int i = 0; i < labelLength; i++) out.writeByte('a');
            out.writeByte(keyLength);
            for (int i = 0; i < keyLength; i++) out.writeByte(i);
        }
        if (trailing) out.writeByte(99);
        return bytes.toByteArray();
    }
    private static void file(Path dir, Fake fake, byte[] plain) throws IOException {
        byte[] aad = java.nio.ByteBuffer.allocate(4 + 4 + PairingFiles.NAME.length())
                .put("GLP1".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(1)
                .put(PairingFiles.NAME.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).array();
        byte[] sealed = fake.seal(aad, plain);
        byte[] body = Arrays.copyOf("GLP1".getBytes(java.nio.charset.StandardCharsets.US_ASCII), 4 + sealed.length);
        System.arraycopy(sealed, 0, body, 4, sealed.length);
        Files.write(dir.resolve(PairingFiles.NAME), body);
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("pairing-files-test");
        Fake fake = new Fake();
        PairingFiles files = new PairingFiles(dir, fake, AnswerFiles.CHANNEL_SYNC);
        check(files.load().status == PairingFiles.Status.NONE, "missing");
        PairingState.Computer first = computer(1), second = computer(2), third = computer(3);
        files.save(first);
        files.save(second);
        files.save(third);
        List<PairingState.Computer> saved = files.load().computers;
        check(saved.size() == 3 && saved.get(0).id().equals(first.id())
                && saved.get(1).id().equals(second.id()) && saved.get(2).id().equals(third.id()), "save order");
        PairingState state = new PairingState(saved, 1000, () -> 0, n -> new byte[n], () -> true,
                null, files);
        check(state.view().computers.size() == 3
                && state.view().computers.get(1).id.equals(second.id()), "loaded state");
        Path path = dir.resolve(PairingFiles.NAME);
        byte[] before = Files.readAllBytes(path);
        try { files.save(second); throw new AssertionError("duplicate"); } catch (IOException expected) { }
        check(Arrays.equals(before, Files.readAllBytes(path)), "duplicate unchanged");
        files.forget(computer(9).id());
        check(Arrays.equals(before, Files.readAllBytes(path)), "nonmatch unchanged");
        for (String step : List.of("write", "sync", "move")) {
            files.faults = at -> { if (at.equals(step)) throw new IOException(step); };
            try { files.save(computer(4)); throw new AssertionError(step); } catch (IOException expected) { }
            check(Arrays.equals(before, Files.readAllBytes(path)), step + " unchanged");
        }
        files.faults = at -> { };
        boolean[] fail = {true};
        PairingFiles syncFiles = new PairingFiles(dir, fake, d -> {
            if (fail[0]) { fail[0] = false; throw new IOException("dir sync"); }
            AnswerFiles.CHANNEL_SYNC.sync(d);
        });
        try { syncFiles.save(computer(4)); throw new AssertionError("dir sync"); } catch (IOException expected) { }
        check(Arrays.equals(before, Files.readAllBytes(path)), "dir sync rollback");
        Files.write(dir.resolve("." + PairingFiles.NAME + ".123.tmp"), new byte[] {1});
        files.load();
        check(!Files.exists(dir.resolve("." + PairingFiles.NAME + ".123.tmp")), "temp sweep");
        files.forget(second.id());
        saved = files.load().computers;
        check(saved.size() == 2 && saved.get(0).id().equals(first.id())
                && saved.get(1).id().equals(third.id()), "forget middle");
        files.forget(first.id());
        files.forget(third.id());
        check(files.load().status == PairingFiles.Status.NONE, "forget last");
        files.save(first);
        files.clear();
        check(files.load().status == PairingFiles.Status.NONE, "clear");
        Files.write(path, new byte[] {1}); damaged(files);
        Files.write(path, new byte[] {'G','L','P','1', 1}); damaged(files);
        file(dir, fake, plain(2, 1, 1, 32, false)); damaged(files);
        file(dir, fake, plain(1, 1, 1, 31, false)); damaged(files);
        file(dir, fake, plain(1, 1, 0, 32, false)); damaged(files);
        file(dir, fake, plain(1, 17, 0, 0, false)); damaged(files);
        file(dir, fake, plain(1, 1, 1, 32, true)); damaged(files);
        file(dir, fake, plain(1, 1, 1, 32, false));
        byte[] truncated = Files.readAllBytes(path);
        Files.write(path, Arrays.copyOf(truncated, truncated.length - 1)); damaged(files);
        Files.write(path, truncated);
        truncated[10] ^= 1; Files.write(path, truncated); damaged(files);
        file(dir, fake, plain(1, 1, 1, 32, false));
        fake.key = 8; damaged(files); fake.key = 7;
        Files.write(path, new byte[10000]); damaged(files);
        check(Files.exists(path), "damage retained");
        files.clear();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(1); out.writeInt(2);
        for (int i = 1; i <= 2; i++) {
            out.writeShort(1); out.writeByte('a' + i); out.writeByte(32);
            byte[] key = new byte[32]; key[0] = (byte) i; out.write(key);
        }
        file(dir, fake, bytes.toByteArray());
        check(files.load().computers.size() == 2, "two records");
        files.forget(first.id());
        check(files.load().computers.size() == 1, "forget matching one");
        System.out.println("PairingFilesTest passed");
    }
}
