// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.FileDescriptor;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import javax.crypto.KeyGenerator;

/**
 * The Play build's answer files: an AES-256-GCM key that never leaves Android Keystore, and the answer
 * directory under {@code noBackupFilesDir}, so neither backups nor device transfer copy it (the manifest
 * also turns backup off). Losing the key makes every file fail its tag; the scan then moves them aside.
 */
final class AnswerKeystore {
    static final String ALIAS = "gpu-link-answers-v1";

    private AnswerKeystore() {}

    static AnswerFiles files(Context context) throws IOException {
        return new AnswerFiles(new java.io.File(context.getNoBackupFilesDir(), "answers").toPath(),
                new GcmAead(key(ALIAS)), System::currentTimeMillis, AnswerKeystore::fsyncDir);
    }

    static final class KeyResult {
        final Key key;
        final boolean created;
        KeyResult(Key key, boolean created) { this.key = key; this.created = created; }
    }

    static KeyResult keyResult(String alias) throws IOException {
        return keyResult(alias, () -> { });
    }

    interface BeforeCreate { void run() throws IOException; }

    static KeyResult keyResult(String alias, BeforeCreate beforeCreate) throws IOException {
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            Key existing = store.getKey(alias, null);
            if (existing != null) return new KeyResult(existing, false);
            beforeCreate.run();
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build());
            return new KeyResult(generator.generateKey(), true);
        } catch (GeneralSecurityException | java.security.ProviderException e) {
            // ProviderException (unchecked) covers an unreachable keystore service.
            throw new IOException("key " + alias, e);
        }
    }

    static Key key(String alias) throws IOException { return keyResult(alias).key; }

    static void fsyncDir(java.nio.file.Path dir) throws IOException {
        try {
            FileDescriptor fd = Os.open(dir.toString(), OsConstants.O_RDONLY, 0);
            try {
                Os.fsync(fd);
            } finally {
                Os.close(fd);
            }
        } catch (ErrnoException e) {
            throw new IOException("directory sync", e);
        }
    }
}
