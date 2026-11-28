package os.opos.launcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Proof that a pairing action (allow, deny, reopen, forget) came from this app after a tap.
 * The companion installs the 32-byte control key as 64 hex characters in
 * {@code files/opos-control.key}. The key is never logged, shown or sent; only the
 * HMAC proof bound to one action, one argument and the snapshot challenge leaves the app.
 */
final class AppControl {
    static final String FILE_NAME = "opos-control.key";
    static final String DOMAIN = "opos-app-control-v1";
    /** The host's answer when the proof used the previous challenge. */
    static final String STALE = "Try again.";
    /** The host's answer when a pairing action has no valid proof. */
    static final String REFUSAL = "Allow or forget a computer in the OPOS app.";
    private static final int KEY_BYTES = 32;
    /** 64 hex characters plus an optional newline; one byte more proves the file is too long. */
    private static final int MAX_FILE = KEY_BYTES * 2 + 2;

    private AppControl() {}

    /** Exactly 64 lowercase hex characters with an optional trailing newline; anything else is null. */
    static byte[] parseKey(String text) {
        if (text == null) return null;
        String hex = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        if (!isLowerHex(hex, KEY_BYTES * 2)) return null;
        byte[] key = new byte[KEY_BYTES];
        for (int index = 0; index < KEY_BYTES; index++) {
            key[index] = (byte) Integer.parseInt(hex.substring(index * 2, index * 2 + 2), 16);
        }
        return key;
    }

    /** Reads the key from the app's files directory. Call off the UI thread. Null means not set up. */
    static byte[] readKey(File filesDir) {
        if (filesDir == null) return null;
        File file = new File(filesDir, FILE_NAME);
        if (!file.isFile()) return null;
        byte[] buffer = new byte[MAX_FILE];
        int length = 0;
        try (InputStream input = new FileInputStream(file)) {
            int read;
            while (length < buffer.length
                    && (read = input.read(buffer, length, buffer.length - length)) > 0) {
                length += read;
            }
        } catch (IOException unreadable) {
            return null;
        }
        if (length >= MAX_FILE) return null;
        return parseKey(new String(buffer, 0, length, StandardCharsets.US_ASCII));
    }

    /** The snapshot challenge is 16 random bytes as 32 lowercase hex characters. */
    static boolean validChallenge(String challenge) {
        return isLowerHex(challenge, 32);
    }

    /** The bound argument: the code for allow and deny, the pc id for forget, empty otherwise. */
    static String argument(String action, String code, String expect) {
        if ("allow".equals(action) || "deny".equals(action)) return code == null ? "" : code;
        if ("forget".equals(action)) return expect == null ? "" : expect;
        return "";
    }

    static boolean controlled(String action) {
        return "allow".equals(action) || "deny".equals(action) || "reopen".equals(action)
                || "forget".equals(action) || "control_check".equals(action);
    }

    /** Lowercase hex HMAC-SHA256(key, domain \n action \n arg \n challenge). */
    static String proof(byte[] key, String action, String arg, String challenge) {
        if (key == null || key.length != KEY_BYTES) throw new IllegalArgumentException("key");
        String message = DOMAIN + "\n" + action + "\n" + (arg == null ? "" : arg) + "\n"
                + (challenge == null ? "" : challenge);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format(Locale.US, "%02x", value & 0xff));
            return hex.toString();
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("HmacSHA256 unavailable", unavailable);
        }
    }

    /** What the Info row "Pairing controls" shows. HIDDEN hides the label and the value. */
    enum InfoRow { HIDDEN, CHECKING, NOT_SET_UP, READY }

    /**
     * Before the key file is read: the row shows only when the reachable phone service
     * advertises {@code control.required}. An unreachable service, an older host without a
     * {@code control} object, or the kill switch ({@code required: false}) hide it.
     */
    static InfoRow infoRowBefore(boolean reachable, boolean hostHasControl, boolean required) {
        return reachable && hostHasControl && required ? InfoRow.CHECKING : InfoRow.HIDDEN;
    }

    /**
     * After the key file was read (and, with a key, after one control_check). "Not set up"
     * means a required host and either no key file or a key the host refused with
     * {@link #REFUSAL} (a stale key from an earlier pairing: the Mac has not delivered the new
     * one yet). "Ready" only follows an accepted control_check. Any other failed check (the
     * service unreachable, a bad reply) says nothing rather than guess why.
     */
    static InfoRow infoRowAfter(InfoRow before, boolean keyPresent, boolean checkAccepted,
            boolean keyRefused) {
        if (before != InfoRow.CHECKING) return InfoRow.HIDDEN;
        if (!keyPresent || keyRefused) return InfoRow.NOT_SET_UP;
        return checkAccepted ? InfoRow.READY : InfoRow.HIDDEN;
    }

    /**
     * The host refused the action for want of a valid proof: no key file, or a stale one. Both
     * get the same recovery (plug into the Mac with the companion running, which delivers the
     * current key). A rotated challenge ({@link #STALE}) is not this; it is resent once.
     */
    static boolean keyRefused(String message) {
        return REFUSAL.equals(message);
    }

    /**
     * The host refused for want of a valid proof (no key file, or a stale one). With a computer paired the
     * key comes from that Mac, so the message says to plug into it; otherwise (strict first-pair
     * mode) it is the general "not set up yet" message.
     */
    static int keyMissingMessage(boolean pcPaired) {
        return pcPaired ? R.string.pairing_key_missing_paired : R.string.pairing_key_missing;
    }

    /** The host refused because the challenge rotated; refetch the snapshot and resend once. */
    static boolean stale(String message) {
        return STALE.equals(message);
    }

    private static boolean isLowerHex(String text, int length) {
        if (text == null || text.length() != length) return false;
        for (int index = 0; index < length; index++) {
            char c = text.charAt(index);
            if (!(c >= '0' && c <= '9' || c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }
}
