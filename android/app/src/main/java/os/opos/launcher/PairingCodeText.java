package os.opos.launcher;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;

final class PairingCodeText {
    private PairingCodeText() {}

    static String code(int value) {
        // .design.md:93-98 requires a zero-padded six-digit ASCII code.
        if (value < 0 || value > 999999) throw new IllegalArgumentException("code");
        return String.format(Locale.ROOT, "%06d", value);
    }

    static String reportedName(String template, String label) {
        // .design.md:323-329 limits the NFC label to 64 UTF-8 bytes.
        if (label == null || label.isEmpty() || !Normalizer.isNormalized(label, Normalizer.Form.NFC)
                || label.getBytes(StandardCharsets.UTF_8).length > 64) {
            throw new IllegalArgumentException("label");
        }
        for (int i = 0; i < label.length();) {
            int cp = label.codePointAt(i);
            int type = Character.getType(cp);
            if (type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.UNASSIGNED || type == Character.SURROGATE)
                throw new IllegalArgumentException("label");
            i += Character.charCount(cp);
        }
        return String.format(Locale.ROOT, template, "\u2068" + label + "\u2069");
    }
}
