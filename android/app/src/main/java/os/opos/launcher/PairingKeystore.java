// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import android.content.Context;
import java.io.File;
import java.io.IOException;

/** Android-only pairing key and no-backup directory wiring. */
final class PairingKeystore {
    private static final String ALIAS = "gpu-link-pairing-v1";

    private PairingKeystore() {}

    static PairingFiles files(Context context) throws IOException {
        AnswerKeystore.KeyResult key = AnswerKeystore.keyResult(ALIAS);
        return new PairingFiles(new File(context.getNoBackupFilesDir(), "pairing").toPath(),
                new GcmAead(key.key), AnswerKeystore::fsyncDir, key.created);
    }
}
