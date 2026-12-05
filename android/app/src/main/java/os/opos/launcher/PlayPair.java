package os.opos.launcher;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Play pairing values from docs/PLAY-FLAVOR.md: framing, commitment, code, and confirmation tags.
 * Mirrors companion/gpu_link_play_pair.py; tests/fixtures/play-pair-vectors.tsv pins both.
 */
final class PlayPair {
    static final byte[] VERSION = ascii("play-pair-v1");
    static final byte[] COMMIT_DOMAIN = ascii("opos-play-pair-commit");
    static final byte[] CODE_DOMAIN = ascii("opos-play-pair-code");
    static final byte[] CONFIRM_DOMAIN = ascii("opos-play-pair-confirm");
    static final List<String> STEPS = Collections.unmodifiableList(Arrays.asList(
            "phone-approved", "phone-declined", "companion-confirm", "phone-confirm",
            "companion-saved", "phone-ready"));
    static final int SECRET_BYTES = 32;
    static final int REQUEST_ID_BYTES = 16;
    static final int MAX_LABEL_BYTES = 64;

    /** A pairing value with the wrong length or form. {@link #code} names the field. */
    static final class PairException extends IllegalArgumentException {
        final String code;

        PairException(String code) {
            super(code);
            this.code = code;
        }
    }

    private PlayPair() {}

    static byte[] frame(byte[] value) {
        return ByteBuffer.allocate(4 + value.length).putInt(value.length).put(value).array();
    }

    static byte[] certFingerprint(byte[] der) {
        if (der.length == 0) throw new PairException("certificate");
        return sha256(der);
    }

    static String checkLabel(byte[] label) {
        if (label.length < 1 || label.length > MAX_LABEL_BYTES) throw new PairException("label");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(label)).toString();
        } catch (CharacterCodingException malformed) {
            throw new PairException("label");
        }
        if (!Normalizer.isNormalized(text, Normalizer.Form.NFC)) throw new PairException("label");
        for (int i = 0; i < text.length(); ) {
            int point = text.codePointAt(i);
            int type = Character.getType(point);
            if (type == Character.UNASSIGNED || type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR) {
                throw new PairException("label");
            }
            i += Character.charCount(point);
        }
        return text;
    }

    static byte[] commitment(byte[] certFp, byte[] key, byte[] nc, byte[] label) {
        checked(certFp, key, nc, label);
        return sha256(framed(COMMIT_DOMAIN, VERSION, certFp, key, nc, label));
    }

    static boolean verifyCommitment(byte[] c, byte[] certFp, byte[] key, byte[] nc, byte[] label) {
        check("c", c, SECRET_BYTES);
        return MessageDigest.isEqual(c, commitment(certFp, key, nc, label));
    }

    static byte[] codeHash(byte[] certFp, byte[] key, byte[] nc, byte[] np, byte[] label) {
        checked(certFp, key, nc, label);
        check("np", np, SECRET_BYTES);
        return sha256(framed(CODE_DOMAIN, VERSION, certFp, key, nc, np, label));
    }

    static String displayCode(byte[] h) {
        check("h", h, SECRET_BYTES);
        long value = ByteBuffer.wrap(h, 0, 8).getLong();
        return String.format(java.util.Locale.ROOT, "%06d", Long.remainderUnsigned(value, 1_000_000L));
    }

    static byte[] confirmTag(String step, byte[] key, byte[] certFp, byte[] requestId, byte[] c,
            byte[] nc, byte[] np, byte[] label) {
        if (!STEPS.contains(step)) throw new PairException("step");
        checked(certFp, key, nc, label);
        check("request_id", requestId, REQUEST_ID_BYTES);
        check("c", c, SECRET_BYTES);
        check("np", np, SECRET_BYTES);
        byte[] message = framed(CONFIRM_DOMAIN, ascii(step), VERSION, certFp, requestId, c, nc, np, label);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    static boolean verifyConfirmTag(byte[] tag, String step, byte[] key, byte[] certFp, byte[] requestId,
            byte[] c, byte[] nc, byte[] np, byte[] label) {
        check("tag", tag, SECRET_BYTES);
        return MessageDigest.isEqual(tag, confirmTag(step, key, certFp, requestId, c, nc, np, label));
    }

    private static void checked(byte[] certFp, byte[] key, byte[] nc, byte[] label) {
        check("cert_fp", certFp, SECRET_BYTES);
        check("key", key, SECRET_BYTES);
        check("nc", nc, SECRET_BYTES);
        checkLabel(label);
    }

    private static void check(String name, byte[] value, int size) {
        if (value.length != size) throw new PairException(name);
    }

    private static byte[] framed(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            byte[] framedPart = frame(part);
            out.write(framedPart, 0, framedPart.length);
        }
        return out.toByteArray();
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
