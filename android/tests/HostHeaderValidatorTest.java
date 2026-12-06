package os.opos.launcher;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

public final class HostHeaderValidatorTest {
    public static void main(String[] args) throws Exception {
        InetSocketAddress v4 = new InetSocketAddress(InetAddress.getByName("192.0.2.8"), 8443);
        check(v4, HostHeaderValidator.Reason.ACCEPTED, "192.0.2.8:8443");
        check(v4, HostHeaderValidator.Reason.MISSING);
        check(v4, HostHeaderValidator.Reason.MALFORMED, "");
        check(v4, HostHeaderValidator.Reason.MALFORMED, (String) null);
        check(v4, HostHeaderValidator.Reason.REPEATED, "192.0.2.8:8443", "192.0.2.8:8443");
        for (String value : new String[] {"example.com:8443", "phone.local:8443", "user@192.0.2.8:8443",
                "192.0.2.8", "192.0.2.8:", "192.0.2.8:08443", "192.0.2.8:65536",
                " 192.0.2.8:8443", "192.0.2.8:8443 ", "192.0.2.8:8443,example.com",
                "192.0.2.8:8443:4", "192.000.2.8:8443", "256.0.2.8:8443", "[192.0.2.8]:8443"})
            check(v4, HostHeaderValidator.Reason.MALFORMED, value);
        check(v4, HostHeaderValidator.Reason.DESTINATION_MISMATCH, "192.0.2.8:8444");
        check(v4, HostHeaderValidator.Reason.DESTINATION_MISMATCH, "192.0.2.9:8443");
        check(v4, HostHeaderValidator.Reason.DESTINATION_MISMATCH, "[2001:db8::8]:8443");

        InetSocketAddress v6 = new InetSocketAddress(InetAddress.getByName("2001:db8::8"), 8443);
        check(v6, HostHeaderValidator.Reason.ACCEPTED, "[2001:db8::8]:8443");
        check(v6, HostHeaderValidator.Reason.DESTINATION_MISMATCH, "[2001:db8::9]:8443");
        check(v6, HostHeaderValidator.Reason.DESTINATION_MISMATCH, "192.0.2.8:8443");
        check(v6, HostHeaderValidator.Reason.MALFORMED, "2001:db8::8:8443");
        check(v6, HostHeaderValidator.Reason.MALFORMED, "[2001:db8::8%2]:8443");
        check(v6, HostHeaderValidator.Reason.MALFORMED, "[::ffff:192.0.2.8]:8443");
        for (String value : new String[] {"[]:8443", "[::1]", "[::1]extra:8443",
                "[1:2:3:4:5:6:7:8:9]:8443", "[fffff::]:8443", "[1:::2]:8443",
                "[1::2::3]:8443"})
            check(v6, HostHeaderValidator.Reason.MALFORMED, value);
        Inet6Address scoped = Inet6Address.getByAddress(null,
                InetAddress.getByName("fe80::8").getAddress(), 3);
        InetSocketAddress linkLocal = new InetSocketAddress(scoped, 8443);
        check(linkLocal, HostHeaderValidator.Reason.ACCEPTED, "[fe80::8]:8443");
        check(linkLocal, HostHeaderValidator.Reason.MALFORMED, "[fe80::8%3]:8443");
        check(linkLocal, HostHeaderValidator.Reason.MALFORMED, "[fe80::8%4]:8443");
        Inet6Address unscoped = Inet6Address.getByAddress(null,
                InetAddress.getByName("fe80::8").getAddress(), 0);
        check(new InetSocketAddress(unscoped, 8443), HostHeaderValidator.Reason.ACCEPTED,
                "[fe80::8]:8443");
        System.out.println("HostHeaderValidatorTest: OK");
    }

    private static void check(InetSocketAddress bound, HostHeaderValidator.Reason expected,
            String... values) {
        HostHeaderValidator.Reason actual = HostHeaderValidator.validate(java.util.Arrays.asList(values), bound);
        if (actual != expected) throw new AssertionError(java.util.Arrays.toString(values) + ": " + actual + " != " + expected);
    }
}
