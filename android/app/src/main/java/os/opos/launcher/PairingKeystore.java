// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;

/** Android-only pairing key and no-backup directory wiring. */
final class PairingKeystore {
    private static final String ALIAS = "gpu-link-pairing-v1";

    private PairingKeystore() {}

    static PairingFiles files(Context context) throws IOException {
        Path dir = new File(context.getNoBackupFilesDir(), "pairing").toPath();
        AnswerKeystore.KeyResult key = AnswerKeystore.keyResult(ALIAS,
                () -> PairingFiles.resetBeforeNewKey(dir, AnswerKeystore::fsyncDir));
        return new PairingFiles(dir, new GcmAead(key.key), AnswerKeystore::fsyncDir);
    }
}
