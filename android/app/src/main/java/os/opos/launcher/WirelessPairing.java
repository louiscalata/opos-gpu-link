package os.opos.launcher;

import android.content.Intent;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class WirelessPairing {
    static final String SESSION = "OPOS-WL-SESSION 1\n";
    static final String CODE = "OPOS-WL-CODE 1\n";
    static final String SAVED = "OPOS-WL-SAVED 1\n";
    private static final String CODE_DOMAIN = "opos-gpulink-wireless-code-v1";
    private static final Pattern LINK = Pattern.compile(
            "opos-gpulink://pair\\?v=1&h=([^&]+)&p=([^&]+)&fp=([^&]+)&c=([^&]+)&e=([^&]+)");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    record Peer(InetAddress address, int port, String fingerprint) {
        Peer {
            if (!eligible(address) || port < 1 || port > 65535) throw invalid();
            decode(fingerprint, 32);
        }

        byte[] pin() {
            return decode(fingerprint, 32);
        }
    }

    record Invitation(Peer peer, String challenge, long expiry) {
        boolean current(long now) {
            return now < expiry;
        }
    }

    static Invitation fromIntent(Intent intent, long now) {
        return Intent.ACTION_VIEW.equals(intent.getAction()) ? parse(intent.getDataString(), now) : null;
    }

    static Invitation parse(String uri, long now) {
        if (uri == null || uri.length() > 213) throw invalid();
        Matcher matcher = LINK.matcher(uri);
        if (!matcher.matches()) throw invalid();
        return manual(matcher.group(1), matcher.group(2), matcher.group(3),
                matcher.group(4), matcher.group(5), now);
    }

    static Invitation manual(String address, String port, String fingerprint, String challenge,
            String expiry, long now) {
        Peer peer = peer(address, port, fingerprint);
        decode(challenge, 16);
        if (expiry == null || !expiry.matches("[1-9][0-9]{0,11}")) throw invalid();
        Invitation invitation = new Invitation(peer, challenge, Long.parseLong(expiry));
        if (!invitation.current(now)) throw invalid();
        return invitation;
    }

    static Peer peer(String address, String port, String fingerprint) {
        if (address == null || address.length() > 39 || port == null || !port.matches("[1-9][0-9]{0,4}")) throw invalid();
        try {
            InetAddress literal;
            if (address.indexOf(':') >= 0) {
                // Decode the IPv6 literal into bytes without calling a resolver.
                literal = InetAddress.getByAddress(ipv6Bytes(address));
                if (literal.getAddress().length != 16) throw invalid();
            } else {
                String[] octets = address.split("\\.", -1);
                if (octets.length != 4) throw invalid();
                byte[] bytes = new byte[4];
                for (int i = 0; i < bytes.length; i++) {
                    if (!octets[i].matches("0|[1-9][0-9]{0,2}")) throw invalid();
                    int value = Integer.parseInt(octets[i]);
                    if (value > 255) throw invalid();
                    bytes[i] = (byte) value;
                }
                literal = InetAddress.getByAddress(bytes);
            }
            return new Peer(literal, Integer.parseInt(port), fingerprint);
        } catch (UnknownHostException ex) {
            throw invalid();
        }
    }

    static byte[] ipv6Bytes(String address) {
        String[] halves = address.split("::", -1);
        if (halves.length > 2) throw invalid();
        boolean compressed = halves.length == 2;
        String[] left = halves[0].isEmpty() ? new String[0] : halves[0].split(":", -1);
        String[] right = compressed && !halves[1].isEmpty() ? halves[1].split(":", -1) : new String[0];
        int groups = left.length + right.length;
        if (compressed ? groups >= 8 : groups != 8) throw invalid();

        byte[] bytes = new byte[16];
        writeIpv6Groups(left, bytes, 0);
        writeIpv6Groups(right, bytes, bytes.length - right.length * 2);
        return bytes;
    }

    private static void writeIpv6Groups(String[] groups, byte[] bytes, int offset) {
        for (String group : groups) {
            if (!group.matches("[0-9a-fA-F]{1,4}")) throw invalid();
            int value = Integer.parseInt(group, 16);
            bytes[offset++] = (byte) (value >> 8);
            bytes[offset++] = (byte) value;
        }
    }

    static boolean eligible(InetAddress address) {
        byte[] raw = address.getAddress();
        int first = raw[0] & 255;
        int second = raw[1] & 255;
        if (raw.length == 16) return (first & 254) == 252;
        return first == 10 || first == 172 && (second & 240) == 16 || first == 192 && second == 168;
    }

    static boolean onLink(InetAddress local, int prefix, InetAddress peer) {
        byte[] a = local.getAddress();
        byte[] b = peer.getAddress();
        if (!eligible(local) || !eligible(peer) || a.length != b.length || local.equals(peer)
                || prefix <= 0 || prefix >= a.length * 8) return false;
        for (int bit = 0; bit < prefix; bit++) {
            if (((a[bit / 8] ^ b[bit / 8]) & (128 >> (bit % 8))) != 0) return false;
        }
        if (b.length == 16) return true;
        boolean anyHostBit = false;
        boolean allHostBits = true;
        for (int bit = prefix; bit < 32; bit++) {
            boolean set = (b[bit / 8] & (128 >> (bit % 8))) != 0;
            anyHostBit |= set;
            allHostBits &= set;
        }
        return prefix == 31 || anyHostBit && !allHostBits;
    }

    static String code(Invitation invitation, byte[] phoneFingerprint) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(decode(invitation.challenge(), 16), "HmacSHA256"));
        mac.update(PlayPair.frame(ascii(CODE_DOMAIN)));
        mac.update(PlayPair.frame(invitation.peer().pin()));
        return PlayPair.displayCode(mac.doFinal(PlayPair.frame(phoneFingerprint)));
    }

    static void preface(OutputStream out, byte[] certificate) throws IOException {
        if (certificate.length == 0 || certificate.length > 16 * 1024) throw new IOException();
        send(out, "OPOS-WL-CERT 1 " + certificate.length + "\n");
        out.write(certificate);
        out.flush();
    }

    static String enrol(Invitation invitation) {
        return "OPOS-WL-ENROL 1 " + invitation.challenge() + "\n";
    }

    static String confirm(boolean allowed) {
        return allowed ? "OPOS-WL-CONFIRM 1 yes\n" : "OPOS-WL-CONFIRM 1 no\n";
    }

    static void send(OutputStream out, String frame) throws IOException {
        out.write(ascii(frame));
        out.flush();
    }

    static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] decode(String value, int size) {
        if (value == null || value.length() != (size * 8 + 5) / 6
                || !value.matches("[A-Za-z0-9_-]+")) throw invalid();
        byte[] bytes = Base64.getUrlDecoder().decode(value);
        if (bytes.length != size) throw invalid();
        if (!ENCODER.encodeToString(bytes).equals(value)) throw invalid();
        return bytes;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid wireless pairing fields");
    }

    private WirelessPairing() {}
}
