package os.opos.launcher;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.List;

/** Validates Host field values after the caller removes leading and trailing field whitespace. */
public final class HostHeaderValidator {
    public enum Reason { ACCEPTED, MISSING, REPEATED, MALFORMED, DESTINATION_MISMATCH }

    private HostHeaderValidator() {}

    public static Reason validate(List<String> values, InetSocketAddress bound) {
        if (values == null || values.isEmpty()) return Reason.MISSING;
        if (values.size() != 1) return Reason.REPEATED;
        if (bound == null || bound.getAddress() == null) throw new IllegalArgumentException("bound address required");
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
                byte[] bytes = parseIpv6(address);
                if (bytes == null) return Reason.MALFORMED;
                parsed = InetAddress.getByAddress(bytes);
                if (!(parsed instanceof Inet6Address)) return Reason.MALFORMED;
                if (!(expected instanceof Inet6Address)) return Reason.DESTINATION_MISMATCH;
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

    private static byte[] parseIpv6(String literal) {
        if (literal.indexOf('%') >= 0 || !literal.matches("[0-9a-fA-F:]+")) return null;
        int compression = literal.indexOf("::");
        if (compression >= 0 && literal.indexOf("::", compression + 2) >= 0) return null;
        String[] groups = literal.split(":", -1);
        byte[] bytes = new byte[16];
        int count = 0;
        for (String group : groups) {
            if (group.isEmpty()) continue;
            if (group.length() > 4 || count >= 8) return null;
            int value = Integer.parseInt(group, 16);
            bytes[count * 2] = (byte) (value >>> 8);
            bytes[count * 2 + 1] = (byte) value;
            count++;
        }
        if (compression < 0) {
            if (count != 8 || literal.startsWith(":") || literal.endsWith(":")) return null;
        } else {
            if (count >= 8 || (literal.startsWith(":") && !literal.startsWith("::"))
                    || (literal.endsWith(":") && !literal.endsWith("::"))
                    || literal.contains(":::")) return null;
            int left = compression == 0 ? 0 : literal.substring(0, compression).split(":").length;
            int right = count - left;
            System.arraycopy(bytes, left * 2, bytes, (8 - right) * 2, right * 2);
            for (int i = left * 2; i < (8 - right) * 2; i++) bytes[i] = 0;
        }
        return bytes;
    }
}
