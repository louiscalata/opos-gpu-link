package os.opos.launcher;

import android.text.SpannableString;
import android.text.style.TtsSpan;
import java.util.Locale;

public final class PairingCodeTextTest {
    public static void main(String[] args) {
        Locale previous = Locale.getDefault();
        try {
            for (String locale : new String[] {"ar", "hi"}) {
                Locale.setDefault(Locale.forLanguageTag(locale));
                check("000123", PairingCodeText.code(123));
                check("000000", PairingCodeText.code(0));
                check("999999", PairingCodeText.code(999999));
            }
        } finally { Locale.setDefault(previous); }
        check("0 0 0 1 2 3", PairingCodeText.spokenDigits(123));
        SpannableString annotated = PairingCodeSpan.annotate(123);
        check("000123", annotated.toString());
        check("000123", ((TtsSpan) annotated.getSpan()).digits);
        String template = "Name this computer reports: %1$s";
        check("Name this computer reports: Desk", PairingCodeText.reportedName(template, "Desk"));
        rejects(() -> PairingCodeText.reportedName(template, "A\u202eB"));
        rejects(() -> PairingCodeText.reportedName(template, "A\nB"));
        rejects(() -> PairingCodeText.reportedName(template, "A".repeat(65)));
        rejects(() -> PairingCodeText.reportedName(template, "e\u0301"));
        System.out.println("PairingCodeTextTest: OK");
    }

    private static void check(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected invalid label");
    }
}
