package os.opos.launcher;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Date;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;

final class PlayTlsIdentity {
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "play_tls_identity";

    static final class Result {
        final SSLContext context;
        final byte[] certificateFingerprint;
        final boolean newLinkKey;
        final Date certificateNotAfter;

        Result(SSLContext context, byte[] certificateFingerprint, boolean newLinkKey, Date certificateNotAfter) {
            this.context = context;
            this.certificateFingerprint = certificateFingerprint.clone();
            this.newLinkKey = newLinkKey;
            this.certificateNotAfter = certificateNotAfter;
        }
    }

    static Result load() throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        boolean missing = PlayTlsPolicy.newLinkKey(store.isKeyEntry(ALIAS));
        Date generatedEnd = null;
        if (missing) {
            generatedEnd = PlayTlsPolicy.generate(PlayTlsIdentity::generate);
            store.load(null);
        }
        Certificate certificate = store.getCertificate(ALIAS);
        if (certificate == null) {
            throw new IllegalStateException("TLS certificate missing");
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(store, null);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(managers.getKeyManagers(), null, null);
        if (!(certificate instanceof X509Certificate)) {
            throw new IllegalStateException("TLS certificate is not X.509");
        }
        return new Result(context, PlayTlsPolicy.fingerprint(certificate.getEncoded()), missing,
                generatedEnd == null ? ((X509Certificate) certificate).getNotAfter() : generatedEnd);
    }

    static void requireTls13(SSLServerSocket socket) {
        socket.setEnabledProtocols(PlayTlsPolicy.PROTOCOLS.clone());
    }

    private static void generate(Date end) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new java.security.spec.ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setCertificateNotBefore(PlayTlsPolicy.NOT_BEFORE)
                .setCertificateNotAfter(end)
                .build();
        generator.initialize(spec);
        generator.generateKeyPair();
    }

    private PlayTlsIdentity() {}
}
