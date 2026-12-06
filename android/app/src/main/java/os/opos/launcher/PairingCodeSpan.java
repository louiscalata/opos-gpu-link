package os.opos.launcher;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.TtsSpan;

final class PairingCodeSpan {
    private PairingCodeSpan() {}

    static SpannableString annotate(int value) {
        String code = PairingCodeText.code(value);
        SpannableString text = new SpannableString(code);
        text.setSpan(new TtsSpan.DigitsBuilder(code).build(), 0, code.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }
}
