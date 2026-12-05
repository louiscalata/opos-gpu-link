// SPDX-License-Identifier: Apache-2.0
package os.opos.launcher;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-GCM with a 128-bit tag and a 12-byte IV chosen by the cipher, as Android Keystore requires. Sealed
 * bytes are the IV followed by the ciphertext and tag. The key may be a Keystore key or, in host tests, a
 * plain AES key.
 */
final class GcmAead implements AnswerFiles.Aead {
    static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final Key key;

    GcmAead(Key key) {
        this.key = key;
    }

    @Override
    public byte[] seal(byte[] aad, byte[] plaintext) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length != IV_BYTES) throw new IOException("unexpected IV");
            cipher.updateAAD(aad);
            byte[] sealed = cipher.doFinal(plaintext);
            byte[] out = Arrays.copyOf(iv, IV_BYTES + sealed.length);
            System.arraycopy(sealed, 0, out, IV_BYTES, sealed.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IOException("seal", e);
        }
    }

    @Override
    public byte[] open(byte[] aad, byte[] sealed) throws IOException {
        if (sealed.length < IV_BYTES + TAG_BITS / 8) throw new AnswerFiles.AuthException("short");
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES));
            cipher.updateAAD(aad);
            return cipher.doFinal(sealed, IV_BYTES, sealed.length - IV_BYTES);
        } catch (AEADBadTagException e) {
            throw new AnswerFiles.AuthException("tag");
        } catch (GeneralSecurityException e) {
            throw new IOException("open", e);
        }
    }
}
