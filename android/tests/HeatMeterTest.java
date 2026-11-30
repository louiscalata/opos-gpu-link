package os.opos.launcher;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.widget.TextView;

public final class HeatMeterTest {
    public static void main(String[] args) throws Exception {
        for (int s = 0; s <= 6; s++) {
            check(HeatMeter.known(s), "0 through 6 are known: " + s);
        }
        for (int s = 3; s <= 6; s++) {
            check(HeatMeter.hot(s), "3 through 6 are hot: " + s);
        }
        for (int s : new int[] {-1, 0, 1, 2, 7}) {
            check(!HeatMeter.hot(s), "only 3 through 6 are hot: " + s);
        }
        check(!HeatMeter.known(-1) && !HeatMeter.known(7), "unknown hidden");
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            TextView meter = new TextView();
            int paper = UiPalette.argb(palette.paper());
            int ink = UiPalette.argb(palette.ink());
            for (int status = 3; status <= 6; status++) {
                HeatMeter.applyColors(meter, status, palette);
                equal(paper, meter.getCurrentTextColor());
                equal(ink, ((ColorDrawable) meter.getBackground()).getColor());
            }
            for (int status = 0; status <= 2; status++) {
                HeatMeter.applyColors(meter, status, palette);
                equal(ink, meter.getCurrentTextColor());
                equal(Color.TRANSPARENT, ((ColorDrawable) meter.getBackground()).getColor());
            }
        }
        equal(R.string.heat_label, HeatMeter.label(false));
        equal(R.string.heat_label_compact, HeatMeter.label(true));
        String label = TestStrings.string("heat_label");
        String compact = TestStrings.string("heat_label_compact");
        String[] words = {"cool", "cool", "warm", "hot", "very hot", "too hot", "too hot"};
        for (int status = 0; status < words.length; status++) {
            String resource = "heat_" + words[status].replace(' ', '_');
            equal(R.string.class.getDeclaredField(resource).getInt(null), HeatMeter.word(status));
            String word = TestStrings.string(resource);
            equal("● Phone " + words[status], String.format(label, word));
            equal("● " + words[status], String.format(compact, word));
            equal("Phone is " + words[status],
                    String.format(TestStrings.string("heat_description"), word));
        }
        check(TypeConfig.body().size(false) > TypeConfig.subheader().size(false)
                && TypeConfig.body().size(true) > TypeConfig.subheader().size(true),
                "meter reads bigger than status");
        equal(0, HeatMeter.word(-1));
        equal(0, HeatMeter.word(9));
        System.out.println("HeatMeterTest OK");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
