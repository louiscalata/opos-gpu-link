package os.opos.launcher;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.TtsSpan;
import java.util.Locale;

public final class PairingCodeTextTest {
    public static void main(String[] args) {
        Locale previous = Locale.getDefault();
        try {
            for (String locale : new String[] {"ar-EG-u-nu-arab", "hi-IN-u-nu-deva"}) {
                Locale.setDefault(Locale.forLanguageTag(locale));
                check("000123", PairingCodeText.code(123));
                check("000000", PairingCodeText.code(0));
                check("999999", PairingCodeText.code(999999));
            }
        } finally { Locale.setDefault(previous); }
        SpannableString annotated = PairingCodeSpan.annotate(123);
        check("000123", annotated.toString());
        TtsSpan[] spans = annotated.getSpans(0, annotated.length(), TtsSpan.class);
        if (spans.length != 1) throw new AssertionError("Expected one digit span");
        check(TtsSpan.TYPE_DIGITS, spans[0].getType());
        check("000123", spans[0].getArgs().getString(TtsSpan.ARG_DIGITS));
        check(0, annotated.getSpanStart(spans[0]));
        check(6, annotated.getSpanEnd(spans[0]));
        check(Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, annotated.getSpanFlags(spans[0]));
        String template = "Name this computer reports: %1$s";
        check("Name this computer reports: \u2068Desk\u2069", PairingCodeText.reportedName(template, "Desk"));
        check("Name this computer reports: \u2068\u0639\u0645\u0644\u2069", PairingCodeText.reportedName(template, "\u0639\u0645\u0644"));
        check("Name this computer reports: \u2068\ud83d\ude00\u2069", PairingCodeText.reportedName(template, "\ud83d\ude00"));
        PairingCodeText.reportedName(template, "A".repeat(64));
        PairingCodeText.reportedName(template, "\u00e9".repeat(32));
        rejects(() -> PairingCodeText.code(-1));
        rejects(() -> PairingCodeText.code(1000000));
        rejects(() -> PairingCodeText.reportedName(template, null));
        rejects(() -> PairingCodeText.reportedName(template, ""));
        rejects(() -> PairingCodeText.reportedName(template, "A\u202eB"));
        rejects(() -> PairingCodeText.reportedName(template, "A\nB"));
        rejects(() -> PairingCodeText.reportedName(template, "A\u2028B"));
        rejects(() -> PairingCodeText.reportedName(template, "A\u2029B"));
        rejects(() -> PairingCodeText.reportedName(template, "\u0378"));
        rejects(() -> PairingCodeText.reportedName(template, "A\ud800"));
        rejects(() -> PairingCodeText.reportedName(template, "A\udc00"));
        rejects(() -> PairingCodeText.reportedName(template, "A".repeat(65)));
        rejects(() -> PairingCodeText.reportedName(template, "\u00e9".repeat(33)));
        rejects(() -> PairingCodeText.reportedName(template, "e\u0301"));
        System.out.println("PairingCodeTextTest: OK");
    }

    private static void check(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void check(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }

    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected invalid label");
    }
}
