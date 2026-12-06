package os.opos.launcher;

import java.io.IOException;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;

final class WirelessTls {
    interface Identity {
        PrivateKey key();
        X509Certificate certificate();
    }

    static SSLSocket connect(Socket raw, WirelessPairing.Peer peer, Identity identity)
            throws GeneralSecurityException, IOException {
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(new KeyManager[]{new ClientKey(identity)},
                new TrustManager[]{new Pin(peer.pin())}, null);
        SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(
                raw, peer.address().getHostAddress(), peer.port(), true);
        try {
            tls.setEnabledProtocols(new String[]{"TLSv1.3"});
            tls.startHandshake();
            return tls;
        } catch (IOException | RuntimeException failure) {
            tls.close();
            throw failure;
        }
    }

    static final class Pin implements X509TrustManager {
        private final byte[] fingerprint;

        Pin(byte[] fingerprint) {
            if (fingerprint.length != 32) throw new IllegalArgumentException("Invalid pin");
            this.fingerprint = fingerprint.clone();
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            if (chain == null || chain.length != 1 || chain[0] == null || !MessageDigest.isEqual(
                    fingerprint, PlayPair.certFingerprint(chain[0].getEncoded()))) {
                throw new CertificateException("Wireless certificate pin mismatch");
            }
            chain[0].checkValidity();
        }

        @Override public void checkClientTrusted(X509Certificate[] chain, String authType)
                throws CertificateException {
            throw new CertificateException("Phone is the TLS client");
        }

        @Override public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }

    private static final class ClientKey implements X509KeyManager {
        private static final String ALIAS = "phone";
        private final Identity identity;

        ClientKey(Identity identity) {
            this.identity = identity;
        }

        @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) {
            for (String type : types) {
                if ("EC".equals(type)) return ALIAS;
            }
            return null;
        }

        @Override public String[] getClientAliases(String type, Principal[] issuers) {
            return "EC".equals(type) ? new String[]{ALIAS} : null;
        }

        @Override public String chooseServerAlias(String type, Principal[] issuers, Socket socket) {
            return null;
        }

        @Override public String[] getServerAliases(String type, Principal[] issuers) {
            return null;
        }

        @Override public X509Certificate[] getCertificateChain(String alias) {
            return ALIAS.equals(alias) ? new X509Certificate[]{identity.certificate()} : null;
        }

        @Override public PrivateKey getPrivateKey(String alias) {
            return ALIAS.equals(alias) ? identity.key() : null;
        }
    }

    private WirelessTls() {}
}
