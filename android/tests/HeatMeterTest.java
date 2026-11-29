package os.opos.launcher;

public final class HeatMeterTest {
    public static void main(String[] args) throws Exception {
        check(HeatMeter.cool(0) && HeatMeter.cool(1), "0 and 1 are cool");
        check(!HeatMeter.cool(2) && !HeatMeter.hot(2), "warm stays neutral");
        for (int s = 3; s <= 6; s++) {
            check(!HeatMeter.cool(s), "hot is not cool: " + s);
            check(HeatMeter.hot(s), "hot is red: " + s);
        }
        for (int s : new int[] {-1, 0, 1, 2, 7}) {
            check(!HeatMeter.hot(s), "only 3 through 6 are hot: " + s);
        }
        check(!HeatMeter.cool(-1) && !HeatMeter.known(-1) && !HeatMeter.known(7), "unknown hidden");
        for (UiPalette.Theme theme : UiPalette.Theme.values()) {
            UiPalette palette = new UiPalette(theme);
            for (int status = 0; status <= 1; status++) {
                equal(UiPalette.Tone.NEUTRAL, HeatMeter.tone(status));
                equal(palette.ink(), palette.colorForTone(HeatMeter.tone(status)));
            }
            equal(UiPalette.Tone.NEUTRAL, HeatMeter.tone(2));
            equal(palette.ink(), palette.colorForTone(HeatMeter.tone(2)));
            for (int status = 3; status <= 6; status++) {
                equal(UiPalette.Tone.ERROR, HeatMeter.tone(status));
                equal(palette.error(), palette.colorForTone(HeatMeter.tone(status)));
            }
            for (int status : new int[] {-1, 7}) {
                equal(UiPalette.Tone.NEUTRAL, HeatMeter.tone(status));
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
