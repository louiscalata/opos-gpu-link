package os.opos.launcher;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;

import javax.security.auth.x500.X500Principal;

final class WirelessIdentity {
    private static final String ALIAS = "opos-gpulink-wireless-v1";

    static synchronized WirelessTls.Identity load(boolean create) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(ALIAS)) {
            if (!create) throw new GeneralSecurityException("Wireless identity is missing");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setCertificateSubject(new X500Principal("CN=OPOS GPU Link"))
                    .build());
            generator.generateKeyPair();
        }
        PrivateKey key = (PrivateKey) store.getKey(ALIAS, null);
        X509Certificate certificate = (X509Certificate) store.getCertificate(ALIAS);
        if (key == null || certificate == null) throw new GeneralSecurityException("Wireless identity is missing");
        certificate.verify(certificate.getPublicKey());
        return new WirelessTls.Identity() {
            @Override public PrivateKey key() { return key; }
            @Override public X509Certificate certificate() { return certificate; }
        };
    }

    private WirelessIdentity() {}
}
