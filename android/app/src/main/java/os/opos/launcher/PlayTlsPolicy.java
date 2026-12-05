package os.opos.launcher;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;

final class PlayTlsPolicy {
    static final String[] PROTOCOLS = {"TLSv1.3"};
    static final Date NOT_BEFORE = Date.from(Instant.parse("1970-01-01T00:00:00Z"));
    static final Date NOT_AFTER = Date.from(Instant.parse("2099-12-31T00:00:00Z"));
    static final Date RETRY_NOT_AFTER = Date.from(Instant.parse("2049-12-31T00:00:00Z"));

    interface Generator {
        void generate(Date notAfter) throws Exception;
    }

    static Date generate(Generator generator) throws Exception {
        try {
            generator.generate(new Date(NOT_AFTER.getTime()));
            return new Date(NOT_AFTER.getTime());
        } catch (Exception first) {
            try {
                generator.generate(new Date(RETRY_NOT_AFTER.getTime()));
                return new Date(RETRY_NOT_AFTER.getTime());
            } catch (Exception second) {
                second.addSuppressed(first);
                throw second;
            }
        }
    }

    static byte[] fingerprint(byte[] der) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(der);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static boolean newLinkKey(boolean keyPresent) {
        return !keyPresent;
    }

    private PlayTlsPolicy() {}
}
