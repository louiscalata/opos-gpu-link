package os.opos.launcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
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
        check(PlayTlsPolicy.load(store).newLinkKey);
        store.pending = false;
        check(!PlayTlsPolicy.load(store).newLinkKey);
        System.out.println("PlayTlsPolicyTest: OK");
    }

    private static final class FakeStore implements PlayTlsPolicy.Store {
        boolean present, pending, failContext;
        int generations;
        PlayTlsPolicy.CertificateData certificate;
        public boolean keyPresent() { return present; }
        public boolean resetPending() { return pending; }
        public void markResetPending() { pending = true; }
        public void generate(Date end) { present = true; generations++; }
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
