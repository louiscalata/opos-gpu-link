package os.opos.launcher;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

public final class PlayTlsPolicyTest {
    public static void main(String[] args) throws Exception {
        check(Arrays.equals(new String[] {"TLSv1.3"}, PlayTlsPolicy.PROTOCOLS));
        check(PlayTlsPolicy.NOT_BEFORE.equals(Date.from(Instant.parse("1970-01-01T00:00:00Z"))));
        check(PlayTlsPolicy.NOT_AFTER.equals(Date.from(Instant.parse("2099-12-31T00:00:00Z"))));
        check(PlayTlsPolicy.RETRY_NOT_AFTER.equals(Date.from(Instant.parse("2049-12-31T00:00:00Z"))));
        check(PlayTlsPolicy.newLinkKey(false));
        check(!PlayTlsPolicy.newLinkKey(true));

        byte[] der = {0x30, 0x03, 0x02, 0x01, 0x01};
        check(hex(PlayTlsPolicy.fingerprint(der)).equals(
                "1b65f68a522c858715f5dd951cd0402dc16691778814bf0759822b7a257421d0"));
        check(PlayTlsPolicy.fingerprint(der).length == 32);

        List<Date> attempts = new ArrayList<>();
        Date selected = PlayTlsPolicy.generate(end -> attempts.add(end));
        check(selected.equals(PlayTlsPolicy.NOT_AFTER));
        check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER)));

        attempts.clear();
        selected = PlayTlsPolicy.generate(end -> {
            attempts.add(end);
            if (attempts.size() == 1) throw new Exception("end date refused");
        });
        check(selected.equals(PlayTlsPolicy.RETRY_NOT_AFTER));
        check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER, PlayTlsPolicy.RETRY_NOT_AFTER)));

        attempts.clear();
        try {
            PlayTlsPolicy.generate(end -> {
                attempts.add(end);
                throw new Exception("refused");
            });
            throw new AssertionError("Expected failure");
        } catch (Exception expected) {
            check(attempts.equals(List.of(PlayTlsPolicy.NOT_AFTER, PlayTlsPolicy.RETRY_NOT_AFTER)));
            check(expected.getSuppressed().length == 1);
        }
        System.out.println("PlayTlsPolicyTest: OK");
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte value : bytes) result.append(String.format("%02x", value & 0xff));
        return result.toString();
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
