package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.InvalidAlgorithmParameterException;
import java.security.SecureRandom;
import java.security.spec.AlgorithmParameterSpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;

public final class PlayTlsPolicyTest {
    public static void main(String[] args) throws Exception {
        byte[] der = {0x30, 0x03, 0x02, 0x01, 0x01};
        check(hex(PlayTlsPolicy.fingerprint(der)).equals(
                "1b65f68a522c858715f5dd951cd0402dc16691778814bf0759822b7a257421d0"));
        List<Date> attempts = new ArrayList<>();
        PlayTlsPolicy.generate(attempts::add);
        check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER)));
        attempts.clear();
        PlayTlsPolicy.generate(end -> {
            attempts.add(end);
            if (attempts.size() == 1) throw new PlayTlsPolicy.EndDateRejected(new Exception());
        });
        check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER, PlayTlsPolicy.RETRY_NOT_AFTER)));
        attempts.clear();
        try {
            PlayTlsPolicy.generate(end -> { attempts.add(end); throw new Exception("other failure"); });
            throw new AssertionError("Expected failure");
        } catch (Exception expected) {
            check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER)));
        }
        attempts.clear();
        try {
            PlayTlsPolicy.generate(end -> {
                attempts.add(end);
                PlayTlsPolicy.initializeAndGenerate(new FailingGenerator(), null);
            });
            throw new AssertionError("Expected parameter failure");
        } catch (InvalidAlgorithmParameterException expected) {
            check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER)));
        }
        SSLEngine engine = SSLContext.getDefault().createSSLEngine();
        PlayTlsPolicy.requireTls13(engine);
        check(Arrays.equals(engine.getEnabledProtocols(), new String[] {"TLSv1.3"}));
        FakeStore store = new FakeStore();
        try {
            PlayTlsPolicy.load(store);
            throw new AssertionError("Expected missing certificate");
        } catch (IllegalStateException expected) {
            check(store.pending && store.present && store.generations == 1);
        }
        store.failContext = true;
        store.certificate = new PlayTlsPolicy.CertificateData(der, PlayTlsPolicy.NOT_AFTER);
        try {
            PlayTlsPolicy.load(store);
            throw new AssertionError("Expected context failure");
        } catch (IllegalStateException expected) {
            check(store.pending && store.generations == 1);
        }
        store.failContext = false;
        store.certificate = new PlayTlsPolicy.CertificateData(der, PlayTlsPolicy.RETRY_NOT_AFTER);
        check(PlayTlsPolicy.load(store).notAfter.equals(PlayTlsPolicy.RETRY_NOT_AFTER));
        check(PlayTlsPolicy.load(store).newLinkKey);
        store.pending = false;
        check(!PlayTlsPolicy.load(store).newLinkKey);
        FakeStore failedGeneration = new FakeStore();
        failedGeneration.failGeneration = true;
        try {
            PlayTlsPolicy.load(failedGeneration);
            throw new AssertionError("Expected generation failure");
        } catch (IllegalStateException expected) {
            check(failedGeneration.generations == 1);
            FakeStore restarted = new FakeStore(failedGeneration);
            restarted.certificate = new PlayTlsPolicy.CertificateData(der, PlayTlsPolicy.NOT_AFTER);
            check(PlayTlsPolicy.load(restarted).newLinkKey);
            check(restarted.generations == 0);
        }
        FakeStore failedMarker = new FakeStore();
        failedMarker.failMarker = true;
        try {
            PlayTlsPolicy.load(failedMarker);
            throw new AssertionError("Expected marker failure");
        } catch (IllegalStateException expected) {
            check(failedMarker.generations == 0);
        }
        System.out.println("PlayTlsPolicyTest: OK");
    }

    private static final class FailingGenerator extends KeyPairGenerator {
        FailingGenerator() { super("EC"); }
        public void initialize(int size, SecureRandom random) { throw new AssertionError(); }
        public void initialize(AlgorithmParameterSpec spec, SecureRandom random)
                throws InvalidAlgorithmParameterException {
            throw new InvalidAlgorithmParameterException("unrelated initialization failure");
        }
        public KeyPair generateKeyPair() { throw new AssertionError(); }
    }

    private static final class FakeStore implements PlayTlsPolicy.Store {
        boolean present, pending, failContext, failGeneration, failMarker;
        int generations;
        PlayTlsPolicy.CertificateData certificate;
        FakeStore() {}
        FakeStore(FakeStore persisted) {
            present = persisted.present;
            pending = persisted.pending;
        }
        public boolean keyPresent() { return present; }
        public boolean resetPending() { return pending; }
        public void markResetPending() {
            if (failMarker) throw new IllegalStateException("marker failed");
            pending = true;
        }
        public void generate(Date end) {
            check(pending);
            present = true;
            generations++;
            if (failGeneration) throw new IllegalStateException("generation failed");
        }
        public void reload() {}
        public PlayTlsPolicy.CertificateData certificate() { return certificate; }
        public void buildContext() {
            if (failContext) throw new IllegalStateException("context failed");
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte value : bytes) result.append(String.format("%02x", value & 0xff));
        return result.toString();
    }
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }
}
