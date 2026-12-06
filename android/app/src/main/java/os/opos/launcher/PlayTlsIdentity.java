package os.opos.launcher;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.IOException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Date;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;

final class PlayTlsIdentity {
    private static final String STORE = "AndroidKeyStore";
    private static final String STATE = "play_tls_state";
    private static final String ALIAS = "play_tls_identity";
    private static final String RESET_PENDING = "new_link_key_pending";
    private static final String RESET_APPLIED = "new_link_key_reset_applied";

    static final class Result {
        final byte[] certificateFingerprint;
        final boolean newLinkKey;
        final Date certificateNotAfter;
        final SSLContext context;

        Result(PlayTlsPolicy.Loaded loaded, SSLContext context) {
            this.context = context;
            this.certificateFingerprint = loaded.fingerprint.clone();
            this.newLinkKey = loaded.newLinkKey;
            this.certificateNotAfter = new Date(loaded.notAfter.getTime());
        }
    }

    static synchronized Result load(Context appContext) throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        PlayTlsPolicy.Store source = new PlayTlsPolicy.Store() {
            public boolean keyPresent() throws Exception { return store.isKeyEntry(ALIAS); }
            public boolean resetPending() {
                return appContext.getSharedPreferences(STATE, Context.MODE_PRIVATE).getBoolean(RESET_PENDING, false);
            }
            public void markResetPending() {
                if (!appContext.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit()
                        .putBoolean(RESET_PENDING, true).remove(RESET_APPLIED).commit()) {
                    throw new IllegalStateException("TLS reset marker could not be saved");
                }
            }
            public void generate(Date end) throws Exception { PlayTlsIdentity.generate(end); }
            public void reload() throws Exception { store.load(null); }
            public PlayTlsPolicy.CertificateData certificate() throws Exception {
                Certificate certificate = store.getCertificate(ALIAS);
                if (certificate == null) return null;
                if (!(certificate instanceof X509Certificate)) {
                    throw new IllegalStateException("TLS certificate is not X.509");
                }
                X509Certificate x509 = (X509Certificate) certificate;
                return new PlayTlsPolicy.CertificateData(x509.getEncoded(), x509.getNotAfter());
            }
            public void buildContext() throws Exception {
                KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                managers.init(store, null);
                context.init(managers.getKeyManagers(), null, null);
            }
        };
        return new Result(PlayTlsPolicy.load(source), context);
    }

    static SSLServerSocket serverSocket(Context appContext, InetAddress address, int port) throws Exception {
        SSLServerSocket server = (SSLServerSocket) load(appContext).context.getServerSocketFactory()
                .createServerSocket();
        server.setEnabledProtocols(PlayTlsPolicy.PROTOCOLS.clone());
        // gpu_link_server.py MAX_CONNECTIONS bounds the kernel accept backlog.
        server.bind(new InetSocketAddress(address, port), PlayLinkListener.MAX_CONNECTIONS);
        return server;
    }

    static PlayPairingReset preparePairings(Context appContext, Result identity, PairingFiles files)
            throws IOException {
        var state = appContext.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        boolean pending = identity.newLinkKey && state.getBoolean(RESET_PENDING, false);
        return new PlayPairingReset(pending, state.getBoolean(RESET_APPLIED, false),
                files, files::load, () -> {
                    if (!state.edit().putBoolean(RESET_APPLIED, true).commit())
                        throw new IOException("Pairing reset marker could not be saved");
                }, () -> state.edit().remove(RESET_PENDING).remove(RESET_APPLIED).apply());
    }

    private static void generate(Date end) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        // docs/PLAY-FLAVOR.md, "When no TLS key pair exists": EC P-256, signing, SHA-256.
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new java.security.spec.ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setCertificateNotBefore(new Date(PlayTlsPolicy.NOT_BEFORE.getTime()))
                .setCertificateNotAfter(end)
                .build();
        generator.initialize(spec);
        generator.generateKeyPair();
    }

    private PlayTlsIdentity() {}
}
