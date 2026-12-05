package os.opos.launcher;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;

/** Validates the raw Host field values against the listener socket. */
public final class HostHeaderValidator {
    public enum Reason { ACCEPTED, MISSING, REPEATED, MALFORMED, DESTINATION_MISMATCH }

    private HostHeaderValidator() {}

    public static Reason validate(List<String> values, InetSocketAddress bound) {
        if (values == null || values.isEmpty()) return Reason.MISSING;
        if (values.size() != 1) return Reason.REPEATED;
        if (bound == null || bound.getAddress() == null) return Reason.MALFORMED;
        String value = values.get(0);
        if (value == null || value.isEmpty()) return Reason.MALFORMED;
        InetAddress expected = bound.getAddress();
        String address;
        String port;
        boolean ipv6 = value.startsWith("[");
        if (ipv6) {
            int close = value.indexOf(']');
            if (close < 2 || close + 1 >= value.length() || value.charAt(close + 1) != ':')
                return Reason.MALFORMED;
            address = value.substring(1, close);
            port = value.substring(close + 2);
        } else {
            int colon = value.indexOf(':');
            if (colon < 1) return Reason.MALFORMED;
            address = value.substring(0, colon);
            port = value.substring(colon + 1);
        }
        if (!port.matches("[1-9][0-9]{0,4}")) return Reason.MALFORMED;
        int number = Integer.parseInt(port);
        if (number > 65535) return Reason.MALFORMED;
        try {
            InetAddress parsed;
            if (ipv6) {
                int percent = address.indexOf('%');
                String literal = percent < 0 ? address : address.substring(0, percent);
                if (!literal.matches("[0-9a-fA-F:]+") || !literal.contains(":"))
                    return Reason.MALFORMED;
                if (percent >= 0 && !address.substring(percent + 1).matches("[1-9][0-9]*"))
                    return Reason.MALFORMED;
                parsed = InetAddress.getByName(literal);
                if (!(parsed instanceof Inet6Address)) return Reason.MALFORMED;
                Inet6Address six = (Inet6Address) expected;
                if (six.isLinkLocalAddress()) {
                    if (percent < 0 || !address.substring(percent + 1).equals(Integer.toString(six.getScopeId())))
                        return Reason.DESTINATION_MISMATCH;
                } else if (percent >= 0) return Reason.MALFORMED;
            } else {
                String[] octets = address.split("\\.", -1);
                if (octets.length != 4) return Reason.MALFORMED;
                byte[] bytes = new byte[4];
                for (int i = 0; i < 4; i++) {
                    if (!octets[i].matches("0|[1-9][0-9]{0,2}")) return Reason.MALFORMED;
                    int octet = Integer.parseInt(octets[i]);
                    if (octet > 255) return Reason.MALFORMED;
                    bytes[i] = (byte) octet;
                }
                parsed = InetAddress.getByAddress(bytes);
            }
            return number == bound.getPort() && parsed.equals(expected)
                    ? Reason.ACCEPTED : Reason.DESTINATION_MISMATCH;
        } catch (UnknownHostException exception) {
            return Reason.MALFORMED;
        }
    }
}
