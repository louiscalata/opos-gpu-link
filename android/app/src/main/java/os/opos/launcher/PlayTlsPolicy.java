package os.opos.launcher;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.KeyPairGenerator;
import java.security.InvalidAlgorithmParameterException;
import java.security.spec.AlgorithmParameterSpec;
import java.time.Instant;
import java.util.Date;
import javax.net.ssl.SSLEngine;

final class PlayTlsPolicy {
    static final String[] PROTOCOLS = {"TLSv1.3"};
    // docs/PLAY-FLAVOR.md, "When no TLS key pair exists": certificate validity and one fallback.
    static final Date NOT_BEFORE = Date.from(Instant.parse("1970-01-01T00:00:00Z"));
    static final Date NOT_AFTER = Date.from(Instant.parse("2099-12-31T00:00:00Z"));
    static final Date RETRY_NOT_AFTER = Date.from(Instant.parse("2049-12-31T00:00:00Z"));

    static final class EndDateRejected extends Exception {
        EndDateRejected(Throwable cause) { super(cause); }
    }

    interface Generator {
        void generate(Date notAfter) throws Exception;
    }

    interface Store {
        boolean keyPresent() throws Exception;
        boolean resetPending() throws Exception;
        void markResetPending() throws Exception;
        void generate(Date end) throws Exception;
        void reload() throws Exception;
        CertificateData certificate() throws Exception;
        void buildContext() throws Exception;
    }

    static final class CertificateData {
        final byte[] der;
        final Date notAfter;
        CertificateData(byte[] der, Date notAfter) {
            this.der = der.clone();
            this.notAfter = new Date(notAfter.getTime());
        }
    }

    static final class Loaded {
        final byte[] fingerprint;
        final Date notAfter;
        final boolean newLinkKey;

        Loaded(byte[] fingerprint, Date notAfter, boolean newLinkKey) {
            this.fingerprint = fingerprint.clone();
            this.notAfter = new Date(notAfter.getTime());
            this.newLinkKey = newLinkKey;
        }
    }

    static Loaded load(Store store) throws Exception {
        boolean missing = !store.keyPresent();
        if (missing) {
            store.markResetPending();
            generate(store::generate);
            store.reload();
        }
        CertificateData certificate = store.certificate();
        if (certificate == null) throw new IllegalStateException("TLS certificate missing");
        store.buildContext();
        return new Loaded(fingerprint(certificate.der), certificate.notAfter,
                missing || store.resetPending());
    }

    static void generate(Generator generator) throws Exception {
        try {
            generator.generate(new Date(NOT_AFTER.getTime()));
            return;
        } catch (EndDateRejected first) {
            try {
                generator.generate(new Date(RETRY_NOT_AFTER.getTime()));
                return;
            } catch (Exception second) {
                second.addSuppressed(first);
                throw second;
            }
        }
    }

    static void initializeAndGenerate(KeyPairGenerator generator, AlgorithmParameterSpec spec)
            throws InvalidAlgorithmParameterException {
        generator.initialize(spec);
        generator.generateKeyPair();
    }

    static void requireTls13(SSLEngine engine) {
        engine.setEnabledProtocols(PROTOCOLS.clone());
    }

    static byte[] fingerprint(byte[] der) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(der);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private PlayTlsPolicy() {}
}
